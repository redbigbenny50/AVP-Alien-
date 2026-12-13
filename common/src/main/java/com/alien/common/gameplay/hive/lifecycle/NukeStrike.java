package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.HiveFootprint;
import com.alien.common.gameplay.hive.structure.HiveRouter;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.UUID;

/**
 * What a nuke does to the hives it reaches, by territory rather than entities: AVP: Human's own loop only covers the
 * blast radius, while the irradiated biome reaches much further. Aberrant hives die (members killed so loot drops,
 * location removed); normal and nether hives convert ({@code NukeConversion}); irradiated hives are unaffected.
 */
public final class NukeStrike {

    /**
     * How far the fallout biome reaches: AVP: Human's NuclearExplosionUtil.FALLOUT_RADIUS_IN_CHUNKS (16) chunks. A
     * mirror, as avp_alien can't link to that class; change both together.
     */
    public static final int FALLOUT_REACH_BLOCKS = 16 * 16;

    private NukeStrike() {
        throw new UnsupportedOperationException();
    }

    /**
     * Called when a nuke detonates. A hive is hit if either the biome or the blast radius reaches its territory, so
     * today only the larger matters; both are passed for a future tighter conversion rule.
     */
    public static void onDetonation(ServerLevel level, Vec3 center, int biomeRadius, int blastRadius) {
        var reach = Math.max(biomeRadius, blastRadius);

        // Walk lineages (a location alone can't give the LineageFactionData a kill needs), snapshotting both levels
        // because killing a location mutates the faction ids and locationsById.
        for (var factionId : new ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }

            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }

            if (!lineage.dimension().equals(level.dimension())) {
                continue;
            }

            for (var location : new ArrayList<>(lineage.locationsById().values())) {
                if (!location.isAlive() || !territoryReached(location, center, reach)) {
                    continue;
                }

                var variant = location.lineageVariantOrNull();
                if (variant == null) {
                    continue;
                }

                switch (variant) {
                    // The weak line can't take it: the hive ends here.
                    case ABERRANT -> destroy(level, location, lineage, center);

                    // Everything else is converted; see NukeConversion.
                    case NORMAL, NETHER -> NukeConversion.convert(level, location, lineage);

                    // Already irradiated: nothing to do, so a second nuke can't re-convert it.
                    case IRRADIATED -> {}
                }
            }
        }
    }

    /**
     * Every player this hive holds responsible, for the birth raid: anyone in the territory at the blast, anyone who
     * has fought the hive, and anyone the visit ledger saw inside. {@link #resolveCulprit} picks a single one.
     */
    public static java.util.List<UUID> resolveAllCulprits(ServerLevel level, HiveLocation location) {
        var culprits = new java.util.LinkedHashSet<UUID>();

        for (var player : level.players()) {
            // Creative and spectator players aren't culprits.
            if (com.alien.common.util.AlienPredicates.isIgnoredByHive(player)) {
                continue;
            }
            if (HiveFootprint.contains(location, player.getX(), player.getZ())) {
                culprits.add(player.getUUID());
            }
        }

        culprits.addAll(location.attackCampaigns().keySet());
        culprits.addAll(location.territoryVisits().keySet());

        return new ArrayList<>(culprits);
    }

    /**
     * The one player this hive blames, decided per hive: whoever was inside the territory (a column, X and Z only)
     * nearest the blast; else the longest attacker in the campaign ledger; else the earliest visitor, which catches
     * someone who planted a warhead and left.
     */
    private static @Nullable UUID resolveCulprit(ServerLevel level, HiveLocation location, Vec3 center) {
        UUID closest = null;
        var closestDistance = Double.MAX_VALUE;

        for (var player : level.players()) {
            if (com.alien.common.util.AlienPredicates.isIgnoredByHive(player)) {
                continue; // see resolveAllCulprits
            }
            if (!HiveFootprint.contains(location, player.getX(), player.getZ())) {
                continue;
            }

            var distance = player.position().distanceToSqr(center);
            if (distance < closestDistance) {
                closestDistance = distance;
                closest = player.getUUID();
            }
        }

        if (closest != null) {
            return closest;
        }

        // Nobody present: whoever has spent longest fighting this hive.
        UUID longestFighting = null;
        var longestDwell = -1L;

        for (var entry : location.attackCampaigns().entrySet()) {
            var dwell = entry.getValue().dwellTicks();
            if (dwell > longestDwell) {
                longestDwell = dwell;
                longestFighting = entry.getKey();
            }
        }

        if (longestFighting != null) {
            return longestFighting;
        }

        // Still nobody: the earliest visitor, which catches someone who planted a warhead without fighting.
        UUID firstVisitor = null;
        var earliestVisit = Long.MAX_VALUE;

        for (var entry : location.territoryVisits().entrySet()) {
            if (entry.getValue() < earliestVisit) {
                earliestVisit = entry.getValue();
                firstVisitor = entry.getKey();
            }
        }

        return firstVisitor;
    }

    /**
     * Whether a blast of {@code reach} blocks touches this hive's territory square (extents from {@link HiveRouter}),
     * measured to the nearest point so clipping a corner counts.
     */
    private static boolean territoryReached(HiveLocation location, Vec3 center, int reach) {
        return HiveFootprint.distanceTo(location, center.x, center.z) <= reach;
    }

    private static void destroy(ServerLevel level, HiveLocation location, LineageFactionData lineage, Vec3 center) {
        // Read both before the kill: the death handler tears down the location, its influence and its attack ledger.
        var empressInfluenced = location.isEmpressInfluenced();
        var culprit = resolveCulprit(level, location, center);

        var killed = killMembersInside(level, location);
        halveSurvivingVats(level, location);

        // Through LocationDeathHandler so the advancement, lineage kill credit and faction cleanup all happen. With
        // no attributable player (e.g. redstone), it is recorded as an admin kill.
        if (culprit == null) {
            LocationDeathHandler.killAdmin(level, location, lineage, "nuclear detonation with no attributable player");
        } else {
            LocationDeathHandler.killByPlayer(level, location, lineage, culprit);
        }

        // An empress retaliates a day later if she survives; see NukeRetribution.
        if (empressInfluenced && culprit != null) {
            NukeRetribution.schedule(level, location.lineageFactionId().toString(), culprit);
        }

        Alien.LOGGER.info(
            "Nuke: aberrant hive {} caught in the blast - {} loaded members killed, location removed",
            location.id().value(),
            killed
        );
    }

    /**
     * Kills only the members inside the territory, with loot. Members elsewhere (captured, penned, frozen) survive and
     * are re-homed through lineage membership, or drift free if none is left.
     */
    private static int killMembersInside(ServerLevel level, HiveLocation location) {
        var killed = 0;

        for (var members : location.loadedMembersByType().values()) {
            for (var memberId : new ArrayList<>(members)) {
                if (!(level.getEntity(memberId) instanceof LivingEntity member) || !member.isAlive()) {
                    continue;
                }

                if (!HiveFootprint.contains(location, member.getX(), member.getZ())) {
                    continue;
                }

                killOutright(member);
                killed++;
            }
        }

        return killed;
    }

    /**
     * The nuke's own lethal hit, shared with NukeConversion. A queen or empress is only downed by a lethal blow, and a
     * downed royal ignores damage with no attacker, so the explosion alone leaves her alive at 1 HP. The /kill damage
     * is the one blow a downed royal always dies to, so it finishes whoever is still standing. Only this deliberate
     * path uses it; stray sourceless damage still can't end a downed royal.
     */
    static void killOutright(LivingEntity member) {
        member.hurt(member.damageSources().explosion(null, null), com.alien.common.util.LethalDamage.AMOUNT);
        if (member.isAlive() && !member.isDeadOrDying()) {
            // The hurt cooldown would otherwise swallow a second blow that is not bigger than the first.
            member.invulnerableTime = 0;
            member.hurt(member.damageSources().genericKill(), com.alien.common.util.LethalDamage.AMOUNT);
        }
    }

    /**
     * Vats outside the blast keep half their contents, so nuking pays worse than taking a hive apart. Vats inside the
     * blast are destroyed by the explosion.
     */
    private static void halveSurvivingVats(ServerLevel level, HiveLocation location) {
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
                if (blockEntity instanceof JellyVatBlockEntity vat && vat.getFillLevel() > 0) {
                    vat.setFillLevel(vat.getFillLevel() / 2);
                }
            }
        }
    }
}
