package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity;
import com.alien.common.gameplay.block.jelly.JellyType;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.hive.economy.CasteResolver;
import com.alien.common.gameplay.hive.faction.FactionAesthetics;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.VariantFactionRegistry;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.HiveFootprint;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienFactionDataTypes;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * What a nuke does to a normal or nether hive: it converts rather than kills. The hive survives as a place, but its
 * people die, its eggs become ordnance, its two jelly pools fuse into one that never refills, and it leaves its lineage
 * for one of its own: a fortress that cannot grow or breed.
 * <p>
 * Order matters: snapshot the reserves before the lineage changes, because {@code removeVariantMismatches} purges (not
 * converts) entries that no longer match. Snapshot, re-home, purge, then re-add the converted equivalents.
 */
public final class NukeConversion {

    private NukeConversion() {
        throw new UnsupportedOperationException();
    }

    /** Converts a normal or nether hive in place. Returns false if there was nothing to convert. */
    public static boolean convert(ServerLevel level, HiveLocation location, LineageFactionData oldLineage) {
        // Gathered before anything is torn down: the ledgers this reads empty out over the next few lines.
        var culprits = NukeStrike.resolveAllCulprits(level, location);

        var reserveSnapshot = snapshotReserves(location);

        killEveryoneHome(level, location);
        convertEggs(level, location);
        mergeJellyPools(location);

        if (!rehomeToFreshIrradiatedLineage(level, location, oldLineage)) {
            return false;
        }

        // convertVats must run after the rehome: a vat takes its shell strain from the owning lineage's variant
        // (JellyVatBlockEntity#adoptHiveStrain), which only becomes IRRADIATED in rehomeToFreshIrradiatedLineage.
        // Before it, the vats keep their old shell on disk.
        convertVats(level, location);

        restoreReservesAsIrradiated(location, reserveSnapshot);
        evictOutsiders(level, location);
        IrradiatedRepopulation.repopulate(level, location);

        announceBirth(level, location);

        // Announced every time a hive converts, not once per world like the other strains.
        com.alien.common.gameplay.entity.living.alien.Alien.announceStrainArrival(
            level,
            AlienVariant.IRRADIATED,
            "Your actions have had unintended and deadly consequences for your world..."
        );

        // Two days from now, the thing the blast made comes looking for everyone who made it.
        IrradiatedBirthRaid.schedule(level, location, culprits);

        Alien.LOGGER.info(
            "Nuke: hive {} converted to irradiated; {} reserve stacks carried over, jelly pool {}",
            location.id().value(),
            reserveSnapshot.size(),
            location.royalJelly()
        );
        return true;
    }

    /**
     * Anything of this hive's left outside the territory stops being a location member, so it no longer counts against
     * the converted hive's caps. It keeps its lineage membership, as aberrant survivors do, so it re-homes or drifts.
     */
    private static void evictOutsiders(ServerLevel level, HiveLocation location) {
        var locationFaction = Alien.MOD.factions().get(location.id().value());

        if (locationFaction == null) {
            return;
        }

        var evicted = 0;
        for (var members : location.loadedMembersByType().values()) {
            for (var memberId : new ArrayList<>(members)) {
                var entity = level.getEntity(memberId);
                if (entity == null) {
                    continue;
                }

                if (HiveFootprint.contains(location, entity.getX(), entity.getZ())) {
                    continue;
                }

                locationFaction.membership()
                    .removeMember(
                        com.blib.api.common.faction.v1.FactionMember.entity(entity)
                    );
                evicted++;
            }
        }

        if (evicted > 0) {
            Alien.LOGGER.info("Nuke: {} member(s) orphaned outside {}", evicted, location.id().value());
        }
    }

    /**
     * Announces the conversion every time, unlike the once-per-world strain leaks from
     * {@code Alien.getStrainLeakMessageForVariant}. Same styling (strain colour, italic, server-wide), plus the queen's
     * scream, which none of the others play.
     */
    private static void announceBirth(ServerLevel level, HiveLocation location) {
        var line = net.minecraft.network.chat.Component
            .literal("Your actions have had unintended and deadly consequences for your world...")
            .withStyle(
                com.alien.common.data.AlienVariantTypes.IRRADIATED.chatColor(),
                net.minecraft.ChatFormatting.ITALIC
            );

        for (var player : level.players()) {
            player.sendSystemMessage(line);
        }

        level.playSound(
            null,
            location.centerPos(),
            com.alien.common.registry.init.AlienSoundEvents.ENTITY_QUEEN_SCREAM.get(),
            net.minecraft.sounds.SoundSource.HOSTILE,
            16.0F,
            0.7F
        );
    }

    /** Counts per stored type, taken before the variant flips. See the class note on ordering. */
    private static LinkedHashMap<EntityType<?>, Integer> snapshotReserves(HiveLocation location) {
        var snapshot = new LinkedHashMap<EntityType<?>, Integer>();
        var reserves = location.localReserves();

        for (var type : reserves.getAvailableEntityTypes()) {
            var count = reserves.getCount(type);
            if (count > 0) {
                snapshot.put(type, count);
            }
        }

        // Members kept as individuals (host-born, persistent) count too: the variant purge below deletes them, so they
        // come back as plain irradiated members like everyone else instead of vanishing.
        var identity = reserves.identity();
        for (var type : identity.getAvailableEntityTypes()) {
            var count = identity.getCount(type);
            if (count > 0) {
                snapshot.merge(type, count, Integer::sum);
            }
        }

        return snapshot;
    }

    /**
     * Everyone standing in the territory dies, queen included. Members outside it (say, a captured specimen) are
     * orphaned instead. Killed rather than discarded so loot tables fire. Eggs are left to convertEggs: killing one
     * first would untie it and drop its lead before it came back as ordnance.
     */
    private static void killEveryoneHome(ServerLevel level, HiveLocation location) {
        for (var members : location.loadedMembersByType().values()) {
            for (var memberId : new ArrayList<>(members)) {
                if (!(level.getEntity(memberId) instanceof LivingEntity member) || !member.isAlive()) {
                    continue;
                }

                if (member instanceof Ovomorph || !HiveFootprint.contains(location, member.getX(), member.getZ())) {
                    continue;
                }

                NukeStrike.killOutright(member);
            }
        }
    }

    /**
     * Every egg still standing becomes ordnance. Royal eggs lose the crown - there is no royal irradiated line. An egg
     * of this hive that has no irradiated form dies like the rest of the hive.
     */
    private static void convertEggs(ServerLevel level, HiveLocation location) {
        var box = HiveFootprint.column(location, level.getMinBuildHeight(), level.getMaxBuildHeight());

        for (var egg : level.getEntitiesOfClass(Ovomorph.class, box)) {
            if (!egg.isAlive() || egg.convertToIrradiated(level)) {
                continue;
            }

            if (egg.getVariant() != AlienVariant.IRRADIATED && isMemberHere(location, egg)) {
                NukeStrike.killOutright(egg);
            }
        }
    }

    private static boolean isMemberHere(HiveLocation location, Ovomorph egg) {
        for (var members : location.loadedMembersByType().values()) {
            if (members.contains(egg.getUUID())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Merges both pools: e.g. 3000 royal and 2000 scourge become 5000 irradiated. There is no separate irradiated
     * field: the total lives in {@code royalJelly} and {@code scourgeJelly} is zeroed, so every cost check for an
     * irradiated hive reads royalJelly.
     */
    private static void mergeJellyPools(HiveLocation location) {
        location.setRoyalJelly(location.royalJelly() + location.scourgeJelly());
        location.setScourgeJelly(0);
    }

    /**
     * Vats become irradiated and lose half, then are left alone: loot, not infrastructure. They never refill and the
     * hive never consumes them.
     */
    private static void convertVats(ServerLevel level, HiveLocation location) {
        var built = new java.util.HashSet<>(location.structureRoleByChunk().keySet());
        built.addAll(location.structurePieceByChunk().keySet());
        // A build-free hive has no built pieces: its vats sit in clusters and its resin across the claim, so the whole
        // claim is walked instead (vats from older cluster spots included).
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()) {
            built.addAll(location.claimedChunks());
        }

        for (var chunkPos : built) {
            if (!level.isLoaded(chunkPos.getWorldPosition())) {
                continue;
            }

            for (var blockEntity : level.getChunk(chunkPos.x, chunkPos.z).getBlockEntities().values()) {
                if (!(blockEntity instanceof JellyVatBlockEntity vat)) {
                    continue;
                }

                if (vat.getFillLevel() > 0) {
                    vat.setFillLevel(vat.getFillLevel() / 2);
                }

                vat.commitType(JellyType.IRRADIATED);

                // commitType only re-reads the strain when the committed type changes, so a vat already irradiated
                // would skip the shell update; adoptHiveStrain is idempotent.
                vat.adoptHiveStrain();
            }
        }
    }

    /**
     * The island: a fresh lineage of exactly one location, variant IRRADIATED. It leaves its old lineage, stops
     * counting against an empress's cap, and its former kin attack it. Mirrors the mint sequence in HiveDebugCommands.
     */
    private static boolean rehomeToFreshIrradiatedLineage(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData oldLineage
    ) {
        var variantFaction = VariantFactionRegistry.getOrCreate(AlienVariant.IRRADIATED);
        var lineageId = LineageIds.create();
        var lineageFaction = Alien.MOD.factions().getOrCreate(lineageId, AlienFactionDataTypes.LINEAGE);

        if (!(lineageFaction.data() instanceof LineageFactionData lineage)) {
            Alien.LOGGER.error("Nuke: could not mint an irradiated lineage for {}", location.id().value());
            return false;
        }

        FactionAesthetics.applyDefaults(lineageFaction, AlienVariant.IRRADIATED, FactionAesthetics.Tier.LINEAGE);
        lineage.setFactionId(lineageId);

        var variantData = variantFaction.data();
        var lineageNumber = variantData != null ? variantData.allocateLineageNumber() : 0L;
        lineage.setLineageNumber(lineageNumber);
        lineageFaction.setName(
            com.alien.common.gameplay.hive.faction.FactionNaming.forLineage(AlienVariant.IRRADIATED, lineageNumber)
        );

        lineage.setVariant(AlienVariant.IRRADIATED);
        lineage.setParentVariantFactionId(variantFaction.id());
        lineage.setDimension(level.dimension());

        oldLineage.removeLocation(location.id());
        com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.reassignLineage(location, lineageId);
        lineage.addLocation(location);

        return true;
    }

    /**
     * Re-adds the snapshot as irradiated equivalents, dropping anything with no irradiated form: exactly the breeding
     * line (adolescents, chestbursters and their predalien forms, the ovipositor, boilers), which this strain cannot
     * have.
     */
    private static void restoreReservesAsIrradiated(
        HiveLocation location,
        LinkedHashMap<EntityType<?>, Integer> snapshot
    ) {
        var reserves = location.localReserves();
        reserves.removeVariantMismatches(AlienVariant.IRRADIATED);

        for (var entry : snapshot.entrySet()) {
            var converted = irradiatedEquivalent(entry.getKey());
            if (converted == null) {
                continue;
            }

            reserves.tryAdd(converted, entry.getValue());
        }
    }

    /** Finds the caste a type belongs to, then that caste's irradiated member; null when there is no such form. */
    private static @org.jetbrains.annotations.Nullable EntityType<?> irradiatedEquivalent(EntityType<?> type) {
        for (var casteTag : CASTE_TAGS) {
            if (!type.builtInRegistryHolder().is(casteTag)) {
                continue;
            }

            return CasteResolver.entityTypeForCaste(AlienVariant.IRRADIATED, casteTag);
        }

        return null;
    }

    /**
     * The caste tags a reserve entry can belong to, in resolution order. A type in none of them, or whose caste has no
     * irradiated member, falls out as null. Empresses come before queens because the QUEENS tag also holds them.
     */
    private static final List<net.minecraft.tags.TagKey<EntityType<?>>> CASTE_TAGS = List.of(
        AlienEntityTypeTags.DRONES,
        AlienEntityTypeTags.RUNNERS,
        AlienEntityTypeTags.SPITTERS,
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.RAZOR_CLAWS,
        AlienEntityTypeTags.CRUSHERS,
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.RAVAGERS,
        AlienEntityTypeTags.CARRIERS,
        AlienEntityTypeTags.BURSTERS,
        AlienEntityTypeTags.HARBINGERS,
        AlienEntityTypeTags.PREDALIENS,
        AlienEntityTypeTags.CHRYSALISES,
        AlienEntityTypeTags.EMPRESSES,
        AlienEntityTypeTags.QUEENS,
        AlienEntityTypeTags.OVOMORPHS,
        AlienEntityTypeTags.FACEHUGGERS
    );
}
