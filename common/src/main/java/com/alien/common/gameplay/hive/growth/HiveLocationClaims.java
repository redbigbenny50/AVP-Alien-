package com.alien.common.gameplay.hive.growth;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.id.VariantIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;

/**
 * Atomic claim/release helpers for {@link HiveLocation}. Each call updates the location's {@code claimedChunks} and
 * {@code chunkClaimTicks}, BLib's territory claim ({@link com.blib.api.common.mod.v1.model.access.BLibTerritoryAccess})
 * and the {@link HiveLocationRegistry} chunk index, so the three stay in sync. Use these instead of editing
 * {@code claimedChunks()} directly.
 */
public final class HiveLocationClaims {

    private static final int[][] CARDINAL_OFFSETS = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };

    private HiveLocationClaims() {}

    /**
     * Claims {@code chunk} for {@code location}. Returns true if the claim was newly added; false if the chunk was
     * already in the location's set.
     */
    public static boolean claim(ServerLevel level, HiveLocation location, ChunkPos chunk, long currentTick) {
        if (!location.claimedChunks().add(chunk)) {
            return false;
        }

        // Adopt any ruined vents here: a dormant vent stops ticking and can't notice a new hive, so the hive wakes it
        // on claim.
        reviveDormantVents(level, chunk);

        location.chunkClaimTicks().put(chunk, currentTick);
        HiveLocationRegistry.INSTANCE.onChunkClaimed(location, chunk);

        syncTerritoryClaim(level, location, chunk);

        return true;
    }

    /**
     * Releases {@code chunk} from {@code location}. Returns true if the claim was actually removed; false if the chunk
     * wasn't in the location's set.
     */
    public static boolean release(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        return release(level, location, chunk, false);
    }

    /**
     * Releases {@code chunk} from {@code location}. Center chunks are protected unless {@code allowCenterChunk} is
     * true, which is reserved for full location removal.
     */
    public static boolean release(
        ServerLevel level,
        HiveLocation location,
        ChunkPos chunk,
        boolean allowCenterChunk
    ) {
        return release(level, location, chunk, allowCenterChunk, !allowCenterChunk);
    }

    private static boolean release(
        ServerLevel level,
        HiveLocation location,
        ChunkPos chunk,
        boolean allowCenterChunk,
        boolean pruneDisconnected
    ) {
        if (!allowCenterChunk && chunk.equals(new ChunkPos(location.centerPos()))) {
            return false;
        }

        if (!location.claimedChunks().remove(chunk)) {
            return false;
        }

        location.chunkClaimTicks().remove(chunk);
        HiveLocationRegistry.INSTANCE.onChunkReleased(location, chunk);

        Alien.MOD.territory().removeClaim(level, chunk, location.id().value());
        removeNonLocationTierClaims(level, chunk);

        if (pruneDisconnected && location.claimedChunks().contains(new ChunkPos(location.centerPos()))) {
            releaseDisconnectedClaims(level, location);
        }

        return true;
    }

    public static void syncTerritoryClaim(ServerLevel level, HiveLocation location, ChunkPos chunk) {
        removeNonLocationTierClaims(level, chunk);
        Alien.MOD.territory().addClaim(level, chunk, location.id().value());
    }

    private static void removeNonLocationTierClaims(ServerLevel level, ChunkPos chunk) {
        for (var claimantId : new ArrayList<>(Alien.MOD.territory().getClaimants(level, chunk))) {
            if (LineageIds.isLineageId(claimantId) || VariantIds.isVariantId(claimantId)) {
                Alien.MOD.territory().removeClaim(level, chunk, claimantId);
            }
        }
    }

    /**
     * Releases any claimed chunk with no cardinally-adjacent path back to the centre. Returns how many were released.
     * <p>
     * Structure chunks are exempt: a chunk with a built piece is the hive itself and is connected through its halls,
     * and the chamber systems key on those claims. Without this, one mid-corridor release amputated every room beyond
     * it.
     */
    public static int releaseDisconnectedClaims(ServerLevel level, HiveLocation location) {
        // Build-free: no contiguity prune. Claims come from xenomorphs walking anywhere in the territory box, so
        // isolated pockets are normal and temporary; the radius box already bounds everything.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            return 0;
        }

        var centerChunk = new ChunkPos(location.centerPos());
        if (!location.claimedChunks().contains(centerChunk)) {
            return 0;
        }

        var connected = connectedClaims(location, centerChunk);
        if (connected.size() == location.claimedChunks().size()) {
            return 0;
        }

        var disconnected = new ArrayList<ChunkPos>();
        for (var chunk : location.claimedChunks()) {
            if (!connected.contains(chunk) && !location.structurePieceByChunk().containsKey(chunk)) {
                disconnected.add(chunk);
            }
        }

        for (var chunk : disconnected) {
            release(level, location, chunk, false, false);
        }

        if (!disconnected.isEmpty()) {
            Alien.LOGGER.info(
                "Hive: released {} disconnected chunk claims from location {}",
                disconnected.size(),
                location.id().value()
            );
        }

        return disconnected.size();
    }

    public static boolean wouldRemainConnectedAfterRelease(HiveLocation location, ChunkPos releasedChunk) {
        var centerChunk = new ChunkPos(location.centerPos());
        if (releasedChunk.equals(centerChunk)) {
            return false;
        }
        if (!location.claimedChunks().contains(releasedChunk)) {
            return true;
        }
        if (!location.claimedChunks().contains(centerChunk)) {
            return false;
        }

        var remainingClaims = location.claimedChunks().size() - 1;
        if (remainingClaims <= 1) {
            return true;
        }

        return connectedClaims(location, centerChunk, releasedChunk).size() == remainingClaims;
    }

    private static HashSet<ChunkPos> connectedClaims(HiveLocation location, ChunkPos centerChunk) {
        return connectedClaims(location, centerChunk, null);
    }

    private static HashSet<ChunkPos> connectedClaims(
        HiveLocation location,
        ChunkPos centerChunk,
        ChunkPos excludedChunk
    ) {
        var connected = new HashSet<ChunkPos>();
        if (centerChunk.equals(excludedChunk) || !location.claimedChunks().contains(centerChunk)) {
            return connected;
        }

        var queue = new ArrayDeque<ChunkPos>();
        queue.add(centerChunk);
        connected.add(centerChunk);

        while (!queue.isEmpty()) {
            var current = queue.removeFirst();
            for (var offset : CARDINAL_OFFSETS) {
                var neighbor = new ChunkPos(current.x + offset[0], current.z + offset[1]);
                if (
                    neighbor.equals(excludedChunk)
                        || connected.contains(neighbor)
                        || !location.claimedChunks().contains(neighbor)
                ) {
                    continue;
                }
                connected.add(neighbor);
                queue.add(neighbor);
            }
        }

        return connected;
    }

    /**
     * Claims every chunk that holds a built piece but has lost its claim. Normally finds nothing (pieces claim on
     * placement); it heals worlds where room claims were lost. Skips chunks claimed by a different location (e.g. a
     * hall won in a war). Returns the number of chunks reclaimed.
     */
    public static int reclaimStructureChunks(ServerLevel level, HiveLocation location, long currentTick) {
        var reclaimed = 0;
        for (var chunk : new ArrayList<>(location.structurePieceByChunk().keySet())) {
            if (location.claimedChunks().contains(chunk)) {
                continue;
            }
            var owner = HiveLocationRegistry.INSTANCE.getByChunk(location.dimension(), chunk);
            if (owner != null && owner != location) {
                continue;
            }
            if (claim(level, location, chunk, currentTick)) {
                reclaimed++;
            }
        }
        if (reclaimed > 0) {
            Alien.LOGGER.info(
                "Hive: reclaimed {} structure chunk(s) for location {} - built halls carry their own claims",
                reclaimed,
                location.id().value()
            );
        }
        return reclaimed;
    }

    /**
     * Wakes dormant vents across every loaded chunk this location owns. A safety net for a vent that went dormant
     * wrongly (e.g. ticking before the location registry loaded) on a hive that will never claim that chunk again.
     * Called on a slow interval from HiveLocationLoadedTickTask; skips unloaded chunks.
     */
    public static void reviveDormantVentsForLocation(ServerLevel level, HiveLocation location) {
        for (var chunk : location.claimedChunks()) {
            reviveDormantVents(level, chunk);
        }
    }

    /** Wakes dormant (hiveless) resin vents in a just-claimed chunk. Only loaded chunks: never forces a load. */
    private static void reviveDormantVents(ServerLevel level, ChunkPos chunk) {
        if (!level.hasChunk(chunk.x, chunk.z)) {
            return;
        }

        var loaded = level.getChunk(chunk.x, chunk.z);

        for (var pos : new java.util.ArrayList<>(loaded.getBlockEntitiesPos())) {
            var state = level.getBlockState(pos);

            if (
                state.getBlock() instanceof com.alien.common.gameplay.block.resin.vent.ResinVentBlock
                    && state.getValue(com.alien.common.gameplay.block.resin.vent.ResinVentBlock.DORMANT)
            ) {
                level.setBlock(
                    pos,
                    state.setValue(com.alien.common.gameplay.block.resin.vent.ResinVentBlock.DORMANT, false),
                    net.minecraft.world.level.block.Block.UPDATE_CLIENTS
                );
            }
        }
    }

    /** Total claimed chunks across every location of {@code lineage}, for the per-lineage chunk cap. */
    public static int totalChunksFor(LineageFactionData lineage) {
        var total = 0;
        for (var location : lineage.locationsById().values()) {
            total += location.claimedChunks().size();
        }
        return total;
    }
}
