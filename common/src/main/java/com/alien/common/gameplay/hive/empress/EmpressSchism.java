package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * A second empress spawned into a hive that already has one on its eggsack always leaves. In order: if the lineage has
 * room she founds a new hive for it; if it is full but a hive still has an ordinary queen she takes that throne; if
 * every hive has an empress she founds her own rival lineage. The order matters: a schism only happens when the empire
 * has no room for her.
 */
public final class EmpressSchism {

    private EmpressSchism() {}

    /** Sends a displaced duplicate empress wherever the lineage's state says she belongs. */
    public static void relocate(
        ServerLevel level,
        Empress empress,
        HiveLocation occupied,
        LineageFactionData lineage
    ) {
        // A downed empress goes nowhere: nothing should re-task her while she waits to be finished or rescued.
        if (empress.isIncapacitated()) {
            return;
        }

        var config = HiveLocationRegistry.INSTANCE.config();
        var cap = Math.min(config.maxLocationsPerLineage(), config.maxLocationsUnderEmpress());

        // 1. Room in the empire: she founds another hive for it.
        if (lineage.activeLocationCount() < cap) {
            Alien.LOGGER.info(
                "Empress {} displaced from {} - the lineage has room, so she leaves to found for it",
                empress.getUUID(),
                occupied.id()
            );
            departToFound(level, empress, false);
            return;
        }

        // 2. Full, but a hive still has an ordinary queen: she travels there by succession convoy and takes it.
        for (var sibling : lineage.locationsById().values()) {
            if (!sibling.isAlive() || sibling.id().equals(occupied.id())) {
                continue;
            }
            // A hive already waiting for another empress's succession convoy is taken: its single saved-empress slot
            // would be overwritten and that empress deleted.
            if (sibling.pendingEmpressTag() != null) {
                continue;
            }
            if (!hasSittingEmpress(sibling)) {
                Alien.LOGGER.info(
                    "Empress {} displaced from {} - the lineage is at cap, but {} still has an ordinary queen",
                    empress.getUUID(),
                    occupied.id(),
                    sibling.id()
                );
                dispatchSuccessionConvoy(level, empress, occupied, sibling, lineage);
                return;
            }
        }

        // 3. Every throne taken: a schism. She founds her own lineage as a rival.
        Alien.LOGGER.info(
            "Empress {} displaced from {} - every hive is held, so she breaks away as a RIVAL",
            empress.getUUID(),
            occupied.id()
        );
        departToFound(level, empress, true);
    }

    /**
     * Sends her to the sibling throne as a {@code Convoy.Migration} carrying her, since sibling hives are usually far
     * away in unloaded chunks and she couldn't walk there. The composition is empty: the hive she leaves keeps
     * everything.
     */
    private static void dispatchSuccessionConvoy(
        ServerLevel level,
        Empress empress,
        HiveLocation from,
        HiveLocation to,
        LineageFactionData lineage
    ) {
        empress.getEmpressOvipositorManager().abandonOvipositor();

        var convoy = new com.alien.common.gameplay.hive.convoy.Convoy.Migration(
            com.alien.common.gameplay.hive.convoy.ConvoyId.fresh(),
            lineage.factionId(),
            from.dimension(),
            from.id(),
            to.id(),
            new net.minecraft.world.phys.Vec3(
                from.centerPos().getX() + 0.5,
                from.centerPos().getY() + 0.5,
                from.centerPos().getZ() + 0.5
            ),
            to.centerPos(),
            new com.blib.api.common.entity.v1.EntityReserves(),
            0,
            true,
            level.getGameTime()
        );
        // She travels as her saved data on the destination, and is seated there when the convoy arrives
        // (ConvoyArrival.arriveMigration). If she can't be saved she stays here instead of being deleted.
        var saved = new net.minecraft.nbt.CompoundTag();
        if (!empress.saveAsPassenger(saved)) {
            Alien.LOGGER.warn("Empress {} could not be saved for her succession convoy; she stays at {}", empress.getUUID(), from.id());
            return;
        }

        to.setPendingEmpressTag(saved);
        lineage.convoys().add(convoy);
        lineage.markDirty();

        // Remove her: the convoy is her now, or the lineage would have two of her.
        empress.discard();
    }

    /**
     * Turns her out of the hive to dig and found elsewhere, under the normal spread-zone rules. A schism is remembered
     * so her new lineage gets the grace period; otherwise the absorption roll would swallow it at once.
     */
    private static void departToFound(ServerLevel level, Empress empress, boolean schism) {
        // Her sack belongs to the hive she is leaving.
        empress.getEmpressOvipositorManager().abandonOvipositor();

        // Then pick an anchor and found. Founding takes any Xenomorph (HiveLocationFoundingService and SpreadZoneCheck
        // only need its id, variant, level and position), which is what lets an empress found.
        var anchor = pickDepartureAnchor(level, empress);
        if (anchor == null) {
            Alien.LOGGER.info(
                "Empress {} could not find anywhere to found - she remains displaced",
                empress.getUUID()
            );
            return;
        }

        if (schism) {
            SCHISM_PENDING.add(empress.getUUID());
        }

        empress.beginForcedDescent(anchor);
    }

    /**
     * Minimum blocks between the column's surface and the anchor. The 26-40 band is only a preference: the anchor is
     * pushed down to sit under the real surface, so shallow (e.g. superflat) worlds don't found in mid-air.
     */
    private static final int MIN_COVER_BLOCKS = 3;

    private static int anchorDepth(ServerLevel level, Empress empress, ChunkPos candidate) {
        var rolled = EMPRESS_ANCHOR_Y_MIN
            + empress.getRandom().nextInt(EMPRESS_ANCHOR_Y_MAX - EMPRESS_ANCHOR_Y_MIN + 1);

        var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(level);
        var remapped = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles
            .remapFromOverworldBand(rolled, profile);

        // WORLD_SURFACE, not MOTION_BLOCKING, so leaves and fluids don't count as ground (see
        // SpreadZoneCheck.isTooShallow).
        var middle = candidate.getMiddleBlockPosition(0);
        var surface = level.getHeight(
            net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
            middle.getX(),
            middle.getZ()
        );

        var deepestAllowed = surface - MIN_COVER_BLOCKS;
        // The terrain floor (HiveWorldHeight), not the build floor; the same without a height mod.
        var floor = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) + 1;

        // No room at all (a thin superflat): use the lowest buildable block rather than a tower.
        if (deepestAllowed < floor) {
            return floor;
        }

        return Math.max(floor, Math.min(remapped, deepestAllowed));
    }

    /**
     * Sends a lone empress (no lineage, no hive) to dig her own: an anchor in the depth band, a descent, a founding.
     */
    public static void foundAlone(ServerLevel level, Empress empress) {
        departToFound(level, empress, false);
    }

    /**
     * Somewhere legal for a displaced empress to dig to: nearest first, checked with the same spread rules as an
     * ordinary founding at the depth she will found at. Null means she stays put.
     */
    private static @org.jetbrains.annotations.Nullable net.minecraft.core.BlockPos pickDepartureAnchor(
        ServerLevel level,
        Empress empress
    ) {
        var here = empress.chunkPosition();
        for (var radius = MIN_DEPARTURE_CHUNKS; radius <= MAX_DEPARTURE_CHUNKS; radius++) {
            for (var dx = -radius; dx <= radius; dx++) {
                for (var dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue; // ring walk, nearest legal ground first
                    }
                    var candidate = new net.minecraft.world.level.ChunkPos(here.x + dx, here.z + dz);
                    if (!level.getChunkSource().hasChunk(candidate.x, candidate.z)) {
                        continue;
                    }
                    if (
                        com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE
                            .getByChunk(level.dimension(), candidate) != null
                    ) {
                        continue;
                    }
                    // Probe at the depth she will found at; the arrival check runs at the anchor.
                    var anchorY = anchorDepth(level, empress, candidate);
                    var probe = candidate.getMiddleBlockPosition(anchorY);
                    if (com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.wouldAllow(empress, probe)) {
                        return probe;
                    }
                }
            }
        }
        return null;
    }

    /**
     * The overworld depth band a founding empress digs to (y 26-40), remapped per dimension. Kept below the surface
     * rule's ceiling so a legal anchor never becomes an illegal founding.
     */
    private static final int EMPRESS_ANCHOR_Y_MIN = 26;

    private static final int EMPRESS_ANCHOR_Y_MAX = 40;

    /** Far enough that she isn't founding on her old hive's doorstep, in chunks. */
    private static final int MIN_DEPARTURE_CHUNKS = 4;

    /** Search radius limit, in chunks. */
    private static final int MAX_DEPARTURE_CHUNKS = 12;

    /**
     * Empresses who left as rivals and haven't founded yet; {@link #onFounded} stamps the grace once their lineage
     * exists. In memory only: after a restart she founds without grace, failing toward normal behaviour.
     */
    private static final java.util.Set<java.util.UUID> SCHISM_PENDING =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Stamps the grace period if this founder left as a rival. Call when a new lineage is founded. */
    public static void onFounded(net.minecraft.world.level.Level level, java.util.UUID founderId, LineageFactionData lineage) {
        if (!SCHISM_PENDING.remove(founderId)) {
            return;
        }
        lineage.beginSchismGrace(level.getGameTime() + SCHISM_GRACE_TICKS);
        Alien.LOGGER.info("Empress {} founded a breakaway lineage - 3 day grace period begins", founderId);
    }

    /** Schism grace: 3 Minecraft days. */
    private static final long SCHISM_GRACE_TICKS = 3L * 24000L;

    /**
     * Reads the persisted seat, not the world: most sibling hives aren't loaded, so an entity scan would report no
     * empress and send her to an occupied throne.
     */
    private static boolean hasSittingEmpress(HiveLocation location) {
        return location.hasSittingEmpress();
    }
}
