package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.economy.CasteResolver;
import com.alien.common.gameplay.hive.economy.IrradiatedHiveRules;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Two Minecraft days after an irradiated hive is created by a nuke, it sends a free, max-size raid at everyone
 * involved, one party per cluster of nearby culprits. Killing the hive before then cancels it. Separate from
 * {@link NukeRetribution} (an empress avenging a lost hive against one culprit).
 */
public final class IrradiatedBirthRaid extends SavedData {

    private static final String DATA_NAME = "avp_alien_irradiated_birth_raid";

    private static final String NBT_PENDING = "Pending";

    private static final String NBT_DUE = "Due";

    private static final String NBT_LOCATION = "Location";

    private static final String NBT_TARGETS = "Targets";

    /**
     * The wave, in order, walked repeatedly up to the party cap: the front is a small raid, the tail only appears in a
     * large one. Caste tags resolved to the hive's strain at send time; castes the strain lacks are skipped.
     */
    private static final List<net.minecraft.tags.TagKey<EntityType<?>>> SHAPE = List.of(
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.SPITTERS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.CRUSHERS
    );

    /** Two Minecraft days (ticks). */
    public static final long BIRTH_RAID_DELAY_TICKS = 48000L;

    /** Culprits closer together than this share one raid; further apart and each gets their own. */
    private static final double CLUSTER_RADIUS_BLOCKS = 64.0;

    private static final double CLUSTER_RADIUS_SQUARED = CLUSTER_RADIUS_BLOCKS * CLUSTER_RADIUS_BLOCKS;

    /** How far from its quarry a party materializes. */
    private static final double SPAWN_SPREAD_BLOCKS = 12.0;

    private final List<Pending> pending;

    private record Pending(
        long dueTick,
        String locationId,
        List<UUID> targets
    ) {}

    public IrradiatedBirthRaid() {
        this.pending = new ArrayList<>();
    }

    private IrradiatedBirthRaid(List<Pending> pending) {
        this.pending = pending;
    }

    /** Called at conversion. Records every player the hive holds responsible; one shot. */
    public static void schedule(ServerLevel level, HiveLocation location, List<UUID> culprits) {
        if (culprits.isEmpty()) {
            return;
        }

        var data = getOrCreate(level);
        data.pending.add(
            new Pending(level.getGameTime() + BIRTH_RAID_DELAY_TICKS, location.id().value().toString(), List.copyOf(culprits))
        );
        data.setDirty();

        Alien.LOGGER.info(
            "Nuke: hive {} will answer for its own birth in {} ticks, against {} player(s)",
            location.id().value(),
            BIRTH_RAID_DELAY_TICKS,
            culprits.size()
        );
    }

    public static void tick(MinecraftServer server) {
        for (var level : server.getAllLevels()) {
            var data = level.getDataStorage().get(factory(), DATA_NAME);
            if (data == null || data.pending.isEmpty()) {
                continue;
            }

            var now = level.getGameTime();
            var changed = false;

            // A due entry is only dropped once every culprit has been answered: anyone offline (or elsewhere) stays
            // pending, so logging out delays their raid but never cancels it. Only killing the hive does.
            for (var entry : new ArrayList<>(data.pending)) {
                if (entry.dueTick() > now) {
                    continue;
                }

                var stillOwed = answer(level, entry);
                if (stillOwed != entry) {
                    data.pending.remove(entry);
                    if (stillOwed != null) {
                        data.pending.add(stillOwed);
                    }
                    changed = true;
                }
            }

            if (changed) {
                data.setDirty();
            }
        }
    }

    /**
     * Answers one pending raid against every culprit who is here now.
     *
     * @return null when the debt is settled; {@code entry} itself when nobody could be raided yet; otherwise a new
     *         entry holding only the culprits still owed a raid
     */
    private static @org.jetbrains.annotations.Nullable Pending answer(ServerLevel level, Pending entry) {
        var location = findLocation(level, entry.locationId());

        // The hive died before the raid: that cancels it, and counts as settled.
        if (location == null || !location.isAlive() || !IrradiatedHiveRules.isIrradiated(location)) {
            Alien.LOGGER.info("Nuke: birth raid for {} cancelled - the hive did not survive to send it", entry.locationId());
            return null;
        }

        var present = new ArrayList<ServerPlayer>();
        var absent = new ArrayList<UUID>();
        for (var targetId : entry.targets()) {
            var player = level.getServer().getPlayerList().getPlayer(targetId);

            // A creative or spectator culprit counts as not home, not as answered (they can't be targeted), so it
            // waits.
            if (player != null && player.level() == level && !player.isCreative() && !player.isSpectator()) {
                present.add(player);
            } else {
                absent.add(targetId);
            }
        }

        // Nobody raidable: keep the entry and retry.
        if (present.isEmpty()) {
            return entry;
        }

        for (var cluster : clusterByDistance(present)) {
            sendRaid(level, location, cluster);
        }

        return absent.isEmpty() ? null : new Pending(entry.dueTick(), entry.locationId(), List.copyOf(absent));
    }

    /**
     * Groups culprits near each other into one party: the first ungrouped player seeds a cluster and anyone in range
     * joins it.
     */
    private static List<List<ServerPlayer>> clusterByDistance(List<ServerPlayer> players) {
        var clusters = new ArrayList<List<ServerPlayer>>();
        var remaining = new ArrayList<>(players);

        while (!remaining.isEmpty()) {
            var seed = remaining.remove(0);
            var cluster = new ArrayList<ServerPlayer>();
            cluster.add(seed);

            remaining.removeIf(other -> {
                if (other.position().distanceToSqr(seed.position()) > CLUSTER_RADIUS_SQUARED) {
                    return false;
                }
                cluster.add(other);
                return true;
            });

            clusters.add(cluster);
        }

        return clusters;
    }

    /**
     * Sends a raid conjured for free: nothing is drawn from or checked against the reserves, since it is a penalty to
     * the player, not a cost to the hive. {@code markSpawnedFromReserves} is not used, or the raiders would be gifted
     * to the hive's bank when they unload; maturity is set directly instead.
     */
    private static void sendRaid(ServerLevel level, HiveLocation location, List<ServerPlayer> cluster) {
        var quarry = cluster.get(0);
        var cap = com.alien.common.gameplay.hive.empress.EmpressCaps.scale(
            location,
            HiveLocationRegistry.INSTANCE.config().attackPartyMaxSize()
        );

        var sent = 0;
        var roster = conjureRoster(location, cap);

        for (var type : roster) {
            if (spawnRaider(level, location, type, quarry)) {
                sent++;
            }
        }

        if (sent <= 0) {
            return;
        }

        announce(level, cluster, quarry);
        Alien.LOGGER.info(
            "Nuke: birth raid from {} - {} raider(s) against {} player(s)",
            location.id().value(),
            sent,
            cluster.size()
        );
    }

    /**
     * Builds the wave from caste tags in the hive's strain, not from what is banked. Walks {@code SHAPE} until the cap
     * is reached, counting what was actually added since castes the strain lacks are skipped.
     */
    private static List<EntityType<?>> conjureRoster(HiveLocation location, int cap) {
        var roster = new ArrayList<EntityType<?>>();
        var variant = location.lineageVariantOrNull();

        if (variant == null || cap <= 0) {
            return roster;
        }

        while (roster.size() < cap) {
            var addedThisPass = false;

            for (var casteTag : SHAPE) {
                if (roster.size() >= cap) {
                    break;
                }

                var type = CasteResolver.entityTypeForCaste(variant, casteTag);

                if (type != null) {
                    roster.add(type);
                    addedThisPass = true;
                }
            }

            // Nothing in the shape exists for this strain - stop rather than spin.
            if (!addedThisPass) {
                break;
            }
        }

        return roster;
    }

    private static boolean spawnRaider(ServerLevel level, HiveLocation location, EntityType<?> type, ServerPlayer quarry) {
        var entity = type.create(level);
        if (entity == null) {
            return false;
        }

        var x = quarry.getX() + (level.random.nextDouble() - 0.5) * SPAWN_SPREAD_BLOCKS * 2.0;
        var z = quarry.getZ() + (level.random.nextDouble() - 0.5) * SPAWN_SPREAD_BLOCKS * 2.0;
        // Onto real ground near that spot, never inside a hillside, in mid-air or under water.
        var ground = com.alien.common.gameplay.hive.convoy.ConvoyMaterialization.groundSpawnPosNear(
            type,
            level,
            net.minecraft.core.BlockPos.containing(x, quarry.getY(), z)
        );
        if (ground == null) {
            entity.discard();
            return false;
        }
        entity.moveTo(ground.getX() + 0.5, ground.getY(), ground.getZ() + 0.5, level.random.nextFloat() * 360.0F, 0.0F);

        if (entity instanceof Mob mob) {
            // Free: landing in a hive's claim must not charge that hive or join the raider to it.
            com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil.finalizeFreeSpawn(level, mob, quarry.blockPosition());
            mob.setPersistenceRequired();
            mob.setTarget(quarry);
        }

        level.addFreshEntityWithPassengers(entity);
        if (level.getEntity(entity.getUUID()) != entity) {
            return false; // another mod cancelled the join
        }

        // Fully grown on arrival, set directly rather than through ReserveSpawnUtil (see sendRaid).
        if (entity instanceof com.alien.common.gameplay.entity.living.alien.Alien alien) {
            alien.getMoltingManager().skipToFullMaturity();
        }
        return true;
    }

    /** The roar plays where they land; the line goes to everyone's chat. */
    private static void announce(ServerLevel level, List<ServerPlayer> cluster, ServerPlayer quarry) {
        level.playSound(
            null,
            quarry.getX(),
            quarry.getY(),
            quarry.getZ(),
            AlienSoundEvents.ENTITY_HARBINGER_ROAR_3.get(),
            SoundSource.HOSTILE,
            8.0F,
            1.0F
        );

        var line = Component
            .literal("Your nuclear fire shattered their home, but baptized something worse. Now, you face its irradiated fury.")
            .withStyle(ChatFormatting.DARK_RED);

        cluster.forEach(player -> player.displayClientMessage(line, false));
    }

    private static @org.jetbrains.annotations.Nullable HiveLocation findLocation(ServerLevel level, String locationId) {
        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }

            var faction = Alien.MOD.factions().get(factionId);
            if (
                faction == null
                    || !(faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage)
            ) {
                continue;
            }

            for (var location : lineage.locationsById().values()) {
                if (location.id().value().toString().equals(locationId)) {
                    return location;
                }
            }
        }

        return null;
    }

    public static IrradiatedBirthRaid getOrCreate(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(factory(), DATA_NAME);
    }

    /** Cached: asked for every tick per level, and the factory is immutable. */
    private static final Factory<IrradiatedBirthRaid> FACTORY = new Factory<>(IrradiatedBirthRaid::new, IrradiatedBirthRaid::load, null);

    private static Factory<IrradiatedBirthRaid> factory() {
        return FACTORY;
    }

    private static IrradiatedBirthRaid load(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        var pending = new ArrayList<Pending>();
        var list = tag.getList(NBT_PENDING, Tag.TAG_COMPOUND);

        for (var index = 0; index < list.size(); index++) {
            var entry = list.getCompound(index);
            var targets = new ArrayList<UUID>();
            var targetList = entry.getList(NBT_TARGETS, Tag.TAG_INT_ARRAY);

            for (var t = 0; t < targetList.size(); t++) {
                targets.add(net.minecraft.nbt.NbtUtils.loadUUID(targetList.get(t)));
            }

            pending.add(new Pending(entry.getLong(NBT_DUE), entry.getString(NBT_LOCATION), targets));
        }

        return new IrradiatedBirthRaid(pending);
    }

    @Override
    public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        var list = new ListTag();

        for (var entry : pending) {
            var entryTag = new CompoundTag();
            entryTag.putLong(NBT_DUE, entry.dueTick());
            entryTag.putString(NBT_LOCATION, entry.locationId());

            var targets = new ListTag();
            entry.targets().forEach(target -> targets.add(net.minecraft.nbt.NbtUtils.createUUID(target)));
            entryTag.put(NBT_TARGETS, targets);

            list.add(entryTag);
        }

        tag.put(NBT_PENDING, list);
        return tag;
    }
}
