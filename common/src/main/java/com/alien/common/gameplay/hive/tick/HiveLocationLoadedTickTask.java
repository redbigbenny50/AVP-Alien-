package com.alien.common.gameplay.hive.tick;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.growth.AbstractSpreadAttempt;
import com.alien.common.gameplay.hive.growth.CatchUpEngine;
import com.alien.common.gameplay.hive.growth.LoadedBiomassTicker;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.party.AttackPartyDispatch;
import com.alien.common.gameplay.hive.party.AttackPartyLifecycleTask;
import com.alien.common.gameplay.hive.party.BiomassHuntingPartyDispatch;
import com.alien.common.gameplay.hive.party.BiomassHuntingPartyLifecycleTask;
import com.alien.common.gameplay.hive.party.SurfacePartyDispatch;
import com.alien.common.gameplay.hive.party.SurfacePartyLifecycleTask;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Per-server-tick work for a single loaded {@link HiveLocation}: leader pick and boss bar, loaded biomass income and
 * claim catch-up ({@link CatchUpEngine}), territory defence, convoy interactions, and the party dispatch/lifecycle
 * tasks ({@link SurfacePartyDispatch}, {@link BiomassHuntingPartyDispatch}, {@link AttackPartyDispatch} and their
 * lifecycle tasks) on a 20-tick cadence. Skips the tick if the lineage has been removed.
 */
public final class HiveLocationLoadedTickTask {

    private HiveLocationLoadedTickTask() {}

    /** How often a hive puts back blocks broken outside its stamped rooms. */
    private static final long LOOSE_REPAIR_INTERVAL_TICKS = 20L;

    /** How many such blocks it restores per pass - paced so a big breach seals gradually, never in one tick. */
    private static final int LOOSE_REPAIR_BLOCKS_PER_PASS = 4;

    /**
     * Trims an egg bank already over the kill cap back down to it. Retroactive on purpose: the cap only refuses
     * additions, so banks that grew past it earlier would never shrink. Runs on the slow vent-revive sweep.
     */
    private static void trimOverfilledEggBank(HiveLocation location) {
        var variant = location.lineageVariantOrNull();

        if (variant == null) {
            return;
        }

        var eggType = com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph.getType(variant, false);

        if (eggType == null) {
            return;
        }

        var banked = location.localReserves().getCount(eggType);
        var cap = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.action.DropOffEggAction.EGG_BANK_KILL_CAP;

        if (banked <= cap) {
            return;
        }

        // Through consume, which spends the brood eggs as well as the main bank: the count above adds both, and BLib
        // clamps the main bank at zero, so trimming it alone left the total over the cap. run() marks the lineage
        // dirty every loaded tick, so the save picks this up.
        location.localReserves().consume(eggType, banked - cap);

        com.alien.Alien.LOGGER.warn(
            "Hive {}: egg bank was {}, over the kill cap of {} - trimmed back down to the cap.",
            location.id(),
            banked,
            cap
        );
    }

    /** How often a live hive re-checks its chunks for vents that went dormant by mistake: every 2.5 minutes. */
    private static final long VENT_REVIVE_SWEEP_INTERVAL_TICKS = 20L * 150L;

    public static void run(MinecraftServer server, HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());

        if (faction == null) {
            return;
        }

        if (!(faction.data() instanceof LineageFactionData lineage)) {
            return;
        }

        if (!lineage.isAlive()) {
            return;
        }

        location.tick(server, lineage);

        // BLib only saves faction data marked dirty, and per-mutation marking has proven leaky (save rollbacks that
        // also
        // despawned reloaded members). Marking once per loaded tick is a cheap boolean set and guarantees every save
        // captures live state. Unloaded mutation paths keep their own markDirty calls.
        lineage.markDirty();

        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return;
        }

        // An empress elected while this hive was unloaded gets her body as soon as it comes back.
        if (location.id().equals(lineage.pendingEmpressSeatId())) {
            com.alien.common.gameplay.hive.empress.EmpressEmergenceRitual.tryMaterialize(serverLevel, location, lineage);
        }

        var currentTick = serverLevel.getGameTime();
        // Timed jobs gate on cadenceTick, offset per hive by its id, so several loaded hives don't all run the same job
        // on
        // the same tick. Totals are unchanged. Anything handed a time value still gets the real currentTick.
        var cadenceTick = currentTick + Math.floorMod(location.id().hashCode(), 7200);

        // Captured members stop counting (re-read once a second), and a hive down to 10 or fewer lets its bank out and
        // outlines its last members for everyone in its territory.
        if (cadenceTick % 20 == 0) {
            com.alien.common.gameplay.hive.location.HiveCaptives.refresh(serverLevel, location);
            com.alien.common.gameplay.hive.defense.LastMembersBeacon.tick(serverLevel, location);
        }
        // The burnt-resin repair cooldown counts down here, paused while fighting in the claim.
        com.alien.common.gameplay.hive.structure.HiveBurnCooldown.tick(serverLevel, location, cadenceTick);

        // Corridor and wall repair, a few blocks a second, so holes seal visibly and a heavily damaged hive can't
        // spike the tick.
        if (cadenceTick % LOOSE_REPAIR_INTERVAL_TICKS == 0) {
            com.alien.common.gameplay.hive.structure.HiveStructureUpkeep
                .repairLooseCells(serverLevel, location, LOOSE_REPAIR_BLOCKS_PER_PASS);
        }

        // Safety net for vents that went dormant by mistake (e.g. a startup race): a dormant vent is only woken by
        // HiveLocationClaims.claim, which a mature hive no longer calls. Slow sweep over loaded chunks only.
        if (cadenceTick % VENT_REVIVE_SWEEP_INTERVAL_TICKS == 0) {
            com.alien.common.gameplay.hive.growth.HiveLocationClaims.reviveDormantVentsForLocation(serverLevel, location);
            trimOverfilledEggBank(location);
        }

        if (!hasLoadedClaimedChunk(serverLevel, location)) {
            return;
        }

        // A gap in this tick means the hive was unloaded: pending repairs then finish at once. Noted only past the
        // loaded check, since this method runs every tick for unloaded hives too and the gap would never open.
        com.alien.common.gameplay.hive.structure.HiveRepairRules.noteLoadedTick(location, currentTick);

        // Promote vents the old classifier mislabelled (FRONTIER to SURFACE for vents near the surface). Classification
        // is write-once and persisted, so existing worlds need this. Each vent is checked once after it loads; later
        // passes only walk the FRONTIER list.
        if (HiveTerritoryAggroTask.shouldFire(cadenceTick)) {
            com.alien.common.gameplay.hive.vent.HiveVents.reclassifyStaleFrontierVents(
                serverLevel,
                location,
                HiveLocationRegistry.INSTANCE.config().surfacePartySurfaceBandBlocks()
            );
            var t_aggro = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            HiveTerritoryAggroTask.run(serverLevel, location);
            if (t_aggro != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("loaded/aggro", t_aggro);
            }
        }
        if (com.alien.common.gameplay.hive.defense.VentDefenseTask.shouldFire(cadenceTick)) {
            var t_vent_defense = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.defense.VentDefenseTask.run(serverLevel, location);
            if (t_vent_defense != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("loaded/vent_defense", t_vent_defense);
            }
        }
        // The throne does not stay empty: a queenless hive with one banked crowns her again once the killer has left
        // (see
        // QueenSuccessionTask). Above the end-style branch; the End's succession (EndRegent) fires from the royal's
        // death.
        if (com.alien.common.gameplay.hive.lifecycle.QueenSuccessionTask.shouldFire(cadenceTick)) {
            var t_queen_succession = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.lifecycle.QueenSuccessionTask.run(serverLevel, location);
            if (t_queen_succession != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("loaded/queen_succession", t_queen_succession);
            }
        }
        // A dormant rival-strain queen inside our claims is sensed and executed. Above the end-style branch.
        if (com.alien.common.gameplay.hive.defense.DormantQueenPurge.shouldFire(cadenceTick)) {
            var t_dormant_purge = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.defense.DormantQueenPurge.run(serverLevel, location);
            if (t_dormant_purge != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("loaded/dormant_purge", t_dormant_purge);
            }
        }
        // A hive at war keeps a garrison standing, topped up one wave at a time. Above the end-style branch.
        if (com.alien.common.gameplay.hive.war.WarMobilization.shouldFire(cadenceTick)) {
            var t_war_mobilization = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.war.WarMobilization.run(serverLevel, location);
            if (t_war_mobilization != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("loaded/war_mobilization", t_war_mobilization);
            }
        }
        // ...and sends waves of it at the enemy hive. Ordered AFTER mobilization so a wave that just left is
        // replaced on the same tick it departs.
        if (com.alien.common.gameplay.hive.war.WarOffensive.shouldFire(cadenceTick)) {
            var t_war_offensive = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.war.WarOffensive.run(serverLevel, location);
            if (t_war_offensive != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("loaded/war_offensive", t_war_offensive);
            }
        }
        // The throne holds its own watch, and its harbinger answers anyone who reaches the last two rooms.
        if (com.alien.common.gameplay.hive.war.ThroneDefense.shouldFire(cadenceTick)) {
            var t_throne_defense = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.war.ThroneDefense.run(serverLevel, location);
            if (t_throne_defense != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("loaded/throne_defense", t_throne_defense);
            }
        }

        // ---- End-style hives run nothing below this block. ----
        // They keep defence from above; EndHiveTickTask adds worker deployment, eggs, the regent and the cull clock.
        // Attack
        // parties and the brood bank still run (vent banking is the End's population model). See EndStyleHiveRules.
        if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(serverLevel)) {
            if (cadenceTick % 20L == 0L) {
                com.alien.common.gameplay.hive.empress.EmpressInfluenceSync.sync(location, lineage);
                var endConfig = HiveLocationRegistry.INSTANCE.config();
                AttackPartyDispatch.tryRun(server, location, endConfig);
                AttackPartyLifecycleTask.run(server, location, endConfig);
            }
            if (cadenceTick % 200L == 0L) {
                com.alien.common.gameplay.hive.economy.BroodBankTask.run(serverLevel, location);
            }
            com.alien.common.gameplay.hive.tick.EndHiveTickTask.run(server, serverLevel, location, lineage, currentTick);
            return;
        }

        // Inhibited (severed contained-breeder) locations run no autonomy below this line. Defence above and her own
        // combat
        // and egg-laying are unaffected.
        if (location.isInhibited()) {
            return;
        }

        // Advance the active carve site; free when there is none. Below the inhibited gate because building is
        // autonomy: an
        // inhibited hive's build freezes (the site persists), and so does the weaker side of a slab-intersection grace.
        if (!location.isBuildFrozenForWarPrep()) {
            com.alien.common.gameplay.hive.structure.carve.CarveSiteWork.tickActive(server, serverLevel, location);
        }

        // Loaded biomass income for player-nearby locations; LoadedBiomassTicker decides whether this tick earns.
        // Checked every tick, so the catch-up below knows whether the ticker owns this hive's income.
        var loadedIncomeActive = isPlayerNearby(serverLevel, location);
        if (loadedIncomeActive && LoadedBiomassTicker.shouldFire(currentTick)) {
            LoadedBiomassTicker.run(location, lineage, currentTick);
        }

        // Claim attempts on a coarse cadence (CatchUpEngine does its own biomass gating and skips angry hives).
        // Abstract
        // spread follows this cadence; unloaded locations use HiveLocationSlowTickTask's fallback.
        if (cadenceTick % 20L == 0L) {
            // Reconcile on the coarse cadence rather than every tick; the periodic sweep is the real guarantee.
            com.alien.common.gameplay.hive.empress.EmpressInfluenceSync.sync(location, lineage);
            // Claims only while the loaded ticker pays, so a watched hive is never also paid the unloaded rate.
            CatchUpEngine.catchUpTo(serverLevel, location, lineage, currentTick, loadedIncomeActive);
            // Decoration bookkeeping, polled here instead of the BLib chunk-load event (see ResinDecorator). Right
            // after
            // catch-up so freshly caught-up claims are visible.
            com.alien.common.gameplay.hive.growth.ResinDecorator.sweepLoaded(serverLevel, location);
            // A watched hive raises its own founding queen. This stamps the shared spread cooldown and the seven-day
            // daughter gate on success, so the abstract attempt below is blocked. It only gets a turn when the
            // promotion
            // could not run, for example with no heavy loaded.
            com.alien.common.gameplay.hive.growth.QueenPromotionService.tryPromote(
                serverLevel,
                location,
                lineage,
                HiveLocationRegistry.INSTANCE.config(),
                currentTick
            );
            AbstractSpreadAttempt.tryRun(server, location.lineageFactionId(), lineage, location, currentTick);

            var config = HiveLocationRegistry.INSTANCE.config();
            SurfacePartyDispatch.tryRun(server, location, config);
            SurfacePartyLifecycleTask.run(server, location, config);
            BiomassHuntingPartyDispatch.tryRun(server, location, config);
            BiomassHuntingPartyLifecycleTask.run(server, location, config);
            com.alien.common.gameplay.hive.party.HostHuntPartyDispatch.tryRun(server, location, config);
            com.alien.common.gameplay.hive.party.HostHuntPartyLifecycleTask.run(server, location, config);
            // A hostable intruder already inside the hive. After the surface hunt: it waits while any host hunt is out,
            // while the surface hunt ignores an internal one.
            com.alien.common.gameplay.hive.party.InternalHostPartyDispatch.tryRun(server, location, config);
            AttackPartyDispatch.tryRun(server, location, config);
            AttackPartyLifecycleTask.run(server, location, config);

            // Relay the egg backlog: an egg only asks for a hauler within 16 blocks, so eggs laid away from workers are
            // never
            // heard. Find a waiting egg and hand it to a free worker; PickUpEggAction's duct travel gets him there.
            var t_egg_haul = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.economy.EggHaulDispatch.run(serverLevel, location);
            if (t_egg_haul != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("loaded/egg_haul", t_egg_haul);
            }
        }

        // Take in the hive's own strays (host-born xenomorphs that never joined) before anything counts its workers.
        // See HiveStrayAdoption.
        if (cadenceTick % com.alien.common.gameplay.hive.faction.HiveStrayAdoption.TICK_INTERVAL == 0L) {
            com.alien.common.gameplay.hive.faction.HiveStrayAdoption.run(serverLevel, location);
        }

        // Structure growth: one piece off an open frontier socket every 200 ticks, so the hive expands visibly.
        if (cadenceTick % 200L == 0L) {
            if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
                // Build-free mode: no pieces are commissioned. The gate lives here because this is where both the
                // router and the
                // planner are dispatched. Read live from config: turning it on stops building, it doesn't un-build.
            } else if (location.isBuildFrozenForWarPrep()) {
                // No new pieces commissioned during the preparation truce.
            } else if (com.alien.common.gameplay.hive.structure.HiveRouter.ENABLED) {
                com.alien.common.gameplay.hive.structure.HiveRouter.route(server, serverLevel, location);
            } else {
                com.alien.common.gameplay.hive.structure.HiveStructurePlanner.tryGrow(server, serverLevel, location);
            }
            // Pour the jelly bank into the placed vats for display (royal chambers first, then vaults).
            com.alien.common.gameplay.hive.economy.JellyVatDisplay.sync(serverLevel, location);
            // Banked reserve eggs restock free nursery beds (one per cycle, hauled by the drones).
            com.alien.common.gameplay.hive.spawning.EggRestockTask.run(serverLevel, location);
            // Captured terrain spawners move into harvest-chamber slots as chambers and slots free up.
            com.alien.common.gameplay.hive.structure.HarvestChamberTask.run(serverLevel, location);
            // A webbed host awaiting an egg releases one stored nursery egg, which a carrier then ferries to it.
            com.alien.common.gameplay.hive.structure.HostEggFerryTask.run(serverLevel, location);
            // Idle host-born adults walk to a vent and fold into the brood bank (uncapped, off the member cap).
            com.alien.common.gameplay.hive.economy.BroodBankTask.run(serverLevel, location);

            // Members that can never walk home (e.g. a nether xeno in the lava under its hive) are banked. Runs on the
            // existing
            // member sweep, so it costs one distance comparison per member per 2 seconds.
            com.alien.common.gameplay.hive.economy.StrandedMemberRecovery.sweep(serverLevel, location);
        }
    }

    /**
     * Each location's answer, kept for {@link #LOADED_CHUNK_CACHE_TICKS}: this is asked several times a tick for every
     * live hive, loaded or not, and walked up to every claimed chunk each time. A second's delay noticing a chunk load
     * or unload changes nothing here. Weak, so a removed location drops out.
     */
    private static final java.util.Map<HiveLocation, long[]> LOADED_CHUNK_CACHE =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static final long LOADED_CHUNK_CACHE_TICKS = 20L;

    public static boolean hasLoadedClaimedChunk(ServerLevel level, HiveLocation location) {
        var now = level.getGameTime();
        var cached = LOADED_CHUNK_CACHE.get(location);

        if (cached != null && now >= cached[0] && now - cached[0] < LOADED_CHUNK_CACHE_TICKS) {
            return cached[1] != 0L;
        }

        var loaded = false;

        for (var chunk : location.claimedChunks()) {
            if (level.getChunkSource().hasChunk(chunk.x, chunk.z)) {
                loaded = true;
                break;
            }
        }

        LOADED_CHUNK_CACHE.put(location, new long[] { now, loaded ? 1L : 0L });
        return loaded;
    }

    private static boolean isPlayerNearby(ServerLevel level, HiveLocation location) {
        // Loaded biomass income accrues whenever a player is within the boss-bar radius, not only when the hive is
        // angry; a
        // founding queen must stay calm yet needs biomass for her ovipositor.
        var radius = HiveLocationRegistry.INSTANCE.config().bossBarDisplayRadiusBlocks();
        var radiusSqr = (double) radius * radius;
        var center = location.centerPos();
        for (var player : level.players()) {
            // Creative and spectator players count: this is about whether anyone is around, and filtering them left an
            // admin-watched hive with no income.
            if (player.blockPosition().distSqr(center) <= radiusSqr) {
                return true;
            }
        }
        return false;
    }
}
