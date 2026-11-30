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
 * When a hive may repair ([stated] Oct 29):
 * <ul>
 * <li><b>5-minute timer.</b> A breach waits {@link #WAIT_TICKS} before any repair. Blocks broken close together share
 * ONE timer - "close" is the same chunk OR within {@link #GROUP_RANGE} blocks ([stated] "both") - and it runs from the
 * group's FIRST break: later breaks join it, they don't restart it.</li>
 * <li><b>A worker on the spot.</b> No more instant replacing: a drone or runner must be within 4 blocks of the hole
 * (the crews in {@link HiveBreachRepair}).</li>
 * <li><b>Fighting.</b> Workers not in combat are sent; while the hive is fighting in its claim, a breach with a player
 * in its chunk waits.</li>
 * <li><b>Unloaded.</b> A hive that unloaded and comes back repairs everything pending at once, no timer, no drone -
 * "the player has left". Detected as a gap in the loaded tick; the instant window then lasts long enough for the upkeep
 * cursor to look at every piece once.</li>
 * </ul>
 * Timers are not saved: a server restart is an unload, and the hive comes back repaired.
 * <p>
 * 🚨 Nov 24 BUG FIX - [stated] "the hive still seems to repair broken blocks instantly instead of doing the cooldown
 * ... a player keeps complaining its repairing it as soon as they break it with no aliens around." The instant window
 * opens when the hive comes back from unloaded and lasts until upkeep has looked at every piece once - about five
 * seconds per piece, so several MINUTES on a big hive. It applied to every hole in that time, including the ones the
 * player who had just walked up was making. So a player arriving at a hive and digging in saw every block come straight
 * back. Now only damage from BEFORE the hive came back is instant. A block broken after that (seen by the break hook,
 * {@link #noteBroken}) always waits the 5 minutes and needs a drone or runner, as [stated] Oct 29.
 */
public final class HiveRepairRules {

    /** [stated] 5 minutes. */
    public static final long WAIT_TICKS = 5L * 60L * 20L;

    public static final double GROUP_RANGE = 8.0D;

    private static final double GROUP_RANGE_SQUARED = GROUP_RANGE * GROUP_RANGE;

    /** A gap this long in the loaded tick means the hive was unloaded in between. */
    private static final long UNLOAD_GAP_TICKS = 200L;

    private static final long INSTANT_MARGIN_TICKS = 400L;

    /** HiveLocation.UPKEEP_INTERVAL_TICKS (private there): the upkeep cursor looks at one piece this often. */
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

    /** Nov 24 - the tick each hive last came back from unloaded (the start of its instant window). */
    private static final Map<HiveLocation, Long> RELOADED_AT = new WeakHashMap<>();

    /** Nov 24 - when each broken hive block was broken, from the break hook. Bounded per hive. */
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

    /** Nov 24 - the break hook (MixinBlockBehaviour_HiveBreachFlag): this hive block was just broken. */
    public static synchronized void noteBroken(HiveLocation location, BlockPos cell, long now) {
        var broken = BROKEN_AT.computeIfAbsent(location, key -> new java.util.HashMap<>());

        if (broken.size() >= MAX_BROKEN_TRACKED) {
            // Old entries go first: anything broken over four timers ago has long since been repaired or given up on.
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
     * {@return true if these cells may be put back on the spot} - inside the instant window AND none of them was broken
     * after the hive came back. ⚠ A group mixing an old hole with a fresh one waits, like a fresh one.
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
     * Nov 26 - whether hive repair is OFF here: the hiveRepair game rule is off, or the (session-only) hive config has
     * maintenance turned off. Every repair entry point checks this first.
     */
    public static boolean repairsOff(ServerLevel level) {
        return com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.config().noMaintenance()
            || !level.getGameRules().getBoolean(com.alien.common.registry.init.AlienGameRules.HIVE_REPAIR);
    }

    /**
     * Any loaded member standing in the claim with a live target that is also in the claim (same test as the burn
     * cooldown).
     */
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
