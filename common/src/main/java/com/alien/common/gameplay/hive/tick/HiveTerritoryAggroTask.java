package com.alien.common.gameplay.hive.tick;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Retargets loaded hive xenomorphs when a threat is in the location's claimed chunks: trespassing players, hated
 * non-player enemies ({@code HATED_BY_XENOMORPHS} or {@code XENOMORPH_THREAT_3_HIGH_DANGER}), rival-strain xenos, and
 * ordinary monsters inside the hive (vermin).
 */
public final class HiveTerritoryAggroTask {

    private static final long INTERVAL_TICKS = 20L;

    /**
     * A player's dwell only accrues while they've damaged a member within this window, so fighting differs from passing
     * through.
     */
    private static final long HOSTILE_RECENCY_TICKS = 100L; // 5 s

    private HiveTerritoryAggroTask() {}

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    public static void run(ServerLevel level, HiveLocation location) {
        var everyone = intrudersInTerritory(level, location);

        // The visit log and dwell timer see every intruder, vermin included; who gets pulled off work is a separate
        // question.
        recordVisitors(level, location, everyone);
        trackIntrusionDwell(level, location, everyone);

        if (everyone.isEmpty()) {
            return;
        }

        // Two classes, two responses: threats call the whole hive; vermin only reach members with nothing else on (see
        // aggroMembers).
        var threats = new ArrayList<LivingEntity>();
        var vermin = new ArrayList<LivingEntity>();

        for (var intruder : everyone) {
            if (isHatedNonPlayer(intruder) || !(intruder instanceof Monster) || intruder instanceof Player) {
                threats.add(intruder);
            } else if (isVerminInsideTheHive(intruder, location)) {
                vermin.add(intruder);
            } else {
                threats.add(intruder); // rival-strain xenomorphs and anything else the scan admitted
            }
        }

        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }

            aggroMembers(level, entry.getValue(), threats, vermin);
        }
    }

    /**
     * Notes everyone who turns up, hostile or not. Unlike the dwell map ("who has been fighting us") this answers "who
     * has been here", catching someone who walked in quietly. Only the first sighting is kept, so it reads in order of
     * arrival.
     */
    private static void recordVisitors(ServerLevel level, HiveLocation location, List<LivingEntity> intruders) {
        var currentTick = level.getGameTime();

        for (var intruder : intruders) {
            if (intruder instanceof net.minecraft.server.level.ServerPlayer player) {
                location.recordTerritoryVisit(player.getUUID(), currentTick);
            }
        }
    }

    /**
     * Accrues per-player dwell while inside the claim and recently hostile (within {@link #HOSTILE_RECENCY_TICKS});
     * past the intrusion threshold it begins a two-wave {@link com.alien.common.gameplay.hive.party.AttackCampaign}.
     * Re-engaging after a cleared campaign starts a fresh one.
     */
    private static void trackIntrusionDwell(ServerLevel level, HiveLocation location, List<LivingEntity> intruders) {
        var currentTick = level.getGameTime();
        var config = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.config();
        var dwellThreshold = config.attackIntrusionDwellTicks();

        for (var intruder : intruders) {
            if (!(intruder instanceof net.minecraft.server.level.ServerPlayer player)) {
                continue;
            }
            var campaign = location.attackCampaigns().get(player.getUUID());
            if (campaign == null) {
                // No hostile hit recorded yet (recordAttackByPlayer creates the entry), so nothing accrues.
                continue;
            }

            // Only accrue while the player has been hostile recently; a cleared campaign accrues toward a fresh one.
            var recentlyHostile = currentTick - campaign.lastHostileTick() <= HOSTILE_RECENCY_TICKS;
            if (!recentlyHostile) {
                continue;
            }

            if (campaign.campaignActive()) {
                // Active campaign already running — no re-accrual until it clears.
                continue;
            }

            if (campaign.cleared()) {
                // Re-intrusion after a cleared campaign: this hit already reset lastHostileTick, so restart the dwell.
                campaign.resetDwell();
                // cleared stays true until the threshold is re-crossed (beginCampaign() resets it), so one stray hit
                // doesn't re-arm.
            }

            campaign.addDwellTicks(INTERVAL_TICKS);

            if (campaign.dwellTicks() >= dwellThreshold) {
                campaign.beginCampaign(currentTick);
                com.alien.Alien.LOGGER.info(
                    "Hive: player {} intrusion threshold crossed at location {} — retribution campaign armed",
                    player.getUUID(),
                    location.id()
                );
            }
        }
    }

    /** The last claim-wide scan per hive, reused by every caller in the same tick. */
    private record Scan(
        ServerLevel level,
        long gameTime,
        List<LivingEntity> intruders
    ) {}

    private static final java.util.Map<HiveLocation, Scan> LAST_SCAN =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Public: the vent defence, throne defence, brood bank, boss bar and succession all reuse this detection. Several
     * of them run on the same tick, so the claim-wide entity query runs once per hive per tick and later callers get a
     * fresh copy of that result (anything that died since is left out).
     */
    public static List<LivingEntity> intrudersInTerritory(ServerLevel level, HiveLocation location) {
        var now = level.getGameTime();
        var last = LAST_SCAN.get(location);
        if (last != null && last.level() == level && last.gameTime() == now) {
            var copy = new ArrayList<LivingEntity>(last.intruders().size());
            for (var intruder : last.intruders()) {
                if (intruder.isAlive() && !intruder.isRemoved()) {
                    copy.add(intruder);
                }
            }
            return copy;
        }
        var intruders = scanIntruders(level, location);
        LAST_SCAN.put(location, new Scan(level, now, List.copyOf(intruders)));
        return intruders;
    }

    /** Drops the cached scans so no world or entity is held past server stop. */
    public static void clearForServerStop() {
        LAST_SCAN.clear();
    }

    private static List<LivingEntity> scanIntruders(ServerLevel level, HiveLocation location) {
        var intruders = new ArrayList<LivingEntity>();

        // Players first. Creative and spectator players are not intruders; this is the single choke point every
        // intrusion consumer reads (visit log, dwell, vent defence), so filtering here covers them all.
        for (var player : level.players()) {
            if (player.isCreative() || player.isSpectator()) {
                continue;
            }
            if (location.claimedChunks().contains(new ChunkPos(player.blockPosition()))) {
                intruders.add(player);
            }
        }

        // Hated non-player enemies and rival-strain xenos inside the claim. Strains are always hostile, so a rival is
        // an invasion the whole location answers.
        var locationVariant = location.lineageVariantOrNull();
        var claimed = location.claimedChunks();

        if (claimed.isEmpty()) {
            return intruders;
        }

        // One entity query over the claim's bounding box, then filter, instead of a full-column query per claimed chunk
        // (529 for an empress hive), which was the mod's heaviest recurring cost.
        var minX = Integer.MAX_VALUE;
        var minZ = Integer.MAX_VALUE;
        var maxX = Integer.MIN_VALUE;
        var maxZ = Integer.MIN_VALUE;

        for (var chunk : claimed) {
            minX = Math.min(minX, chunk.getMinBlockX());
            minZ = Math.min(minZ, chunk.getMinBlockZ());
            maxX = Math.max(maxX, chunk.getMaxBlockX() + 1);
            maxZ = Math.max(maxZ, chunk.getMaxBlockZ() + 1);
        }

        var box = new AABB(minX, level.getMinBuildHeight(), minZ, maxX, level.getMaxBuildHeight(), maxZ);

        for (
            var entity : level.getEntitiesOfClass(
                LivingEntity.class,
                box,
                entity -> isHatedNonPlayer(entity)
                    || isRivalStrainXenomorph(entity, locationVariant)
                    || isVerminInsideTheHive(entity, location)
            )
        ) {
            // The chunk-membership test keeps the single box safe: claims aren't always rectangular, so entities on
            // unclaimed ground inside the box are dropped.
            if (claimed.contains(new ChunkPos(entity.blockPosition()))) {
                intruders.add(entity);
            }
        }

        return intruders;
    }

    /** A living xenomorph of a different strain than this location's lineage. */
    private static boolean isRivalStrainXenomorph(
        LivingEntity entity,
        @Nullable com.alien.common.model.alien.variant.AlienVariant locationVariant
    ) {
        if (locationVariant == null || !entity.isAlive() || entity.isRemoved()) {
            return false;
        }
        return entity.getType().is(AlienEntityTypeTags.XENOMORPHS)
            && entity instanceof com.alien.common.gameplay.entity.living.alien.Alien alien
            && !java.util.Objects.equals(alien.getVariant(), locationVariant);
    }

    /**
     * Ordinary monsters loose inside the hive are intruders too (e.g. zombies from a harvest chamber's spawner).
     * Mirrors {@code AlienPredicates}'s vermin rule exactly (a Monster, not ours, inside the slab), which made them
     * legal targets but never assigned one. The slab test keeps surface mobs above a deep hive from pulling the colony
     * up.
     */
    private static boolean isVerminInsideTheHive(LivingEntity entity, HiveLocation location) {
        if (!entity.isAlive() || entity.isRemoved() || !(entity instanceof Monster)) {
            return false;
        }

        // Ours are never vermin; rival strains are handled by isRivalStrainXenomorph, which knows about lineages.
        if (com.alien.Alien.MOD_ID.equals(EntityType.getKey(entity.getType()).getNamespace())) {
            return false;
        }

        return location.withinSlab(entity.blockPosition().getY());
    }

    private static boolean isHatedNonPlayer(LivingEntity entity) {
        if (!entity.isAlive() || entity.isRemoved()) {
            return false;
        }

        // avp_alien:hated_by_xenomorphs contains minecraft:player, and this feeds a LivingEntity sweep, so players must
        // be rejected here: they are handled only in the loop above, where creative and spectator are excluded.
        if (entity instanceof Player) {
            return false;
        }
        return entity.getType().is(AlienEntityTypeTags.HATED_BY_XENOMORPHS)
            || entity.getType().is(AlienEntityTypeTags.XENOMORPH_THREAT_3_HIGH_DANGER);
    }

    /**
     * Vermin do not pull workers off their jobs. Threats (a marine raid, a rival strain) call every adult; vermin only
     * reach members not mid-task, so haulers and builders don't drop their work every time a spider wanders in.
     */
    private static void aggroMembers(
        ServerLevel level,
        Set<UUID> memberIds,
        List<LivingEntity> intruders,
        List<LivingEntity> vermin
    ) {
        for (var memberId : memberIds) {
            var entity = level.getEntity(memberId);
            if (!(entity instanceof Xenomorph xenomorph) || !xenomorph.isAlive() || xenomorph.isRemoved()) {
                continue;
            }

            // Juveniles don't answer the call: setHiveIntruderTarget drives its own navigator, so Adolescent.setTarget
            // refusing is not enough.
            if (AlienPredicates.isJuvenile(xenomorph)) {
                continue;
            }

            var target = nearestTarget(xenomorph, intruders);

            // Nothing worth dropping a job for: fall back to vermin, only for members with no job.
            if (target == null && !vermin.isEmpty() && !isOccupiedWithATask(xenomorph)) {
                target = nearestTarget(xenomorph, vermin);
            }

            if (target != null) {
                xenomorph.setHiveIntruderTarget(target);
            }
        }
    }

    /**
     * Is this xenomorph mid-job? Carrying cargo (or being cargo), being in a party, or already having a target all
     * count, so vermin never pull a hauler off its delivery or a defender off the marine it is fighting.
     */
    private static boolean isOccupiedWithATask(Xenomorph xenomorph) {
        if (!xenomorph.getPassengers().isEmpty()) {
            return true; // hauling a host, an egg, or a rider of any kind
        }

        if (xenomorph.isPassenger()) {
            return true; // being hauled - it is cargo itself
        }

        if (xenomorph.partyMembership() != null) {
            return true;
        }

        return xenomorph.getTarget() != null;
    }

    private static @Nullable LivingEntity nearestTarget(Xenomorph xenomorph, List<LivingEntity> intruders) {
        LivingEntity nearest = null;
        var nearestDistanceSqr = Double.MAX_VALUE;

        for (var intruder : intruders) {
            if (!AlienPredicates.canAcquireTarget(xenomorph, intruder)) {
                continue;
            }

            var distanceSqr = xenomorph.distanceToSqr(intruder);
            if (distanceSqr < nearestDistanceSqr) {
                nearest = intruder;
                nearestDistanceSqr = distanceSqr;
            }
        }

        return nearest;
    }
}
