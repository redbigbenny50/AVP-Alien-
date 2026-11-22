package com.alien.common.gameplay.hive.economy;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Brings home a hive member that has fallen somewhere it can never walk back from.
 * <p>
 * [stated] "this hive was also above a large drop into lava these are nether xenos so they dont die in the lava but its
 * possible a large amount of xenos are under the hive and cant get back in maybe we should have it where if a drone
 * isnt enclosed in not natural blocks and cant path to a hive or vent it warps back into reserves."
 * </p>
 * <h2>⚠⚠ THIS IS A LEAK, NOT A DEATH — WHICH IS WHY IT NEEDED ITS OWN RULE</h2> A nether xenomorph is fire-immune, so a
 * fall into a lava lake under the hive costs it nothing and it simply stands there forever. It still COUNTS as a
 * member, so the census keeps reporting workers the hive cannot use: his log says "no free drones, nothing in reserve.
 * Build paused." on every single carve while drones plainly exist. Anything that killed them would have self-corrected;
 * surviving is what makes it permanent.
 * <h2>⚠ NO PATHFINDING TEST — DISTANCE PROGRESS INSTEAD</h2> Running a full path to a vent for every candidate would be
 * a real per-tick cost, and it would still miss cases a path cannot express. Tracking the best distance to the hive
 * centre and giving up when it stops improving costs one comparison per interval, and it catches lava, walls, drops and
 * simple confusion alike. It is the same technique {@code DeliverHostAction} already uses for a stranded host carrier.
 */
public final class StrandedMemberRecovery {

    /** How long without getting any closer to home before a member is considered stranded. 90 seconds. */
    private static final long NO_PROGRESS_TICKS = 1800L;

    /** Only bother with members that are genuinely far out - anything closer is just walking around. */
    private static final double MIN_STRANDED_DISTANCE_SQUARED = 24.0 * 24.0;

    /** Progress has to be real to count, not navigation jitter. */
    private static final double PROGRESS_EPSILON_SQUARED = 4.0;

    private static final int CHECK_INTERVAL_TICKS = 40;

    /** Oct 10 - hit within this many ticks counts as still fighting. */
    private static final int RECENTLY_HURT_TICKS = 200;

    private static final Map<Alien, Progress> PROGRESS = new WeakHashMap<>();

    private StrandedMemberRecovery() {}

    /**
     * [stated] Oct 29 - STUCK IN THE HIVE: "xenos cannot be stuck at all in walls in a hive if they are in a small
     * space and havnt moved at all assume they are stuck and pull back into the vents." A member inside its own hive's
     * claim that has not moved more than a block in 30 seconds while boxed in (inside a block, or in a 1x1 hole - all
     * four sides solid at its feet) goes back into the reserves. Out of combat only; never a queen, a captive, a named
     * or growth-suppressed specimen (a player's), or a party member.
     * <p>
     * ⚠ The old rules here skip ENCLOSED members (an enclosure outside a hive may be a player's cage) and anything
     * within 24 blocks of the centre - which is exactly where a drone digging a 1x1 hole while building gets stuck.
     * Zoos are not built inside a hive's own claim, so inside it this rule needs neither exception.
     * </p>
     */
    private static final long STUCK_TICKS = 30L * 20L;

    private static final double STUCK_MOVE_SQUARED = 1.0D;

    private static final Map<Alien, Still> STILL = new WeakHashMap<>();

    private record Still(
        net.minecraft.world.phys.Vec3 anchor,
        long since
    ) {}

    private record Progress(
        double bestDistanceSquared,
        long lastImprovedTick
    ) {}

    /**
     * Sweep every member of this hive that is currently loaded.
     * <p>
     * ⚠ ONE QUERY OVER THE CLAIM, then a membership test - the same shape the aggro sweep uses. NOT one query per
     * chunk.
     * </p>
     */
    public static void sweep(ServerLevel level, HiveLocation location) {
        var claimed = location.claimedChunks();

        if (claimed.isEmpty()) {
            return;
        }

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

        // ⚠ FULL HEIGHT IS THE POINT HERE - the stranded ones are BELOW the hive, in the lava.
        var box = new net.minecraft.world.phys.AABB(
            minX,
            level.getMinBuildHeight(),
            minZ,
            maxX,
            level.getMaxBuildHeight(),
            maxZ
        );

        // ⚠ NEAREST-LOCATION TEST AS THE MEMBERSHIP PROXY. A stranded alien is OUTSIDE the structure, so the
        // interior test BroodBankTask uses cannot serve here - it is false for exactly the population we want.
        // Asking whether THIS hive is the closest one to it is the honest available substitute, and it keeps a
        // neighbouring hive from banking someone else's stray.
        for (var alien : level.getEntitiesOfClass(Alien.class, box, a -> isOurs(level, location, a))) {
            tick(alien, location);
        }
    }

    private static boolean isOurs(ServerLevel level, HiveLocation location, Alien alien) {
        var nearest = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.findNearestInDim(
            level.dimension(),
            alien.blockPosition()
        );

        return nearest != null && nearest.id().equals(location.id());
    }

    /**
     * @return true if the alien was banked and removed
     */
    public static boolean tick(Alien alien, HiveLocation location) {
        if (!(alien.level() instanceof ServerLevel level) || alien.tickCount % CHECK_INTERVAL_TICKS != 0) {
            return false;
        }

        if (isStuckInHive(alien, location, level)) {
            STILL.remove(alien);
            return bankAndRemove(alien, location, level);
        }

        if (!isRecoverable(alien, level)) {
            PROGRESS.remove(alien);
            return false;
        }

        var centre = location.centerPos();
        var distanceSquared = alien.distanceToSqr(centre.getX() + 0.5, centre.getY(), centre.getZ() + 0.5);

        if (distanceSquared < MIN_STRANDED_DISTANCE_SQUARED) {
            PROGRESS.remove(alien);
            return false;
        }

        var now = level.getGameTime();
        var progress = PROGRESS.get(alien);

        if (progress == null || distanceSquared <= progress.bestDistanceSquared() - PROGRESS_EPSILON_SQUARED) {
            PROGRESS.put(alien, new Progress(distanceSquared, now));
            return false;
        }

        if (now - progress.lastImprovedTick() < NO_PROGRESS_TICKS) {
            return false;
        }

        return bankAndRemove(alien, location, level);
    }

    /**
     * ⚠⚠ THE CAGE TEST — [stated] "just want to make sure we dont take someones captured xeno which is why i said not
     * enclosed by unnatural blocks."
     * <p>
     * ⚠ I TEST **ENCLOSURE**, NOT "PLAYER-PLACED". There is no reliable way to ask whether a block was placed by a
     * player - worldgen and player builds are the same blocks - so the honest signal is whether the alien is boxed in
     * at all. A captive in a cell has no open neighbour; one stranded on a lava lake has open sky and open sides. That
     * also means a cage built out of NATURAL blocks still protects its occupant, which a "player-placed" test would
     * have missed.
     * </p>
     */
    private static boolean isRecoverable(Alien alien, ServerLevel level) {
        if (!alien.isAlive() || alien.isPassenger() || alien.hasCustomName() || alien.isLeashed()) {
            return false;
        }

        // Nov 9 - mid-climb is not stranded.
        if (
            alien instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xenomorph
                && xenomorph.isClimbingSurface()
        ) {
            return false;
        }

        // Nov 8 - frozen solid, netted, captured or AI-off: never banked (a frozen praetorian "vanished" at 10%
        // health).
        if (com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(alien)) {
            return false;
        }

        // ⚠ Anything with a JOB is legitimately out there - a hunting party, a convoy, a carrier mid-haul. Banking one
        // of those would delete a working unit and look exactly like a despawn.
        if (alien.partyMembership() != null || alien.isMarkedForReserveReturn()) {
            return false;
        }
        // Oct 10 - A XENOMORPH IN A FIGHT IS NOT STRANDED. [tester log] vent defenders fighting on the surface above
        // their hive were "recovered" - "no progress toward home for 90s, banked into reserves" - 66 times in one
        // session, warriors, crushers and praetorians alike: a defender holding its ground makes no progress toward
        // home by definition. Anything with a live target, or hit in the last 10 s, is left alone.
        var target = alien.getTarget();
        if (target != null && target.isAlive()) {
            return false;
        }
        if (alien.getLastHurtByMob() != null && alien.tickCount - alien.getLastHurtByMobTimestamp() < RECENTLY_HURT_TICKS) {
            return false;
        }

        return !isEnclosed(alien, level);
    }

    /** Boxed in on every side means somebody is keeping it. Any open neighbour means it merely cannot get home. */
    private static boolean isStuckInHive(Alien alien, HiveLocation location, ServerLevel level) {
        if (
            !alien.isAlive()
                || alien.isPassenger()
                || alien.hasCustomName()
                || alien.isPoisoned()
                || alien.getType().is(com.alien.common.registry.tag.AlienEntityTypeTags.QUEENS)
                || alien.partyMembership() != null
                || alien.isMarkedForReserveReturn()
                || com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(alien)
                || !location.claimedChunks().contains(new net.minecraft.world.level.ChunkPos(alien.blockPosition()))
        ) {
            STILL.remove(alien);
            STRUGGLE.remove(alien);
            return false;
        }
        var target = alien.getTarget();
        if (
            target != null && target.isAlive()
                || alien.getLastHurtByMob() != null && alien.tickCount - alien.getLastHurtByMobTimestamp() < RECENTLY_HURT_TICKS
        ) {
            STILL.remove(alien);
            STRUGGLE.remove(alien);
            return false;
        }
        var now = level.getGameTime();

        // Oct 31 - checked FIRST and on its own clock: a xeno pacing a ledge keeps resetting the still timer below.
        if (isStrugglingTooLong(alien, level, now)) {
            STILL.remove(alien);
            return true;
        }

        var here = alien.position();
        var still = STILL.get(alien);
        if (still == null || still.anchor().distanceToSqr(here) > STUCK_MOVE_SQUARED) {
            STILL.put(alien, new Still(here, now));
            return false;
        }
        return now - still.since() >= STUCK_TICKS && (isBoxedIn(alien, level) || isOverlappingBlocks(alien, level));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Oct 31 - "TRYING BUT FAILING": xenos stranded on ledges, wall tops and pillars
    // ------------------------------------------------------------------------------------------------------------

    /**
     * [stated] Oct 31 (screenshots: xenos stranded on wall tops and pillar edges over big drops, most hive members,
     * some not; "as long as it doesnt step on the toes of zoos"). Neither older rule saw them: not boxed in, and inside
     * 24 blocks of home. A xeno standing still because it has nothing to do is fine; one that keeps trying to go
     * somewhere and cannot is stuck. So the signal is the NAVIGATOR, not stillness: repeated failed path searches, or a
     * path it has made no progress on, while it stays within a few blocks for a whole minute. Pacing a ledge still
     * counts - it is a radius, not a "has not moved" test.
     */
    private static final long STRUGGLE_TICKS = 60L * 20L;

    /** Staying within this radius (blocks, squared) counts as getting nowhere. */
    private static final double STRUGGLE_RADIUS_SQUARED = 3.0D * 3.0D;

    /** Navigator ticks without progress on an active path that count as failing. */
    private static final int NO_PATH_PROGRESS_TICKS = 400;

    private static final int FAILED_SEARCHES = 3;

    private static final Map<Alien, Struggle> STRUGGLE = new WeakHashMap<>();

    /**
     * Retries come in bursts (the navigator backs off up to 10 s between searches), so one quiet sample does not end a
     * struggle; this long without any sign of it does.
     */
    private static final long STRUGGLE_GRACE_TICKS = 20L * 20L;

    /** Where a struggle started, when, and when it was last seen. */
    private record Struggle(
        net.minecraft.world.phys.Vec3 anchor,
        long since,
        long lastSeen
    ) {}

    /** The navigator says this xeno wants to go somewhere and cannot. Free: it reads counters the navigator keeps. */
    private static boolean isStruggling(Alien alien) {
        if (!(alien instanceof com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser user)) {
            return false;
        }

        var state = user.getPathNavigator().getState();

        // Failed searches count only while the navigator is still backing off from them: a xeno that failed once and
        // then simply stood idle is not trying any more, however high its old count.
        return state.getConsecutiveFailures() >= FAILED_SEARCHES && state.getFailureCooldownRemainingTicks() > 0
            || state.isNavigating() && !state.isDone() && state.getTickCount() - state.getLastProgressTick() > NO_PATH_PROGRESS_TICKS;
    }

    private static boolean isStrugglingTooLong(Alien alien, ServerLevel level, long now) {
        return struggledTooLong(STRUGGLE, alien, isStruggling(alien), now, STRUGGLE_TICKS);
    }

    /**
     * Shared clock: started when a struggle is first seen, restarted if the xeno gets more than 3 blocks from where it
     * started (it is getting somewhere), ended after {@link #STRUGGLE_GRACE_TICKS} without any sign of struggling.
     */
    private static boolean struggledTooLong(Map<Alien, Struggle> clocks, Alien alien, boolean struggling, long now, long limit) {
        var clock = clocks.get(alien);
        var here = alien.position();

        if (!struggling) {
            if (clock != null && now - clock.lastSeen() > STRUGGLE_GRACE_TICKS) {
                clocks.remove(alien);
            }

            return false;
        }

        if (clock == null || clock.anchor().distanceToSqr(here) > STRUGGLE_RADIUS_SQUARED) {
            clocks.put(alien, new Struggle(here, now, now));
            return false;
        }

        clocks.put(alien, new Struggle(clock.anchor(), clock.since(), now));

        if (now - clock.since() < limit) {
            return false;
        }

        clocks.remove(alien);
        return true;
    }

    /**
     * Part of the body inside a block - e.g. wedged into a wall corner. {@code isInWall} only tests a small box at the
     * eyes and misses a body pushed into a corner.
     */
    private static boolean isOverlappingBlocks(Alien alien, ServerLevel level) {
        return !alien.noPhysics && !level.noCollision(alien, alien.getBoundingBox().deflate(0.15D));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Oct 31 - xenos that belong to no hive (wild ones, or members wandered outside every claim)
    // ------------------------------------------------------------------------------------------------------------

    private static final Map<Alien, Struggle> WILD = new WeakHashMap<>();

    /** How far a ledge's drop may be searched, in blocks. */
    private static final int MAX_DROP_SEARCH = 64;

    /**
     * Drops the pathfinder plans by itself; a ledge only needs help beyond this. Matches
     * {@code Alien#getMaxFallDistance}.
     */
    private static final int PATHFINDER_DROP = 15;

    /**
     * Called from {@code Xenomorph#tick} on the server. A xeno outside every hive claim has no vents to go home to, so
     * it is never removed: a stranded one is moved the few blocks it could not manage itself - off a ledge to the
     * ground below, or out of a block it is wedged into - and carries on.
     * <p>
     * ⚠ ZOOS ARE NEVER TOUCHED. It skips anything named, leashed, with its AI off, riding, captured, netted, in a
     * party, fighting or recently hurt, and anything enclosed on every side. A ledge move also needs a real cliff - a
     * drop deeper than the pathfinder plans by itself - right beside the xeno; a pen has no such drop, and a xeno in
     * one that merely cannot reach a player outside has a target, so it is left alone.
     * </p>
     */
    public static void tickWild(Alien alien) {
        if (!(alien.level() instanceof ServerLevel level) || (alien.tickCount + alien.getId()) % CHECK_INTERVAL_TICKS != 0) {
            return;
        }

        var inClaim = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.getByChunk(
            level.dimension(),
            new net.minecraft.world.level.ChunkPos(alien.blockPosition())
        ) != null;

        if (inClaim || !isWildMovable(alien, level)) {
            WILD.remove(alien);
            return;
        }

        var overlapping = isOverlappingBlocks(alien, level);
        var now = level.getGameTime();

        if (!struggledTooLong(WILD, alien, overlapping || isStruggling(alien), now, overlapping ? STUCK_TICKS : STRUGGLE_TICKS)) {
            return;
        }

        var moved = overlapping ? pushOut(alien, level) : dropOffLedge(alien, level);

        if (moved) {
            com.alien.Alien.LOGGER.info(
                "Unstuck a {} at {} ({})",
                alien.getType().builtInRegistryHolder().key().location(),
                alien.blockPosition(),
                overlapping ? "wedged in a block" : "stranded on a ledge"
            );
        }
    }

    private static boolean isWildMovable(Alien alien, ServerLevel level) {
        if (
            !alien.isAlive()
                || alien.isPassenger()
                || alien.isVehicle()
                || alien.hasCustomName()
                || alien.isLeashed()
                || alien.isNoAi()
                || alien.partyMembership() != null
                || alien.isMarkedForReserveReturn()
                || com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(alien)
                || com.alien.compatibility.avp_predator.PredatorNetProxy.isNetted(alien)
                // Nov 9 - a xeno on a wall or ceiling is mid-climb, not stranded: never push it off.
                || (alien instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xenomorph
                    && xenomorph.isClimbingSurface())
        ) {
            return false;
        }

        var target = alien.getTarget();

        if (target != null && target.isAlive()) {
            return false;
        }

        if (alien.getLastHurtByMob() != null && alien.tickCount - alien.getLastHurtByMobTimestamp() < RECENTLY_HURT_TICKS) {
            return false;
        }

        return !isEnclosed(alien, level);
    }

    /**
     * The nearest spot within 2 blocks where the whole body fits, standing on something - on the SAME side of any wall:
     * the straight line from the xeno's centre to the spot must not pass through a block. A xeno wedged into the wall
     * of a pen is freed into the pen, never pushed through the wall to the outside.
     */
    private static boolean pushOut(Alien alien, ServerLevel level) {
        var origin = alien.blockPosition();
        var centre = alien.getBoundingBox().getCenter();
        net.minecraft.core.BlockPos best = null;
        var bestDistance = Double.MAX_VALUE;

        for (var dy = -1; dy <= 2; dy++) {
            for (var dx = -2; dx <= 2; dx++) {
                for (var dz = -2; dz <= 2; dz++) {
                    var pos = origin.offset(dx, dy, dz);
                    var spot = new net.minecraft.world.phys.Vec3(pos.getX() + 0.5D, pos.getY() + 0.5D, pos.getZ() + 0.5D);
                    var distance = spot.distanceToSqr(centre);

                    if (distance < bestDistance && canStand(alien, level, pos) && clearLine(alien, level, centre, spot)) {
                        best = pos;
                        bestDistance = distance;
                    }
                }
            }
        }

        return best != null && moveTo(alien, best);
    }

    /** No block between the two points (collision shapes), ignoring the block the xeno is wedged into at the start. */
    private static boolean clearLine(Alien alien, ServerLevel level, net.minecraft.world.phys.Vec3 from, net.minecraft.world.phys.Vec3 to) {
        var hit = level.clip(
            new net.minecraft.world.level.ClipContext(
                from,
                to,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,
                alien
            )
        );

        if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
            return true;
        }

        // The ray starting inside the very block it is wedged into is not a wall between them.
        var wedged = net.minecraft.core.BlockPos.containing(from);
        return hit.getBlockPos().equals(wedged);
    }

    /**
     * A cliff beside the xeno deeper than the pathfinder plans: move it to the ground at the bottom, as if it had
     * jumped. Searches the 4 blocks around it, nearest column first.
     */
    private static boolean dropOffLedge(Alien alien, ServerLevel level) {
        var origin = alien.blockPosition();
        net.minecraft.core.BlockPos best = null;
        var bestScore = Double.MAX_VALUE;

        for (var dx = -4; dx <= 4; dx++) {
            for (var dz = -4; dz <= 4; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }

                var landing = groundBelow(alien, level, origin.offset(dx, 0, dz));

                if (landing == null || origin.getY() - landing.getY() <= PATHFINDER_DROP) {
                    continue;
                }

                // Nearest column first, then the shortest drop.
                var score = (dx * dx + dz * dz) * 1000.0D + (origin.getY() - landing.getY());

                if (score < bestScore) {
                    best = landing;
                    bestScore = score;
                }
            }
        }

        return best != null && moveTo(alien, best);
    }

    /** The first place to stand below {@code column}, within {@link #MAX_DROP_SEARCH} blocks, or {@code null}. */
    private static net.minecraft.core.BlockPos groundBelow(Alien alien, ServerLevel level, net.minecraft.core.BlockPos column) {
        if (!level.isLoaded(column)) {
            return null;
        }

        // The column must be open at the xeno's own height, or it is a wall, not a ledge edge.
        if (!level.getBlockState(column).getCollisionShape(level, column).isEmpty()) {
            return null;
        }

        var minY = Math.max(level.getMinBuildHeight(), column.getY() - MAX_DROP_SEARCH);

        for (var y = column.getY() - 1; y >= minY; y--) {
            var pos = new net.minecraft.core.BlockPos(column.getX(), y, column.getZ());
            var state = level.getBlockState(pos);

            // Lava is only a floor for a xeno that cannot burn (the nether strain).
            if (state.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)) {
                return alien.fireImmune() ? pos : null;
            }

            if (!state.getCollisionShape(level, pos).isEmpty()) {
                var stand = pos.above();
                return canStand(alien, level, stand) ? stand : null;
            }
        }

        return null;
    }

    private static boolean canStand(Alien alien, ServerLevel level, net.minecraft.core.BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return false;
        }

        var below = pos.below();
        var floor = level.getBlockState(below);

        if (floor.getCollisionShape(level, below).isEmpty() && !floor.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)) {
            return false;
        }

        var box = alien.getDimensions(alien.getPose()).makeBoundingBox(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
        return level.noCollision(alien, box);
    }

    private static boolean moveTo(Alien alien, net.minecraft.core.BlockPos pos) {
        alien.teleportTo(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
        alien.resetFallDistance();
        alien.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        return true;
    }

    /** Inside a block, or in a 1x1 hole: all four sides at its feet are solid. */
    private static boolean isBoxedIn(Alien alien, ServerLevel level) {
        if (alien.isInWall()) {
            return true;
        }
        var pos = alien.blockPosition();
        for (var direction : Direction.Plane.HORIZONTAL) {
            var neighbour = pos.relative(direction);
            if (!level.getBlockState(neighbour).isCollisionShapeFullBlock(level, neighbour)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isEnclosed(Alien alien, ServerLevel level) {
        var pos = alien.blockPosition();

        for (var direction : Direction.values()) {
            var neighbour = pos.relative(direction);

            if (!level.getBlockState(neighbour).isCollisionShapeFullBlock(level, neighbour)) {
                return false;
            }
        }

        return true;
    }

    /**
     * ⚠ BANKED AS A COUNT, NOT TELEPORTED. Warping a live entity into the hive drops it wherever the centre happens to
     * be - possibly inside rock - and re-triggers the adoption churn. Returning it to the reserve pool lets the hive
     * spawn it again properly when it needs the worker.
     */
    private static boolean bankAndRemove(Alien alien, HiveLocation location, ServerLevel level) {
        var returned = location.localReserves().addReturningMember(alien.getType(), 1);

        if (!returned) {
            // ⚠ A FULL RESERVE MUST NOT LOSE THE UNIT - same fallback the brood bank uses everywhere else.
            location.localReserves().addBrood(alien.getType(), 1);
        }

        PROGRESS.remove(alien);
        alien.discard();

        com.alien.Alien.LOGGER.info(
            "Hive: recovered a stranded {} at {} - no progress toward home for {}s, banked into reserves",
            alien.getType().builtInRegistryHolder().key().location(),
            alien.blockPosition(),
            NO_PROGRESS_TICKS / 20L
        );

        return true;
    }
}
