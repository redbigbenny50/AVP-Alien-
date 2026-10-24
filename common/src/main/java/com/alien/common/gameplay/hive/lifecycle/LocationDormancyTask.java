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
 * Per-tick location death check. Replaces the legacy 24h dormancy timer with three accuracy-first rules:
 * <ol>
 * <li>Zero claimed chunks → kill (preserved from the legacy behavior).</li>
 * <li>No reliable xenomorph population → kill. Reliable population matches the boss bar: actively loaded xenomorphs in
 * this location + local reserves.</li>
 * <li>No-contact safety net: {@link HiveLocation#noContactTicksAccrued()} accumulates while ≥1 claimed chunk is loaded
 * AND no loaded location member is currently in any claimed chunk. Pauses when nothing is loaded; resets when contact
 * is observed; triggers a kill at {@link com.alien.common.gameplay.hive.config.HiveConfig#locationMaxNoContactTicks()}
 * (default 7 game-days).</li>
 * </ol>
 * <p>
 * Runs every server tick from {@link HiveLocationRegistry#tick}, but only RULE 1 pays that cadence. Rules 2 and 3 are
 * staggered to once per {@link #EVAL_STRIDE_TICKS} per location, offset by location identity so the cost is spread
 * across ticks instead of spiking on one. Both of their thresholds are measured in elapsed GAME ticks rather than in
 * observations, so the stride can change without silently changing how long a hive gets.
 */
public final class LocationDormancyTask {

    /** Rule 2 kills only after the zero-population state has PERSISTED this many ticks (30s). */
    /**
     * How long a hive may fail to field ANY defender, with nothing loaded, before its bank stops keeping it alive.
     * <p>
     * ⚠ Deliberately long - five minutes. A hive whose vents are momentarily buried, or whose only mouth a player
     * happens to be standing on, must recover; this is for the hive that has genuinely lost every route out.
     * </p>
     */
    private static final long STRANDED_BANK_TICKS = 20L * 60L * 5L;

    private static final int ZERO_POP_KILL_TICKS = 600;

    /**
     * How often any one location runs rules 2 and 3. Rule 1 stays per-tick because it is a single isEmpty() check.
     * <p>
     * Neither of the other two needs per-tick resolution - rule 2 has to see the same state persist for 600 ticks and
     * rule 3 for 336,000 - but both used to pay their full cost twenty times a second, on every location, forever. Rule
     * 3 is the expensive one: it walks every claimed chunk (up to maxChunksPerLocation, 256) asking the chunk source
     * whether it is loaded, and the UNLOADED case is the worst one because it never finds a loaded chunk to break on -
     * which is also the common case for a large empire.
     */
    private static final int EVAL_STRIDE_TICKS = 20;

    /**
     * Game tick at which each location was FIRST seen at zero reliable population, or absent if it is not currently in
     * that state. Transient.
     * <p>
     * Stores the tick rather than a count of observations deliberately: the threshold is then measured in elapsed game
     * time and stays correct no matter how often this task actually looks. A counter would have silently become a 30 x
     * longer grace period the moment the stride was introduced.
     */
    private static final java.util.Map<HiveLocation, Long> ZERO_POP_SINCE_TICK =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Drops a dead location's zero-population entry. Without this, a location that was momentarily at zero population
     * and then died via a path OTHER than natural decay (player kill, contest loss, admin removal, End cull) left its
     * map entry behind for the server lifetime - the micro-leak flagged by the Aug-1 TPS scan. Called from
     * LocationDeathHandler.kill, the funnel every removal path runs through.
     */
    public static void forgetLocation(HiveLocation location) {
        ZERO_POP_SINCE_TICK.remove(location);
    }

    private LocationDormancyTask() {}

    /**
     * Oct 10 - {@return whether any chunk this hive claims is loaded right now} A population count made while none is
     * says nothing about the hive - its members are saved in those chunks and simply are not being counted - so every
     * decision that kills or shrinks a hive by headcount asks this first.
     */
    public static boolean anyClaimedChunkLoaded(ServerLevel level, HiveLocation location) {
        for (var chunk : location.claimedChunks()) {
            if (level.getChunkSource().hasChunk(chunk.x, chunk.z)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Reused snapshot buffer for the per-tick faction scan. The scan runs only on the single server thread, so one
     * static scratch list per scan is safe; clear+addAll keeps the same iterate-a-snapshot semantics (the loop body may
     * mutate the live faction registry) while allocating nothing once the backing array has grown - this scan used to
     * build a fresh ArrayList of every faction id EVERY TICK just to run its bucket filter.
     */
    private static final java.util.List<net.minecraft.resources.ResourceLocation> SCAN_SCRATCH =
        new java.util.ArrayList<>();

    public static void scanAll(MinecraftServer server) {
        var config = HiveLocationRegistry.INSTANCE.config();
        var maxNoContact = config.locationMaxNoContactTicks();
        var currentTick = server.overworld().getGameTime();

        // Snapshot ids before iteration — LocationDeathHandler.kill removes the per-location faction, which mutates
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
                    // Killed — skip further checks on this location.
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
        // RULE 0: a recovered legacy hive that has not been woken yet is EXEMPT from all three rules.
        // It is supposed to have nothing - no claimed chunks, no loaded population - because it is hibernating until a
        // player wakes its queen. Without this, rule 1 below reaped every recovered hive on the tick after load (an
        // 18/18 wipe roughly two seconds after world join), so the queens could never be found to wake.
        // Checked HERE rather than at the kill sites so rules 2 and 3 cannot quietly accrue against a sleeper either.
        if (com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.isAwaitingLegacyWake(level.getServer(), location)) {
            return false;
        }

        // Rule 1: zero claimed chunks → die.
        if (location.claimedChunks().isEmpty()) {
            LocationDeathHandler.killNaturalDecay(level, location, lineage);
            return true;
        }

        // Rule 2: boss-bar source of truth. Persisted unloaded members do not keep a location alive.
        // EXCEPTION: newborn locations are shielded during the bootstrap grace window. A freshly-founded single-queen
        // hive has no reserve buffer, and its founding queen can momentarily read as zero reliable population during
        // the chunk-unload / return-to-reserves transition (or on player logout). Reaping it in that window would
        // delete a legitimate new hive. The same grace window already protects newborn locations from shrink/evacuate.
        // HARDENED: the zero state must PERSIST for ZERO_POP_KILL_TICKS before the kill. Member registration
        // lags world load by ticks (a seated queen read as zero pop 2s after login and her hive was executed
        // under her), and logout/unload transitions produce the same momentary zero the bootstrap comment
        // already warns about. Additionally, a hive whose reserves still bank OVOMORPHS is not dead - the
        // purchase economy rebuilds adults from banked eggs, so eggs count as life.
        // Rules 2 and 3 are STAGGERED: each location evaluates them once per EVAL_STRIDE_TICKS, offset by its own
        // identity so the whole empire does not land on the same tick. Rule 1 above stays per-tick - it is free.
        if (Math.floorMod(currentTick + location.id().hashCode(), EVAL_STRIDE_TICKS) != 0) {
            return false;
        }

        // ⭐⭐⭐ EGGS DO NOT KEEP A HIVE ALIVE. [stated] "eggs loaded or banked should not keep a hive alive at all."
        //
        // ⚠⚠ THIS IS WHY A CLEARED HIVE CAME BACK. A player killed every member and watched the claim marker go, and
        // the location survived anyway on its banked eggs - then spent the bank rebuilding, with a CRUSHER taking
        // leadership because the queen was dead. From his side the hive was destroyed; from the game's side it was a
        // hive with savings having a quiet moment. Reported as "I killed every member" and "why's it pretending it's
        // still there".
        //
        // ⭐ A hive is its LIVING MEMBERS. Eggs are stock, not population - nothing in a clutch of eggs decides
        // anything, claims anything or defends anything, and a hive that is nothing but eggs has already lost.
        //
        // ⚠ LOADED eggs never counted anyway: ovomorphs are deliberately NOT in the XENOMORPHS tag, so
        // totalReliableXenomorphPopulation has always ignored them. Only the banked clause propped it up, so
        // removing it makes the two consistent rather than changing one and leaving the other.
        // 🚨🚨 A HIVE THAT CANNOT DEPLOY ITS BANK IS NOT ALIVE, IT IS STUCK.
        //
        // ⚠⚠ REPORTED AS AN UNKILLABLE HIVE: the boss bar read "1/280", the player hunted for that last member and
        // could not find it - because IT IS NOT IN THE WORLD. The bar counts loaded members PLUS the bank, so the 1
        // was a banked reserve, and the hive's own log said it could not spawn it: "wanted 14 defender(s) ... could
        // field NONE (bank 1, no reachable vent, or every mouth blocked)".
        //
        // ⚠⚠ THAT IS A DEADLOCK, NOT A STATE. Decay needs the count to reach zero; the count cannot fall because the
        // member is banked; the bank cannot empty because every vent is blocked. The hive sits forever, undefended,
        // showing a member nobody can reach.
        //
        // ⭐ SO A BANK THAT HAS FAILED TO DEPLOY FOR LONG ENOUGH COUNTS AS NOTHING. Not immediately - a hive whose
        // vents are briefly buried should recover - but a hive with NO LOADED MEMBERS that has been unable to field
        // a single defender for STRANDED_BANK_TICKS has no way back on its own.
        var loadedNow = CastePopulation.countLoadedCaste(location, AlienEntityTypeTags.XENOMORPHS);

        // Oct 10 - ⭐ AN UNLOADED HIVE IS NOT AN EMPTY HIVE, AND A HIVE WITH A QUEEN IS NOT DEAD.
        // [tester] went to the Nether; back home, "the hive territory itself entirely gone ... in her place found a
        // sleeping queen" who, once woken, "began to tear down the surrounding hive to supposedly make her own". Log:
        // a full-size, 131-chunk hive removed with reason=natural_decay while every one of its chunks was unloaded.
        // This rule counts LOADED members plus the bank - but with the whole hive unloaded, every member still saved
        // in its chunks (the queen first of all) counts as nothing, so a hive that merely had nobody nearby read as
        // zero for 30 s and was executed. Its queen survived in her chamber, orphaned; the lifecycle put her to sleep
        // and, when woken, she founded a brand-new hive over the ruins of her own.
        // 1. The zero-population rule now PAUSES while none of the hive's chunks is loaded - exactly like the
        // no-contact rule below - and starts its 30 s count afresh when the hive is loaded again.
        // 2. A hive whose founding queen is alive (founderId is cleared the moment she dies) is never killed by it at
        // all: "I killed every member" still ends a hive, because killing the queen is part of that.
        var anyClaimedChunkLoaded = anyClaimedChunkLoaded(level, location);

        if (!anyClaimedChunkLoaded || location.founderId() != null) {
            ZERO_POP_SINCE_TICK.remove(location);
        }
        // ⭐ Oct 2 - A STRANDED BANK NO LONGER COUNTS AS AN EMPTY HIVE. [stated] ruling: rescue it instead of killing it
        // -
        // a fresh vent mouth so it can deploy again, or, inside an empress network, its members adopted into the
        // network's smallest hive. That now happens in VentDefenseTask the moment the stall is detected. (This rule
        // had never fired anyway: the "failed to field" flag it read was never set anywhere.) A hive whose bank WAS
        // handed to a sibling is genuinely empty afterwards and decays through the ordinary zero-population rule.
        var strandedBank = false;

        boolean zeroNow = anyClaimedChunkLoaded
            && location.founderId() == null
            && (CastePopulation.totalReliableXenomorphPopulation(location) == 0 || strandedBank)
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
            // Paused — neither advance nor reset.
            return false;
        }

        // Oct 10 - THE NO-CONTACT NET IS FOR ABANDONED HIVES, AND A HIVE WITH A LIVING QUEEN IS NOT ABANDONED. With one
        // edge chunk loaded (a player near the border) and the queen's own chunks unloaded, she is not "in territory"
        // as far as this loop can see, so the counter ran against a perfectly healthy hive. It now only runs for a hive
        // whose queen is gone.
        if (memberInTerritory || location.founderId() != null) {
            if (location.noContactTicksAccrued() != 0L) {
                location.setNoContactTicksAccrued(0L);
            }
            return false;
        }

        // Accrues the whole interval this evaluation stands for, not 1 - the counter is elapsed GAME time, so it
        // must stay independent of how often the task looks.
        var nextAccrued = location.noContactTicksAccrued() + EVAL_STRIDE_TICKS;
        location.setNoContactTicksAccrued(nextAccrued);
        if (nextAccrued >= maxNoContact) {
            LocationDeathHandler.killNaturalDecay(level, location, lineage);
            return true;
        }

        return false;
    }
}
