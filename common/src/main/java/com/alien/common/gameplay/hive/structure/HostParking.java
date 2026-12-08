package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.hive.party.HostGrabImmunity;
import com.alien.common.model.alien.FreeMob;
import com.alien.common.model.alien.Host;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Plants a delivered host feet-first into a host-chamber web spot (see {@link HostChamberSlots}), facing the open
 * interior, and keeps it from despawning. Players are only slowed by the web and can cut themselves free; mobs are also
 * frozen with {@link Mob#setNoAi(boolean)} and {@link FreeMob#removeFreedom()}. Breaking the web {@link #releaseAt
 * releases} the captive.
 */
public final class HostParking {

    private HostParking() {}

    /** How far from a broken web block a captive may be and still be cut loose by it. */
    private static final double RELEASE_RADIUS = 1.5;

    /**
     * True if this host is webbed into a host chamber right now. Keyed off {@code isNoAi()}, which only {@link #embed}
     * sets and {@link #release} clears; the embed stamp is checked too so unrelated NoAI mobs don't count. Parked hosts
     * are not hunted again or killed by xenomorphs.
     */
    public static boolean isParked(LivingEntity host) {
        if (host instanceof Player player) {
            return isPlayerParked(player);
        }

        return host instanceof Mob mob
            && mob.isNoAi()
            && host instanceof Host hostState
            && hostState.getEmbedGameTime() != Long.MIN_VALUE;
    }

    /**
     * A webbed player counts as parked while still at the spot they were webbed into, so xenos in the chamber don't
     * kill them before the egg arrives. Once they crawl away the stamp is cleared and they are treated like anyone
     * else.
     */
    private static boolean isPlayerParked(Player player) {
        if (!(player instanceof Host hostState) || hostState.getEmbedGameTime() == Long.MIN_VALUE) {
            return false;
        }

        var spot = PLAYER_SPOTS.get(player);

        if (spot == null || player.isCreative() || player.isSpectator() || !player.isAlive()) {
            return false;
        }

        var dx = player.getX() - (spot.getX() + 0.5);
        var dz = player.getZ() - (spot.getZ() + 0.5);
        var dy = player.getY() - spot.getY();

        if (dx * dx + dz * dz <= PLAYER_SPOT_RADIUS * PLAYER_SPOT_RADIUS && Math.abs(dy) <= 1.5) {
            return true;
        }

        // Crawled out: no longer cargo.
        if (!player.level().isClientSide) {
            hostState.setEmbedGameTime(Long.MIN_VALUE);
            PLAYER_SPOTS.remove(player);
        }

        return false;
    }

    /** How far a webbed player may shift in the web and still count as held there, in blocks. */
    private static final double PLAYER_SPOT_RADIUS = 1.25;

    /** Where each webbed player was embedded (server side; entries die with the player object). */
    private static final java.util.Map<Player, BlockPos> PLAYER_SPOTS = new java.util.WeakHashMap<>();

    /** Breaks the webbing around {@code webPos}; any captive it was holding walks free. */
    public static void releaseAt(ServerLevel level, BlockPos webPos) {
        for (var candidate : captivesAt(level, webPos)) {
            release(candidate);
        }
    }

    /** True if this web is holding a captive. Asked before the block breaks, to know it was a rescue. */
    public static boolean holdsCaptive(ServerLevel level, BlockPos webPos) {
        return !captivesAt(level, webPos).isEmpty();
    }

    private static java.util.List<LivingEntity> captivesAt(ServerLevel level, BlockPos webPos) {
        var box = new AABB(webPos).inflate(RELEASE_RADIUS);
        return level.getEntitiesOfClass(LivingEntity.class, box, HostParking::isParked);
    }

    /** Undoes an embed: AI back on, no longer the hive's cargo, and briefly immune to being re-taken. */
    public static void release(LivingEntity host) {
        if (host instanceof Mob mob) {
            mob.setNoAi(false);
            if (mob instanceof FreeMob freeMob) {
                freeMob.restoreFreedom();
            }
        }

        if (host instanceof Host hostState) {
            hostState.setEmbedGameTime(Long.MIN_VALUE);
        }

        if (host instanceof Player player) {
            PLAYER_SPOTS.remove(player);
        }

        MOB_SPOTS.remove(host);

        // Give the rescuer a chance to actually lead it out, rather than the nearest drone plucking it straight back.
        HostGrabImmunity.grantImmunity(host, HostGrabImmunity.EMBED_ESCAPE_DURATION_TICKS);
    }

    /**
     * Where each webbed mob was put, so it can be held there (server side; entries die with the entity). After a reload
     * a parked mob is pinned wherever it is first seen.
     */
    private static final java.util.Map<LivingEntity, Vec3> MOB_SPOTS = new java.util.WeakHashMap<>();

    /**
     * Holds a webbed mob on its spot even if its AI ignores NoAI (e.g. MineColonies citizens run their AI from the
     * entity tick). Every tick a parked mob that has drifted is put back, its path cleared and motion zeroed.
     */
    public static void holdInPlace(LivingEntity host) {
        if (host.level().isClientSide || !(host instanceof Mob mob) || !isParked(mob)) {
            return;
        }

        var spot = MOB_SPOTS.computeIfAbsent(mob, LivingEntity::position);

        if (mob.position().distanceToSqr(spot) > 0.04) {
            mob.getNavigation().stop();
            mob.teleportTo(spot.x, spot.y, spot.z);
            mob.setDeltaMovement(Vec3.ZERO);
        }
    }

    /** Embeds {@code host} at {@code spot}, facing {@code facing}. Server-side. */
    public static void embed(ServerLevel level, LivingEntity host, BlockPos spot, Direction facing) {
        float yaw = facing.toYRot();
        host.moveTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, yaw, 0.0F);
        host.setYBodyRot(yaw);
        host.setYHeadRot(yaw);
        host.setDeltaMovement(Vec3.ZERO);
        host.hasImpulse = true;
        host.fallDistance = 0.0F;

        if (host instanceof Mob mob) {
            mob.setPersistenceRequired();
            mob.setNoAi(true);
            if (mob instanceof FreeMob freeMob) {
                freeMob.removeFreedom();
            }
            MOB_SPOTS.put(mob, new Vec3(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5));
        }

        if (host instanceof Player) {
            // The web slows a player but never holds them, so give them a window to crawl out before the hive re-grabs
            // them.
            HostGrabImmunity.grantImmunity(host, HostGrabImmunity.EMBED_ESCAPE_DURATION_TICKS);
            PLAYER_SPOTS.put((Player) host, spot.immutable());
        }

        if (host instanceof Host hostState) {
            hostState.setEmbedGameTime(level.getGameTime());
        }
    }
}
