package com.alien.common.gameplay.hive.faction;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.faction.v1.FactionMember;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * Adopts the hive's own strays. Membership is only granted in {@code Alien.finalizeSpawn} inside a claim, so e.g. a
 * chestburster born in the field and everything it grows into is never a member. A xenomorph in the claim with no
 * lineage is adopted for free; one of another strain, or from another lineage, is left alone for the fighting to
 * decide.
 */
public final class HiveStrayAdoption {

    /** Coarse cadence for bookkeeping repair; the same 200-tick beat as structure growth. */
    public static final long TICK_INTERVAL = 200L;

    /** Vertical reach around the claim when sweeping; a stray may be several floors above or below. */
    private static final double VERTICAL_REACH = 48.0;

    private HiveStrayAdoption() {
        throw new UnsupportedOperationException();
    }

    public static void run(ServerLevel level, HiveLocation location) {
        if (!location.isAlive()) {
            return;
        }

        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return;
        }

        var factions = Alien.MOD.factions();
        var lineageFaction = factions.get(location.lineageFactionId());
        if (lineageFaction == null) {
            return;
        }

        var adopted = 0;
        var culled = 0;

        for (var candidate : sweep(level, location)) {
            // A captive or graced queen is nobody's stray (capture severs her lineage), so she is skipped until free.
            if (
                candidate instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen
                    && !com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.mayJoinHive(queen)
            ) {
                continue;
            }

            // Already ours, or somebody else's: hasMember on our lineage answers the first, belongsToAnotherLineage the
            // second.
            if (lineageFaction.membership().hasMember(FactionMember.entity(candidate))) {
                continue;
            }

            if (belongsToAnotherLineage(candidate)) {
                // Another hive's xenomorph is never culled here, whatever its strain: war and neighbours are for the
                // fighting.
                continue;
            }

            // A name-tagged, leashed or ridden, growth-suppressed, held (chained, corded, netted, frozen, AI off) or
            // caged xeno is a player's pet or specimen, not a stray to adopt. Cage test last (costly).
            if (
                candidate.hasCustomName()
                    || candidate.isLeashed()
                    || candidate.isPassenger()
                    || candidate.isPoisoned()
                    || com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(candidate)
                    || com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(level, candidate)
            ) {
                continue;
            }

            if (!FactionVariantPolicy.variantMatches(candidate, variant)) {
                // A wrong-strain stray can't join; leave it to the hive's fighters (counted for the log only).
                culled++;
                continue;
            }

            // join() is idempotent and re-checks the variant, so this can't admit a stranger.
            LocationMembership.join(location, candidate);
            adopted++;
        }

        if (adopted > 0 || culled > 0) {
            Alien.LOGGER.info(
                "Hive at {}: adopted {} unaffiliated xenomorph(s); {} rival-strain stray(s) in its claim left to its fighters.",
                location.centerPos(),
                adopted,
                culled
            );
        }
    }

    /**
     * Xenomorphs standing inside the claimed chunks. One query over the claim's bounding box, then a per-entity chunk
     * check, rather than one query per claimed chunk.
     */
    private static List<Xenomorph> sweep(ServerLevel level, HiveLocation location) {
        var claimed = location.claimedChunks();

        if (claimed.isEmpty()) {
            return List.of();
        }

        var minChunkX = Integer.MAX_VALUE;
        var minChunkZ = Integer.MAX_VALUE;
        var maxChunkX = Integer.MIN_VALUE;
        var maxChunkZ = Integer.MIN_VALUE;

        for (var chunkPos : claimed) {
            minChunkX = Math.min(minChunkX, chunkPos.x);
            minChunkZ = Math.min(minChunkZ, chunkPos.z);
            maxChunkX = Math.max(maxChunkX, chunkPos.x);
            maxChunkZ = Math.max(maxChunkZ, chunkPos.z);
        }

        var box = new AABB(
            minChunkX * 16.0,
            location.hiveFloorY() - VERTICAL_REACH,
            minChunkZ * 16.0,
            maxChunkX * 16.0 + 16.0,
            location.hiveCeilingY() + VERTICAL_REACH,
            maxChunkZ * 16.0 + 16.0
        );

        var found = new ArrayList<Xenomorph>();

        for (var xenomorph : level.getEntitiesOfClass(Xenomorph.class, box, Entity::isAlive)) {
            if (claimed.contains(xenomorph.chunkPosition()) && xenomorph.getType().is(AlienEntityTypeTags.XENOMORPHS)) {
                found.add(xenomorph);
            }
        }

        return found;
    }

    /** Whether this xenomorph is a member of some other lineage (membership lives in BLib's faction tables). */
    private static boolean belongsToAnotherLineage(Xenomorph xenomorph) {
        var factions = Alien.MOD.factions();

        // getFactionIds is BLib's reverse index, so this is a lookup per stray, not a walk over every faction.
        for (var factionId : factions.getFactionIds(xenomorph.getUUID())) {
            var faction = factions.get(factionId);

            if (faction != null && faction.data() instanceof LineageFactionData) {
                return true;
            }
        }

        return false;
    }
}
