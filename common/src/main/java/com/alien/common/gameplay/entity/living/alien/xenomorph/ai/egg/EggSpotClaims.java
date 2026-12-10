package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Which egg destinations are already spoken for.
 * <p>
 * A spot looks free until an egg sits in it, so several haulers would head for the same cell (one host, three
 * facehuggers). A claim is a soft reservation that expires after {@link #CLAIM_LIFETIME_TICKS}, so a carrier that dies
 * or gets stuck can't lock a spot forever. Server-side and not saved: on reload nothing is in flight.
 */
public final class EggSpotClaims {

    private EggSpotClaims() {}

    /** A claim only outlives its carrier by this much. Refreshed every tick the carrier is still on its way. */
    private static final int CLAIM_LIFETIME_TICKS = 300;

    private record Claim(
        UUID carrier,
        long expiresAtGameTime,
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension
    ) {}

    private static final Map<BlockPos, Claim> CLAIMS = new HashMap<>();

    /** Reserve {@code spot} for {@code carrier}, or refresh a claim it already holds. */
    public static void claim(ServerLevel level, BlockPos spot, UUID carrier) {
        CLAIMS.put(spot.immutable(), new Claim(carrier, level.getGameTime() + CLAIM_LIFETIME_TICKS, level.dimension()));
    }

    /** True if somebody other than {@code carrier} currently holds this spot. */
    public static boolean isClaimedByOther(ServerLevel level, BlockPos spot, UUID carrier) {
        var claim = CLAIMS.get(spot);
        // A claim at the same coordinates in another dimension is not this spot.
        if (claim == null || !claim.dimension().equals(level.dimension())) {
            return false;
        }
        if (level.getGameTime() > claim.expiresAtGameTime()) {
            CLAIMS.remove(spot); // stale: the carrier never made it
            return false;
        }
        return !claim.carrier().equals(carrier);
    }

    /** Drop the claim: the egg was placed, the target was abandoned, or the carrier gave up. */
    public static void release(BlockPos spot) {
        CLAIMS.remove(spot);
    }

    /** Drop every claim this carrier holds (it died, or lost its egg). */
    public static void releaseAll(UUID carrier) {
        CLAIMS.entrySet().removeIf(entry -> entry.getValue().carrier().equals(carrier));
    }

    /**
     * Server stopped: forget everything. These are this world's game times; another world with an older clock would
     * read them as live for hours.
     */
    public static void clear() {
        CLAIMS.clear();
    }
}
