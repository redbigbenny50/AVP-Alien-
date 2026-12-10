package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;

/**
 * Per-tick location death check. Rule 1: zero claimed chunks kills. Rule 2: no reliable population (loaded members +
 * reserves) for {@code ZERO_POP_KILL_TICKS}, paused while unloaded and never while the founding queen lives. Rule 3:
 * {@link HiveLocation#noContactTicksAccrued()} reaches {@code config.locationMaxNoContactTicks()} (default 14 game
 * days), only without a living queen. Rules 2 and 3 run once per {@link #EVAL_STRIDE_TICKS} per location, staggered,
 * and measure elapsed game time so the stride doesn't change how long a hive gets.
 */
public final class LocationDormancyTask {

    /**
     * How long a hive with nothing loaded may fail to field any defender before its bank stops counting. Five minutes,
     * so a briefly buried vent can recover. Currently unused: stranded banks are rescued in VentDefenseTask instead.
     */
    private static final long STRANDED_BANK_TICKS = 20L * 60L * 5L;

    private static final int ZERO_POP_KILL_TICKS = 600;

    /**
     * How often each location runs rules 2 and 3. Rule 1 stays per-tick: it is a single isEmpty() check. Rule 3 walks
     * every claimed chunk (up to 256), and the all-unloaded case is the worst since it never breaks early.
     */
    private static final int EVAL_STRIDE_TICKS = 20;

    /**
     * Game tick at which each location was first seen at zero reliable population; absent otherwise. Transient. Storing
     * the tick rather than a count keeps the threshold in elapsed game time however often this task looks.
     */
    private static final java.util.Map<HiveLocation, Long> ZERO_POP_SINCE_TICK =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Drops a dead location's zero-population entry so it doesn't stay in the map for the server's lifetime. Called
     * from LocationDeathHandler.kill, which every removal path runs through.
     */
    public static void forgetLocation(HiveLocation location) {
        ZERO_POP_SINCE_TICK.remove(location);
    }

    private LocationDormancyTask() {}

    /**
     * {@return whether any chunk this hive claims is loaded right now} A headcount taken while none is says nothing
     * (the members are saved in those chunks), so every decision that kills or shrinks a hive by headcount asks this
     * first.
     */
    /** The same answer as the loaded tick task, from its one-second cache rather than another walk of the claim. */
    public static boolean anyClaimedChunkLoaded(ServerLevel level, HiveLocation location) {
        return com.alien.common.gameplay.hive.tick.HiveLocationLoadedTickTask.hasLoadedClaimedChunk(level, location);
    }

    /**
     * Reused snapshot buffer for the faction scan, safe because it runs on the server thread only. Keeps the
     * iterate-a-snapshot semantics (the loop may mutate the registry) without allocating each tick.
     */
    private static final java.util.List<net.minecraft.resources.ResourceLocation> SCAN_SCRATCH =
        new java.util.ArrayList<>();

    public static void scanAll(MinecraftServer server) {
        var config = HiveLocationRegistry.INSTANCE.config();
        var maxNoContact = config.locationMaxNoContactTicks();
        var currentTick = server.overworld().getGameTime();

        // Snapshot ids before iteration - LocationDeathHandler.kill removes the per-location faction, which mutates
        // the underlying registry that getAllIds() returns a view of.
        SCAN_SCRATCH.clear();
        SCAN_SCRATCH.addAll(Alien.MOD.factions().getAllIds());
        for (var factionId : SCAN_SCRATCH) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }

            var serverLevel = server.getLevel(lineage.dimension());
            if (serverLevel == null) {
                continue;
            }

            // Snapshot since LocationDeathHandler.killNaturalDecay can mutate locationsById.
            var locations = new ArrayList<>(lineage.locationsById().values());
            for (var location : locations) {
                if (!location.isAlive()) {
                    continue;
                }

                if (evaluateLocation(serverLevel, location, lineage, maxNoContact, currentTick)) {
                    // Killed - skip further checks on this location.
                    continue;
                }
            }
        }
    }

    /** Returns true if the location was killed this tick. */
    private static boolean evaluateLocation(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        long maxNoContact,
        long currentTick
    ) {
        // Rule 0: a recovered legacy hive not yet woken is exempt from all rules. It has no claims or population while
        // it hibernates, and rule 1 would otherwise reap it right after load.
        if (com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.isAwaitingLegacyWake(level.getServer(), location)) {
            return false;
        }

        // Rule 1: zero claimed chunks, die.
        if (location.claimedChunks().isEmpty()) {
            LocationDeathHandler.killNaturalDecay(level, location, lineage);
            return true;
        }

        // Rule 2: no reliable population. Newborn locations get the bootstrap grace, and the zero state must persist
        // for ZERO_POP_KILL_TICKS, since member registration lags load and logout. Rules 2 and 3 are staggered per
        // location; rule 1 above stays per-tick.
        if (Math.floorMod(currentTick + location.id().hashCode(), EVAL_STRIDE_TICKS) != 0) {
            return false;
        }

        // Eggs don't keep a hive alive: they are stock, not population. Loaded ovomorphs aren't in the XENOMORPHS tag,
        // and banked eggs no longer count either, so a hive whose every member was killed actually dies.
        var loadedNow = CastePopulation.countLoadedCaste(location, AlienEntityTypeTags.XENOMORPHS);

        // An unloaded hive is not an empty hive, and a hive with a queen is not dead: rule 2 pauses while no claimed
        // chunk is loaded and never fires while the founding queen is alive (founderId clears when she dies).
        var anyClaimedChunkLoaded = anyClaimedChunkLoaded(level, location);

        if (!anyClaimedChunkLoaded || location.founderId() != null) {
            ZERO_POP_SINCE_TICK.remove(location);
        }
        // A stranded bank doesn't count as an empty hive; VentDefenseTask rescues it instead (a new vent, or adoption
        // into an empress network's smallest hive). A hive whose bank was handed on is then empty and decays normally.
        var strandedBank = false;

        boolean zeroNow = anyClaimedChunkLoaded
            && location.founderId() == null
            && (CastePopulation.totalReliableXenomorphPopulation(location) + CastePopulation.awayXenomorphCount(location) == 0
                || strandedBank)
            && location.ageInTicks() >= HiveLocationRegistry.INSTANCE.config().locationBootstrapGraceTicks();
        if (zeroNow) {
            var since = ZERO_POP_SINCE_TICK.putIfAbsent(location, currentTick);
            if (since != null && currentTick - since >= ZERO_POP_KILL_TICKS) {
                ZERO_POP_SINCE_TICK.remove(location);
                LocationDeathHandler.killNaturalDecay(level, location, lineage);
                return true;
            }
        } else {
            ZERO_POP_SINCE_TICK.remove(location);
        }

        // Rule 3: no-contact safety net.
        var anyChunkLoaded = anyClaimedChunkLoaded;
        var memberInTerritory = false;

        if (anyChunkLoaded) {
            for (var memberIds : location.loadedMembersByType().values()) {
                for (var memberId : memberIds) {
                    var entity = level.getEntity(memberId);
                    if (entity == null) {
                        continue;
                    }
                    if (location.claimedChunks().contains(entity.chunkPosition())) {
                        memberInTerritory = true;
                        break;
                    }
                }
                if (memberInTerritory) {
                    break;
                }
            }
        }

        if (!anyChunkLoaded) {
            // Paused - neither advance nor reset.
            return false;
        }

        // The no-contact net is for abandoned hives; one with a living queen is not abandoned, even if only a border
        // chunk is loaded.
        if (memberInTerritory || location.founderId() != null) {
            if (location.noContactTicksAccrued() != 0L) {
                location.setNoContactTicksAccrued(0L);
            }
            return false;
        }

        // Accrue the whole interval this evaluation stands for: the counter is elapsed game time.
        var nextAccrued = location.noContactTicksAccrued() + EVAL_STRIDE_TICKS;
        location.setNoContactTicksAccrued(nextAccrued);
        if (nextAccrued >= maxNoContact) {
            LocationDeathHandler.killNaturalDecay(level, location, lineage);
            return true;
        }

        return false;
    }
}
