package com.alien.common.gameplay.hive.economy;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Brings home a hive member that fell somewhere it can never walk back from, e.g. a fire-immune nether xeno in a lava
 * lake under the hive. It still counts as a member, so the census reports workers the hive can't use. Detection tracks
 * the best distance to the hive centre and gives up when it stops improving while the xeno is failing to path or
 * sitting in a fluid, as {@code DeliverHostAction} does for a stranded host carrier. Adult members only.
 */
public final class StrandedMemberRecovery {

    /** How long without getting closer to home before a member counts as stranded: 90 seconds. */
    private static final long NO_PROGRESS_TICKS = 1800L;

    /** Only members genuinely far out; anything closer is just walking around. */
    private static final double MIN_STRANDED_DISTANCE_SQUARED = 24.0 * 24.0;

    /** Progress has to be real to count, not navigation jitter. */
    private static final double PROGRESS_EPSILON_SQUARED = 4.0;

    private static final int CHECK_INTERVAL_TICKS = 40;

    /** Hit within this many ticks counts as still fighting. */
    private static final int RECENTLY_HURT_TICKS = 200;

    private static final Map<Alien, Progress> PROGRESS = new WeakHashMap<>();

    private StrandedMemberRecovery() {}

    /**
     * Stuck inside its own hive: a member within the claim that hasn't moved more than a block in this long while boxed
     * in (inside a block, or in a 1x1 hole) goes back to reserves. Out of combat only; never a queen, captive, named or
     * growth-suppressed specimen, or party member. Unlike the stranded rule, no enclosure or distance exception, since
     * zoos aren't built inside a hive's claim.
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
     * Sweeps every loaded adult member of this hive with one query over the claim, then a membership test.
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

        // Full height: the stranded ones are below the hive.
        var box = new net.minecraft.world.phys.AABB(
            minX,
            level.getMinBuildHeight(),
            minZ,
            maxX,
            level.getMaxBuildHeight(),
            maxZ
        );

        // Only this hive's own adult xenomorphs. Eggs and facehuggers are not members that walk home, juveniles never
        // come back out of the bank (every release path draws adult xenomorphs only), and a growth-suppressed specimen
        // is a player's, not the hive's.
        for (
            var alien : level.getEntitiesOfClass(
                Alien.class,
                box,
                a -> isBankableType(a.getType()) && !a.isPoisoned() && isOurs(level, location, a)
            )
        ) {
            tick(alien, location);
        }
    }

    /** Adult xenomorphs only: the same set the brood bank and the unload handler bank. */
    private static boolean isBankableType(net.minecraft.world.entity.EntityType<?> type) {
        return type.is(com.alien.common.registry.tag.AlienEntityTypeTags.XENOMORPHS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.CHESTBURSTERS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.PREDALIEN_CHESTBURSTERS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.BURSTERS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.CHRYSALISES)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.ADOLESCENTS)
            && !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.PREDALIEN_ADOLESCENTS);
    }

    /**
     * A member of this hive (its own location faction, or its lineage with this as the nearest seat) and this is the
     * nearest hive, so a neighbour never banks someone else's stray and a wild xeno in the box is left alone.
     */
    private static boolean isOurs(ServerLevel level, HiveLocation location, Alien alien) {
        var nearest = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.findNearestInDim(
            level.dimension(),
            alien.blockPosition()
        );

        if (nearest == null || !nearest.id().equals(location.id())) {
            return false;
        }

        var home = com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver.reserveReturnLocation(alien);
        return home != null && home.id().equals(location.id());
    }

    /**
     * @return true if the alien was banked and removed
     */
    public static boolean tick(Alien alien, HiveLocation location) {
        // No per-alien tick gate: the sweep already runs every 200 ticks, and 200 being a multiple of 40 meant the same
        // one alien in forty was checked every time and the rest never.
        if (!(alien.level() instanceof ServerLevel level)) {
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

        // Not getting closer is not enough on its own: an idle xeno never walks toward the centre. It must also be
        // failing to path somewhere, or be sitting in a fluid (the lava lake under the hive).
        if (!isStruggling(alien) && !alien.isInLiquid()) {
            return false;
        }

        return bankAndRemove(alien, location, level);
    }

    /**
     * Never takes someone's captured xeno: an alien boxed in on every side is left alone. Tests enclosure rather than
     * "player-placed", which can't be known, so a cage of natural blocks protects its occupant too.
     */
    private static boolean isRecoverable(Alien alien, ServerLevel level) {
        if (!alien.isAlive() || alien.isPassenger() || alien.hasCustomName() || alien.isLeashed()) {
            return false;
        }

        // Royalty is never banked (a banked queen comes back out of reserves as a second queen), nor anything carrying
        // a rider (a queen's eggsack, a held host or egg).
        if (
            alien.getType().is(com.alien.common.registry.tag.AlienEntityTypeTags.QUEENS)
                || alien.getType().is(com.alien.common.registry.tag.AlienEntityTypeTags.EMPRESSES)
                || alien.isVehicle()
        ) {
            return false;
        }

        // Mid-climb is not stranded.
        if (
            alien instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xenomorph
                && xenomorph.isClimbingSurface()
        ) {
            return false;
        }

        // Frozen solid, netted, captured or AI-off: never banked.
        if (com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(alien)) {
            return false;
        }

        // Anything with a job (party, convoy, marked return) is legitimately out there. A convoy member banked here was
        // refunded to its raid as well.
        if (alien.partyMembership() != null || alien.convoyMembership() != null || alien.isMarkedForReserveReturn()) {
            return false;
        }
        // A xeno in a fight is not stranded: a defender holding its ground makes no progress toward home. Anything with
        // a live target, or hit in the last 10 s, is left alone.
        var target = alien.getTarget();
        if (target != null && target.isAlive()) {
            return false;
        }
        if (alien.getLastHurtByMob() != null && alien.tickCount - alien.getLastHitByMobTimestamp() < RECENTLY_HURT_TICKS) {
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
                || alien.convoyMembership() != null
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
                || alien.getLastHurtByMob() != null && alien.tickCount - alien.getLastHitByMobTimestamp() < RECENTLY_HURT_TICKS
        ) {
            STILL.remove(alien);
            STRUGGLE.remove(alien);
            return false;
        }
        var now = level.getGameTime();

        // Checked first and on its own clock: a xeno pacing a ledge keeps resetting the still timer below.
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
    // Trying but failing: xenos stranded on ledges, wall tops and pillars
    // ------------------------------------------------------------------------------------------------------------

    /**
     * A xeno that keeps trying to go somewhere and can't (repeated failed searches, or no progress on a path) while
     * staying within a few blocks for a whole minute. Idle xenos are fine; pacing still counts, since it is a radius
     * test.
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
    // Xenos that belong to no hive (wild ones, or members wandered outside every claim)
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
     * Called from {@code Xenomorph#tick} on the server. A xeno outside every claim has no vents to go home to, so a
     * stranded one is moved the few blocks it couldn't manage (off a ledge, or out of a block) and carries on. Zoos are
     * never touched: it skips named, leashed, AI-off, riding, captured, netted, party, fighting, recently hurt and
     * fully enclosed xenos, and a ledge move needs a drop deeper than the pathfinder plans.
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
                || alien.convoyMembership() != null
                || alien.isMarkedForReserveReturn()
                || com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(alien)
                || com.alien.compatibility.avp_predator.PredatorNetProxy.isNetted(alien)
                // A xeno on a wall or ceiling is mid-climb, not stranded: never push it off.
                || (alien instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xenomorph
                    && xenomorph.isClimbingSurface())
        ) {
            return false;
        }

        var target = alien.getTarget();

        if (target != null && target.isAlive()) {
            return false;
        }

        if (alien.getLastHurtByMob() != null && alien.tickCount - alien.getLastHitByMobTimestamp() < RECENTLY_HURT_TICKS) {
            return false;
        }

        return !isEnclosed(alien, level);
    }

    /**
     * The nearest spot within 2 blocks where the whole body fits on solid footing, with no block on the straight line
     * to it, so a xeno wedged into a pen wall is freed into the pen, never through it.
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
     * Banked as a count rather than teleported, so the hive respawns it properly instead of dropping it into rock at
     * the centre.
     */
    private static boolean bankAndRemove(Alien alien, HiveLocation location, ServerLevel level) {
        // Last and most expensive gates: an egg layer at work, or a specimen a player keeps visiting, stays put.
        if (
            com.alien.common.gameplay.hive.party.EggDutyGuard.isOnEggDuty(alien)
                || com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(level, alien)
        ) {
            PROGRESS.remove(alien);
            STILL.remove(alien);
            return false;
        }

        // Host-born and persistent xenos carry their own genes and data, so they bank whole (identity entries), as the
        // unload handler does; a plain count would give them the royal's genes when they come back out.
        var carriesUniqueGenes = alien.isPersistenceRequired() || alien.isHostBorn();
        var returned = carriesUniqueGenes
            ? location.localReserves().addReturningIdentityMember(alien)
            : location.localReserves().addReturningMember(alien.getType(), 1);

        if (!returned) {
            // A full reserve must not lose the unit: same fallback the brood bank uses elsewhere.
            returned = location.localReserves().addBrood(alien.getType(), 1);
        }

        // Refused outright (another strain's alien in this claim): it stays in the world. It used to be deleted with
        // nothing banked.
        if (!returned) {
            PROGRESS.remove(alien);
            STILL.remove(alien);
            return false;
        }

        PROGRESS.remove(alien);
        // Off any party roster it is on (surface and internal parties track members without stamping them), or the
        // party banked it a second time when it resolved.
        com.alien.common.gameplay.hive.party.PartyMemberDeath.untrack(alien);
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
