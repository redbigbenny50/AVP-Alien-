package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * When a hive may repair: a breach waits {@link #WAIT_TICKS}, with breaks in the same chunk or within
 * {@link #GROUP_RANGE} blocks sharing one timer from the group's first break; a drone or runner must be within 4 blocks
 * ({@link HiveBreachRepair}); a breach with a player in its chunk waits while the hive fights in its claim. A hive
 * coming back from unloaded repairs damage from before it returned at once; blocks broken after that
 * ({@link #noteBroken}) always wait. Timers aren't saved, so a restart counts as an unload.
 */
public final class HiveRepairRules {

    /** 5 minutes. */
    public static final long WAIT_TICKS = 5L * 60L * 20L;

    public static final double GROUP_RANGE = 8.0D;

    private static final double GROUP_RANGE_SQUARED = GROUP_RANGE * GROUP_RANGE;

    /** A gap this long in the loaded tick means the hive was unloaded in between. */
    private static final long UNLOAD_GAP_TICKS = 200L;

    /** Extra time on the instant window after the upkeep cursor has covered every piece. */
    private static final long INSTANT_MARGIN_TICKS = 400L;

    /** Mirrors HiveLocation.UPKEEP_INTERVAL_TICKS (private there): the upkeep cursor checks one piece this often. */
    private static final long UPKEEP_INTERVAL_TICKS = 100L;

    private static final class Group {

        final long start;

        final Set<BlockPos> cells = new HashSet<>();

        final Set<Long> chunks = new HashSet<>();

        Group(long start) {
            this.start = start;
        }

        boolean near(BlockPos cell) {
            if (chunks.contains(ChunkPos.asLong(cell))) {
                return true;
            }
            for (var other : cells) {
                if (other.distSqr(cell) <= GROUP_RANGE_SQUARED) {
                    return true;
                }
            }
            return false;
        }

        void add(BlockPos cell) {
            cells.add(cell.immutable());
            chunks.add(ChunkPos.asLong(cell));
        }
    }

    private static final Map<HiveLocation, List<Group>> GROUPS = new WeakHashMap<>();

    private static final Map<HiveLocation, Long> LAST_LOADED_TICK = new WeakHashMap<>();

    private static final Map<HiveLocation, Long> INSTANT_UNTIL = new WeakHashMap<>();

    /** The tick each hive last came back from unloaded (the start of its instant window). */
    private static final Map<HiveLocation, Long> RELOADED_AT = new WeakHashMap<>();

    /** When each broken hive block was broken, from the break hook. Bounded per hive. */
    private static final Map<HiveLocation, Map<BlockPos, Long>> BROKEN_AT = new WeakHashMap<>();

    private static final int MAX_BROKEN_TRACKED = 8192;

    private HiveRepairRules() {}

    /** The start of the timer these cells belong to (joining an existing group, or opening a new one now). */
    public static synchronized long groupStart(HiveLocation location, Collection<BlockPos> cells, long now) {
        var groups = GROUPS.computeIfAbsent(location, key -> new ArrayList<>());
        Group found = null;
        for (var cell : cells) {
            for (var group : groups) {
                if (group.near(cell)) {
                    found = found == null || group.start < found.start ? group : found;
                }
            }
        }
        if (found == null) {
            found = new Group(now);
            groups.add(found);
        }
        for (var cell : cells) {
            found.add(cell);
        }
        return found.start;
    }

    public static boolean timerDone(HiveLocation location, Collection<BlockPos> cells, long now) {
        return now - groupStart(location, cells, now) >= WAIT_TICKS;
    }

    /** Ticks left on these cells' timer, for logs and readouts. */
    public static long ticksLeft(HiveLocation location, Collection<BlockPos> cells, long now) {
        return Math.max(0L, WAIT_TICKS - (now - groupStart(location, cells, now)));
    }

    /** Called from the break hook (MixinBlockBehaviour_HiveBreachFlag): this hive block was just broken. */
    public static synchronized void noteBroken(HiveLocation location, BlockPos cell, long now) {
        var broken = BROKEN_AT.computeIfAbsent(location, key -> new java.util.HashMap<>());

        if (broken.size() >= MAX_BROKEN_TRACKED) {
            // Drop old entries first: anything broken over four timers ago has been repaired or given up on.
            broken.values().removeIf(at -> now - at > WAIT_TICKS * 4L);

            if (broken.size() >= MAX_BROKEN_TRACKED) {
                broken.clear();
            }
        }

        broken.put(cell.immutable(), now);
    }

    /** Repaired cells leave their group; an emptied group is gone. */
    public static synchronized void forget(HiveLocation location, Collection<BlockPos> cells) {
        var broken = BROKEN_AT.get(location);

        if (broken != null) {
            cells.forEach(broken::remove);
        }

        var groups = GROUPS.get(location);
        if (groups == null) {
            return;
        }
        for (var group : groups) {
            group.cells.removeAll(cells);
            group.chunks.clear();
            for (var cell : group.cells) {
                group.chunks.add(ChunkPos.asLong(cell));
            }
        }
        groups.removeIf(group -> group.cells.isEmpty());
    }

    /** Called every loaded tick: a gap means the hive was unloaded, so pending repairs finish instantly. */
    public static void noteLoadedTick(HiveLocation location, long now) {
        var last = LAST_LOADED_TICK.put(location, now);
        if (last == null || now - last > UNLOAD_GAP_TICKS) {
            var pieces = Math.max(1, location.builtPlacements().size());
            INSTANT_UNTIL.put(location, now + (long) pieces * UPKEEP_INTERVAL_TICKS + INSTANT_MARGIN_TICKS);
            RELOADED_AT.put(location, now);
            GROUPS.remove(location);
        }
    }

    /**
     * {@return true if these cells may be put back on the spot}: inside the instant window and none broken after the
     * hive came back. A group mixing an old hole with a fresh one waits.
     */
    public static synchronized boolean isInstant(HiveLocation location, Collection<BlockPos> cells, long now) {
        var until = INSTANT_UNTIL.get(location);

        if (until == null || now > until) {
            return false;
        }

        var reloadedAt = RELOADED_AT.getOrDefault(location, now);
        var broken = BROKEN_AT.get(location);

        if (broken != null) {
            for (var cell : cells) {
                var at = broken.get(cell);

                if (at != null && at >= reloadedAt) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * Whether hive repair is off here: the hiveRepair game rule is off, or the hive config turns maintenance off. Every
     * repair entry point checks this first.
     */
    public static boolean repairsOff(ServerLevel level) {
        return com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.config().noMaintenance()
            || !level.getGameRules().getBoolean(com.alien.common.registry.init.AlienGameRules.HIVE_REPAIR);
    }

    /** Any loaded member in the claim with a live target also in the claim (same test as the burn cooldown). */
    public static boolean isFightingInClaim(ServerLevel level, HiveLocation location) {
        var claim = location.claimedChunks();
        for (var members : location.loadedMembersByType().values()) {
            for (var uuid : members) {
                if (!(level.getEntity(uuid) instanceof Mob member) || !member.isAlive()) {
                    continue;
                }
                LivingEntity target = member.getTarget();
                if (target == null || !target.isAlive()) {
                    continue;
                }
                if (claim.contains(new ChunkPos(member.blockPosition())) && claim.contains(new ChunkPos(target.blockPosition()))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A survival or adventure player standing in any of these cells' chunks. */
    public static boolean playerInChunkOf(ServerLevel level, Collection<BlockPos> cells) {
        var chunks = new HashSet<Long>();
        for (var cell : cells) {
            chunks.add(ChunkPos.asLong(cell));
        }
        for (var player : level.players()) {
            if (!player.isAlive() || player.isSpectator() || player.isCreative()) {
                continue;
            }
            if (chunks.contains(ChunkPos.asLong(player.blockPosition()))) {
                return true;
            }
        }
        return false;
    }
}
