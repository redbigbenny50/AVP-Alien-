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
 * held: their AI step is skipped while parked (MixinMob_IncapacitateHost, not the saved NoAI flag) and
 * {@link FreeMob#removeFreedom()} stops their planner. Breaking the web {@link #releaseAt releases} the captive, and a
 * parked mob whose web is gone some other way walks free on its own (see {@link #holdInPlace}).
 * <p>
 * Not the saved NoAI flag: with it, a mob whose web vanished without being broken (or whose hive mod was removed)
 * stayed frozen forever. The parked mark lives in this mod's own host data, so it goes with the mod.
 */
public final class HostParking {

    private HostParking() {}

    /** How far from a broken web block a captive may be and still be cut loose by it. */
    private static final double RELEASE_RADIUS = 1.5;

    /**
     * True if this host is webbed into a host chamber right now: the embed stamp, which only {@link #embed} sets and
     * {@link #release} clears. Parked hosts are not hunted again or killed by xenomorphs.
     */
    public static boolean isParked(LivingEntity host) {
        if (host instanceof Player player) {
            return isPlayerParked(player);
        }

        return host instanceof Mob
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

        if (player.isCreative() || player.isSpectator() || !player.isAlive()) {
            return false;
        }

        var spot = PLAYER_SPOTS.get(player);

        if (spot == null) {
            if (player.level().isClientSide) {
                return false;
            }
            // The spot map is memory only, so after a relog or restart the saved stamp is all that is left. Still in
            // the web: pin the spot where they stand, as holdInPlace does for mobs. Out of it: the stamp is stale.
            var here = player.blockPosition();
            if (webNear(player.level(), here)) {
                PLAYER_SPOTS.put(player, here);
                return true;
            }
            hostState.setEmbedGameTime(Long.MIN_VALUE);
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
            // Parked before this change: the saved NoAI flag was the hold, so it comes off too.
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

        var spot = MOB_SPOTS.get(mob);
        if (spot == null) {
            // First hold since this mob was loaded (a relog, a chunk reload, a restart): its spot is where it was
            // saved,
            // and its planner was switched off only for the session before, so switch it off again. BLib runs a
            // marine's or a yautja's AI every tick unless told not to.
            spot = mob.position();
            MOB_SPOTS.put(mob, spot);
            if (mob instanceof FreeMob freeMob) {
                var bodyYaw = mob.yBodyRot;
                freeMob.removeFreedom();
                mob.yBodyRot = bodyYaw; // keep facing the way it was webbed
            }
        }

        // A mob webbed mid-jump kept its jump flag and hopped in its web.
        mob.setJumping(false);

        // Once a second: no web left around the spot (removed without being broken, replaced, or its mod gone) means
        // nothing holds the mob any more, so it walks free.
        if ((mob.tickCount + mob.getId()) % 20 == 0 && !webNear(mob.level(), BlockPos.containing(spot))) {
            release(mob);
            return;
        }

        if (mob.position().distanceToSqr(spot) > 0.04) {
            mob.getNavigation().stop();
            mob.teleportTo(spot.x, spot.y, spot.z);
            mob.setDeltaMovement(Vec3.ZERO);
        }
    }

    private static boolean webNear(net.minecraft.world.level.Level level, BlockPos spot) {
        for (var pos : BlockPos.betweenClosed(spot.offset(-1, -1, -1), spot.offset(1, 2, 1))) {
            if (level.getBlockState(pos).is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS)) {
                return true;
            }
        }

        return false;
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
