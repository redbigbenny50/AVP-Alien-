package com.alien.common.gameplay.hive.structure.carve;

import com.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.FrontierSocket;
import com.alien.common.gameplay.hive.structure.HivePieceRegistry;
import com.alien.common.gameplay.hive.structure.HiveRouter;
import com.alien.common.gameplay.hive.structure.HiveStructurePlacer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * The carve tick: advances a hive's active {@link CarveSite}. Clumps of the piece's authored air clear on a timer (dig
 * step every {@link #DIG_INTERVAL_TICKS}), resin fill trails behind as bounded {@code placeInWorld} patches once
 * {@link #FILL_START_FRACTION} of columns are dug, and completion runs one full stamp, the liquid drain and
 * {@code finalizePlacement}. Called every loaded-location tick; the dig and fill steps are timed, and the per-tick
 * bookkeeping is cheap (running column counts on the site, front searches that resume where they stopped, and a fill
 * search that returns at once when no dug column is waiting for resin). Never-wedge rule: any failure resolves the site
 * (legacy instant stamp, or restoring the consumed frontier socket) instead of leaving it.
 */
public final class CarveSiteWork {

    /** Each site's stamped cells, for the fill's salvage sweep; dropped with the site. */
    private static final java.util.Map<CarveSite, it.unimi.dsi.fastutil.longs.LongSet> WRITTEN_CELLS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private CarveSiteWork() {}

    /**
     * One dig clump every 7s. A 1x1 piece (256 columns) at radius {@link #DIG_RADIUS} takes about 90s with one digger.
     */
    public static final int DIG_INTERVAL_TICKS = 140;

    /** One fill patch every 7s, trailing the dig front. */
    public static final int FILL_INTERVAL_TICKS = 140;

    /** Fill starts once this fraction of the columns is dug. */
    public static final float FILL_START_FRACTION = 0.25f;

    /** While a site is unstaffed and paused, say so this often: once a minute. */
    private static final int UNSTAFFED_LOG_INTERVAL_TICKS = 1200;

    /** Break-effect samples per dig clump - feedback without a machine-gun of sound. */
    private static final int DIG_SOUND_SAMPLES = 6;

    /**
     * The queen's solo dig pace for her founding core. {@code queen_chamber_3x3} is 2304 columns and a step clears up
     * to 25 (radius {@link #DIG_RADIUS}), so about 92 steps: roughly 5.4 minutes solo. Helpers divide it:
     * {@code 70 / (1 + diggers)}.
     */
    private static final int QUEEN_DIG_INTERVAL_TICKS = 70;

    /**
     * Fallback pace when no drones exist to place the core resin: the queen places it herself at half a lone placer's
     * rate, so founding can stall but never deadlock.
     */
    private static final int QUEEN_FALLBACK_FILL_INTERVAL_TICKS = FILL_INTERVAL_TICKS * 2;

    /** Dig clump radius in columns (Chebyshev). */
    public static final int DIG_RADIUS = 2;

    /** Fill patch radius in columns (Chebyshev). */
    public static final int FILL_RADIUS = 4;

    /**
     * Advances {@code location}'s active carve site by one loaded tick: hydrates a site loaded from NBT, then runs
     * whichever of dig / fill / completion is due. No active site returns immediately.
     */
    public static void tickActive(MinecraftServer server, ServerLevel level, HiveLocation location) {
        if (!location.hasActiveCarveSite()) {
            return;
        }

        // Lazy NBT hydration: rebuilding the PieceMatch needs the piece registry, which needs the server.
        if (location.activeCarveSite() == null) {
            loadPendingSite(server, location);
        }
        var site = location.activeCarveSite();
        if (site == null) {
            return; // pending tag failed to load; the never-wedge fallback already restored the socket
        }

        // Template hydration: resolve placement and authored air once. On failure hydrate() has already resolved the
        // site.
        if (site.workOrder == null && !hydrate(level, location, site)) {
            return;
        }

        // Only work while the footprint is actually loaded - block writes on unloaded chunks would sync-load them.
        for (ChunkPos chunk : site.match().occupiedChunks()) {
            if (!level.getChunkSource().hasChunk(chunk.x, chunk.z)) {
                return;
            }
        }

        long now = level.getGameTime();

        // The crew: sourcing, release, steering and dig gait live in CarveWorkers; the active staffing sets the pace.
        // Work
        // doesn't wait for a drone to physically arrive (a stuck drone must never wedge the build). One front per
        // digger
        // so the crew spreads out; excavation still follows the work order.
        var digFronts = pendingDigFronts(site, CarveWorkers.MAX_DIGGERS + 1);
        var fillFrontKey = nextColumn(site, true);
        var fillFront = fillFrontKey == null
            ? null
            : new BlockPos(fillFrontKey.x(), site.floorY() + 1, fillFrontKey.z());
        var crew = CarveWorkers.tick(level, location, site, digFronts, fillFront);

        // Zero workers = zero progress: the build waits until the reserve refills and a crew re-sources. The founding
        // core
        // is exempt: the queen digs it and has a fill fallback.
        if (!site.isFoundingCore() && crew.unstaffed() && !site.isComplete()) {
            if (now >= site.nextUnstaffedLogTick) {
                site.nextUnstaffedLogTick = now + UNSTAFFED_LOG_INTERVAL_TICKS;
                Alien.LOGGER.info(
                    "Hive at {}: carve site for {} is unstaffed - no free drones, nothing in reserve. Build paused.",
                    location.centerPos(),
                    site.match().piece().id()
                );
            }
            return;
        }

        // Founding core: the queen is the digger at her fixed pace (no drone diggers), and her stand-dig sequence
        // tracks the
        // excavation. An inhibited or ovipositor-bound queen can't dig, though, and the carve runs from the location
        // tick,
        // not her AI, so it must check.
        var founderCanDig = founderCanDig(level, location);

        if (site.isFoundingCore()) {
            tickQueenDig(level, location, site, crew.unstaffed(), founderCanDig);
        }

        // She is here but held (inhibited, chained, ovipositor-bound) and no drone digs either: keep the dig clock at
        // now, so the catch-up below never pays out the time she was stopped. Only when she is loaded: right after a
        // reload the chunks come in before the entities, and that first tick must not forgive the unloaded debt.
        if (
            site.isFoundingCore()
                && !founderCanDig
                && crew.diggers() == 0
                && site.nextDigTick != 0L
                && site.nextDigTick < now
                && location.founderId() != null
                && level.getEntity(location.founderId()) != null
        ) {
            site.nextDigTick = now;
        }

        // A founding core with an incapacitated founder needs real diggers like any other site.
        // Unloaded catch-up: nothing runs while the chunks are unloaded, and the first loaded tick settles the missed
        // dig
        // steps from the persisted clock (the same model CatchUpEngine uses for biomass and claims).
        if (site.isFoundingCore() && founderCanDig) {
            catchUpFoundingDig(location, site, now);
        }

        var digStaffed = (site.isFoundingCore() && founderCanDig) || crew.diggers() > 0;
        if (digStaffed) {
            if (site.nextDigTick == 0L) {
                site.nextDigTick = now; // first dig fires immediately - visible progress the moment work starts
            }
            if (now >= site.nextDigTick) {
                digStep(level, location, site);
                site.nextDigTick = now
                    + (site.isFoundingCore()
                        ? coreDigIntervalTicks(crew.diggers(), location.isForcedEmpressFounding())
                        : digIntervalTicks(crew.diggers()));
            }
        }

        // Fill: normal placer pace when staffed; on the founding core with no placers, the queen's slow fallback.
        var fillInterval = crew.placers() > 0
            ? FILL_INTERVAL_TICKS / crew.placers()
            : site.isFoundingCore() ? QUEEN_FALLBACK_FILL_INTERVAL_TICKS : 0;
        // Growth pieces trail resin behind the dig; the founding core resins only after the whole volume is dug (carve,
        // then eggsack, then resin), or resin under her feet trips the eggsack's "already prepared" check mid-dig.
        var fillGateOpen = site.isFoundingCore()
            ? site.isFullyExcavated()
            : site.excavatedFraction() >= FILL_START_FRACTION;
        if (fillInterval > 0 && fillGateOpen) {
            if (site.nextFillTick == 0L) {
                site.nextFillTick = now; // fill starts the moment the gate opens
            }
            if (now >= site.nextFillTick) {
                fillStep(level, location, site);
                site.nextFillTick = now + fillInterval;
            }
        }

        if (site.isComplete()) {
            complete(level, location, site);
        }
    }

    /**
     * Marks every dig step whose time passed while the location was unloaded. Bookkeeping only: replaying the block
     * writes would break thousands of blocks in one tick; the completion stamp lays the finished piece down instead.
     * {@code nextDigTick} is persisted ({@code CarveSite.NBT_NEXT_DIG_TICK}) so a restart doesn't forgive the debt.
     */
    private static void catchUpFoundingDig(HiveLocation location, CarveSite site, long now) {
        if (site.nextDigTick == 0L || site.isFullyExcavated()) {
            return;
        }

        // Use the same interval the loaded path would, forced flag included, or a forced empress's 2x would only apply
        // while
        // a player watched.
        var interval = coreDigIntervalTicks(0, location.isForcedEmpressFounding());
        var owed = (now - site.nextDigTick) / interval;
        if (owed <= 0L) {
            return; // nothing missed - this is just the ordinary loaded path
        }

        // Break on the step's own result, not isFullyExcavated(), which is a linear scan of every column.
        for (var i = 0L; i < owed; i++) {
            if (!markDigStepExcavated(site)) {
                break; // nothing left to dig - the rest of the debt is moot
            }
        }
        site.nextDigTick = now;
    }

    /**
     * The bookkeeping half of {@link #digStep}: the same columns, none of the block writes.
     *
     * @return false when there was nothing left to excavate, so the caller can stop instead of re-scanning to find out.
     */
    private static boolean markDigStepExcavated(CarveSite site) {
        var center = nextColumn(site, false);
        if (center == null) {
            return false;
        }
        for (CarveSite.ColumnKey key : site.workOrder) {
            if (cheby(key, center) > DIG_RADIUS) {
                continue;
            }
            var column = site.columns().get(key);
            if (column == null || column.isExcavated()) {
                continue;
            }
            column.markExcavated();
        }

        return true;
    }

    // ---- Hydration ----

    /** Rebuilds the site object from the NBT tag stored at load. Registry-missing piece = restore socket, clear. */
    private static void loadPendingSite(MinecraftServer server, HiveLocation location) {
        var tag = location.pendingCarveSiteTag();
        if (tag == null) {
            return;
        }
        var site = CarveSite.load(tag, HivePieceRegistry.get(server), location);
        if (site == null) {
            // The saved piece no longer exists (datapack changed): restore the consumed socket from the raw tag. A
            // founding tag
            // (no socket) uses the founding legacy fallback so the chamber and royal ring still exist.
            if (tag.contains(CarveSite.NBT_SOCKET)) {
                location.frontierSockets().add(FrontierSocket.fromTag(tag.getCompound(CarveSite.NBT_SOCKET)));
            } else {
                var level = server.getLevel(location.dimension());
                if (level != null) {
                    com.alien.common.gameplay.hive.structure.HiveStructureFounding.legacyFoundingFallback(
                        level,
                        location
                    );
                }
            }
            Alien.LOGGER.warn(
                "Hive at {}: saved carve site references a piece missing from the registry - site dropped, socket restored.",
                location.centerPos()
            );
            location.setActiveCarveSite(null);
            return;
        }
        location.setActiveCarveSite(site);
        Alien.LOGGER.info("Hive at {}: resumed {} from save.", location.centerPos(), site.describe());
    }

    /**
     * Resolves the template once into transient state: the placement, authored-air cells by column, and the outward
     * work order. Columns with no authored air are pre-marked excavated. Re-derived after every load. Returns false
     * after resolving a hydration failure (site already cleared).
     */
    private static boolean hydrate(ServerLevel level, HiveLocation location, CarveSite site) {
        var resolved = HiveStructurePlacer.resolvePlacement(level, location, site.match());
        if (resolved == null) {
            fallbackInstant(level, location, site, "template not found at hydration");
            return false;
        }

        var airByColumn = new LinkedHashMap<CarveSite.ColumnKey, List<BlockPos>>();
        for (var info : resolved.template().filterBlocks(resolved.placeAt(), resolved.settings(), Blocks.AIR)) {
            var key = new CarveSite.ColumnKey(info.pos().getX(), info.pos().getZ());
            airByColumn.computeIfAbsent(key, k -> new ArrayList<>()).add(info.pos());
        }

        // Sweep order, nearest first: growth pieces eat outward from the connected socket; the founding core has no
        // socket
        // and eats outward from its own center.
        int refX;
        int refZ;
        var socket = site.connectedTo();
        if (socket != null) {
            refX = socket.chunk().getMinBlockX() + 8 + socket.facing().getStepX() * 8;
            refZ = socket.chunk().getMinBlockZ() + 8 + socket.facing().getStepZ() * 8;
        } else {
            var chunks = site.match().occupiedChunks();
            long sumX = 0;
            long sumZ = 0;
            for (ChunkPos c : chunks) {
                sumX += c.getMinBlockX() + 8;
                sumZ += c.getMinBlockZ() + 8;
            }
            refX = (int) (sumX / Math.max(1, chunks.size()));
            refZ = (int) (sumZ / Math.max(1, chunks.size()));
        }
        var order = new ArrayList<>(site.columns().keySet());
        order.sort((a, b) -> {
            long da = (long) (a.x() - refX) * (a.x() - refX) + (long) (a.z() - refZ) * (a.z() - refZ);
            long db = (long) (b.x() - refX) * (b.x() - refX) + (long) (b.z() - refZ) * (b.z() - refZ);
            if (da != db) {
                return Long.compare(da, db);
            }
            return a.x() != b.x() ? Integer.compare(a.x(), b.x()) : Integer.compare(a.z(), b.z());
        });

        for (var entry : site.columns().entrySet()) {
            if (!airByColumn.containsKey(entry.getKey())) {
                entry.getValue().markExcavated();
            }
        }

        site.resolved = resolved;
        site.airCellsByColumn = airByColumn;
        site.workOrder = order;
        site.digCursor = 0;
        site.fillCursor = 0;
        return true;
    }

    /**
     * Never-wedge fallback: a site that can't hydrate resolves via the instant stamp. If even that is impossible, the
     * consumed socket is restored so the frontier stays routable. Either way the site clears.
     */
    private static void fallbackInstant(ServerLevel level, HiveLocation location, CarveSite site, String reason) {
        Alien.LOGGER.warn(
            "Hive at {}: carve site for {} cannot proceed ({}) - falling back to the instant stamp.",
            location.centerPos(),
            site.match().piece().id(),
            reason
        );
        if (site.isFoundingCore()) {
            clearQueenStandDig(level, location);
            // The founding core has no socket; stamp the chamber and run the founding tail in one call.
            com.alien.common.gameplay.hive.structure.HiveStructureFounding.legacyFoundingFallback(level, location);
        } else if (HiveStructurePlacer.place(level, location, site.match(), site.connectedTo())) {
            HiveRouter.growVatsIfJellyChamber(level, location, site.match());
        } else {
            location.frontierSockets().add(site.connectedTo());
            Alien.LOGGER.warn(
                "Hive at {}: fallback stamp also failed for {} - socket restored to the frontier.",
                location.centerPos(),
                site.match().piece().id()
            );
        }
        // Hydration failure means no crew was sourced, but disbanding an empty roster is free.
        CarveWorkers.disband(level, location, site);
        location.setActiveCarveSite(null);
    }

    // ---- The dig step ----

    /** Safety net: whatever ends a founding site also lowers her dig flag, so the loop can never stick. */
    private static void clearQueenStandDig(ServerLevel level, HiveLocation location) {
        var founderId = location.founderId();
        if (
            founderId != null
                && level.getEntity(
                    founderId
                ) instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.CarvingRoyal queen
                && queen.isStandDigging()
        ) {
            queen.setStandDigging(false);
        }
    }

    /**
     * Whether the founding queen can actually dig: not missing, dead, inhibited or bound to her ovipositor.
     */
    private static boolean founderCanDig(ServerLevel level, HiveLocation location) {
        var founderId = location.founderId();
        if (founderId == null) {
            return false;
        }
        if (
            !(level.getEntity(
                founderId
            ) instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.CarvingRoyal queen)
                || !queen.asMob().isAlive()
        ) {
            return false;
        }

        // Each royal answers for herself: the empress can be neither chained nor inhibited.
        return queen.canCarve();
    }

    /**
     * Keeps the queen's synced stand-dig flag matched to the core's excavation: true while columns remain. The client
     * QueenAnimator turns its edges into the start / loop / stop clips. If she is dead or unloaded the carve continues.
     */
    private static void tickQueenDig(
        ServerLevel level,
        HiveLocation location,
        CarveSite site,
        boolean unstaffed,
        boolean founderCanDig
    ) {
        var founderId = location.founderId();
        if (founderId == null) {
            return;
        }
        if (
            !(level.getEntity(
                founderId
            ) instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.CarvingRoyal queen)
                || !queen.asMob().isAlive()
        ) {
            return;
        }
        var shouldDig = !site.isFullyExcavated() && founderCanDig;
        if (queen.isStandDigging() != shouldDig) {
            queen.setStandDigging(shouldDig);
        }

        if (shouldDig) {
            bootstrapFoundingCrew(location, queen, unstaffed);
            recoverStuckDigger(level, location, site, queen);
        } else {
            STUCK_TICKS.remove(location.id());
            LAST_DIGGER_POS.remove(location.id());
        }
    }

    /**
     * Forgets the per-hive crew and stuck-digger tracking when the server stops, so it does not carry into the next
     * world.
     */
    public static void clearForServerStop() {
        CREW_BOOTSTRAPPED.clear();
        LAST_DIGGER_POS.clear();
        STUCK_TICKS.clear();
    }

    /** Locations already handed a founding crew this session. Transient - see the zero-worker gate below. */
    private static final java.util.Set<com.alien.common.gameplay.hive.id.HiveLocationId> CREW_BOOTSTRAPPED =
        new java.util.HashSet<>();

    /**
     * Gives the founding queen her first workers while she digs her core, once her claim exists so spawned drones
     * auto-join as members. Fires only when the crew came back unstaffed, and once per location per session (so killing
     * the crew can't be farmed); transient, so a restart can re-bootstrap a hive that still has nobody.
     */
    private static void bootstrapFoundingCrew(
        HiveLocation location,
        com.alien.common.gameplay.entity.living.alien.xenomorph.CarvingRoyal queen,
        boolean unstaffed
    ) {
        if (!unstaffed || !CREW_BOOTSTRAPPED.add(location.id())) {
            return;
        }

        queen.spawnFoundingCrewForCarve();
        Alien.LOGGER.info("Hive at {}: founding queen had no workers - spawned her founding crew.", location.centerPos());
    }

    /** Last observed position of each founding digger, for the stuck check below. Transient by design. */
    private static final java.util.Map<com.alien.common.gameplay.hive.id.HiveLocationId, net.minecraft.world.phys.Vec3> LAST_DIGGER_POS =
        new java.util.HashMap<>();

    private static final java.util.Map<com.alien.common.gameplay.hive.id.HiveLocationId, Integer> STUCK_TICKS =
        new java.util.HashMap<>();

    /** Below this, she has not meaningfully moved since the last tick. */
    private static final double STUCK_MOVE_EPSILON = 0.05;

    /**
     * Slack allowed outside the site's own footprint before she counts as lost. A margin, not a radius: a 3x3 core is
     * 48 blocks across.
     */
    private static final double AT_SITE_MARGIN = 8.0;

    /** Vertical slack on the footprint test - she may be anywhere in the shaft she is cutting, above or below floor. */
    private static final double AT_SITE_VERTICAL_MARGIN = 512.0;

    /** Ten seconds of no movement while stranded. Long enough that a brief snag never teleports her. */
    private static final int STUCK_TICKS_BEFORE_WARP = 200;

    /**
     * Warps a founding queen back to her core if she gets stranded while digging it; the carve finishes on its timer
     * either way, so nothing else notices. The test is standing still while outside the site footprint (plus
     * {@link #AT_SITE_MARGIN}) for {@link #STUCK_TICKS_BEFORE_WARP}; digging is standing still, so being still alone
     * isn't enough. Use the footprint, never {@code PieceMatch#originChunk}, which is the min corner, not the centre.
     */
    private static void recoverStuckDigger(
        ServerLevel level,
        HiveLocation location,
        CarveSite site,
        com.alien.common.gameplay.entity.living.alien.xenomorph.CarvingRoyal queen
    ) {
        var footprint = siteFootprint(site, location);
        var atSite = footprint.inflate(AT_SITE_MARGIN, AT_SITE_VERTICAL_MARGIN, AT_SITE_MARGIN)
            .contains(queen.asMob().position());
        var previous = LAST_DIGGER_POS.put(location.id(), queen.asMob().position());

        if (atSite || previous == null || previous.distanceTo(queen.asMob().position()) > STUCK_MOVE_EPSILON) {
            STUCK_TICKS.remove(location.id());
            return;
        }

        var stuckFor = STUCK_TICKS.merge(location.id(), 1, Integer::sum);
        if (stuckFor < STUCK_TICKS_BEFORE_WARP) {
            return;
        }

        STUCK_TICKS.remove(location.id());
        LAST_DIGGER_POS.remove(location.id());

        var core = footprint.getCenter();
        // Measured before the teleport.
        var strandedBy = (int) queen.asMob().position().distanceTo(core);

        queen.asMob().teleportTo(core.x, footprint.minY, core.z);
        queen.asMob().getNavigation().stop();
        Alien.LOGGER.info(
            "Hive at {}: founding queen was stranded {} blocks outside her core footprint for {} ticks - warped back to {}.",
            location.centerPos(),
            strandedBy,
            stuckFor,
            BlockPos.containing(core.x, footprint.minY, core.z)
        );
    }

    /**
     * The block-space box the carve site occupies at the hive floor, from {@code occupiedChunks()}, so it is right for
     * any piece size. Y is a thin slice; callers inflate it.
     */
    private static net.minecraft.world.phys.AABB siteFootprint(CarveSite site, HiveLocation location) {
        var minChunkX = Integer.MAX_VALUE;
        var minChunkZ = Integer.MAX_VALUE;
        var maxChunkX = Integer.MIN_VALUE;
        var maxChunkZ = Integer.MIN_VALUE;

        for (var chunk : site.match().occupiedChunks()) {
            minChunkX = Math.min(minChunkX, chunk.x);
            minChunkZ = Math.min(minChunkZ, chunk.z);
            maxChunkX = Math.max(maxChunkX, chunk.x);
            maxChunkZ = Math.max(maxChunkZ, chunk.z);
        }

        var floorY = location.hiveFloorY();

        return new net.minecraft.world.phys.AABB(
            minChunkX * 16.0,
            floorY,
            minChunkZ * 16.0,
            maxChunkX * 16.0 + 16.0,
            floorY,
            maxChunkZ * 16.0 + 16.0
        );
    }

    /**
     * The founding core's dig cadence. The queen is always a digger and isn't on the roster, so each helper divides the
     * interval further, up to queen + {@link CarveWorkers#MAX_DIGGERS}: 70 ticks solo, 17 with a full crew.
     */
    private static int coreDigIntervalTicks(int helperDiggers) {
        return coreDigIntervalTicks(helperDiggers, false);
    }

    /**
     * A forced empress digs her founding core at double pace. Halves the interval rather than adding claws, so a forced
     * core with a full crew is twice as fast as a natural one with a full crew.
     */
    private static int coreDigIntervalTicks(int helperDiggers, boolean forced) {
        var claws = 1 + Math.min(helperDiggers, CarveWorkers.MAX_DIGGERS);
        var interval = QUEEN_DIG_INTERVAL_TICKS / claws;
        return Math.max(1, forced ? interval / 2 : interval);
    }

    /** Up to {@code limit} columns still needing excavation, in work order - one standing spot per digger. */
    private static java.util.List<BlockPos> pendingDigFronts(CarveSite site, int limit) {
        if (site.isFullyExcavated()) {
            return java.util.List.of();
        }
        var fronts = new java.util.ArrayList<BlockPos>(limit);
        var order = site.workOrder;
        for (var i = advanceDigCursor(site); i < order.size(); i++) {
            var key = order.get(i);
            var column = site.columns().get(key);
            if (column == null || column.isExcavated()) {
                continue;
            }
            fronts.add(new BlockPos(key.x(), site.floorY() + 1, key.z()));
            if (fronts.size() >= limit) {
                break;
            }
        }
        return fronts;
    }

    /** Dig interval for the active digger count: 90s / 60s / 30s on a 1x1 piece for 1 / 2 / 3 diggers. */
    private static int digIntervalTicks(int diggers) {
        var d = Math.min(diggers, CarveWorkers.MAX_DIGGERS);
        return (int) Math.round(DIG_INTERVAL_TICKS * (90.0 - 30.0 * (d - 1)) / 90.0);
    }

    /**
     * Clears one clump: the next unexcavated column in the work order plus its unexcavated neighbours within
     * {@link #DIG_RADIUS}, authored-air cells removed full height.
     */
    private static void digStep(ServerLevel level, HiveLocation location, CarveSite site) {
        var center = nextColumn(site, false);
        if (center == null) {
            return; // excavation done; fill is still catching up
        }
        var cleared = 0;
        var samplePositions = new ArrayList<BlockPos>(DIG_SOUND_SAMPLES);
        var sampleStates = new ArrayList<BlockState>(DIG_SOUND_SAMPLES);
        var pos = new BlockPos.MutableBlockPos();
        // Shared scratch for the leak check - a dig step clears hundreds of cells, so this must not allocate per cell.
        var neighbourScratch = new BlockPos.MutableBlockPos();
        for (CarveSite.ColumnKey key : site.workOrder) {
            if (cheby(key, center) > DIG_RADIUS) {
                continue;
            }
            var column = site.columns().get(key);
            if (column == null || column.isExcavated()) {
                continue;
            }
            var cells = site.airCellsByColumn.get(key);
            if (cells != null) {
                for (BlockPos cell : cells) {
                    pos.set(cell);
                    var state = level.getBlockState(pos);
                    // Unbreakable blocks (bedrock, end portal frames, reinforced deepslate) and BLib's
                    // should-not-be-destroyed tag stay: carving removed them like any other block. Spawners are
                    // breakable and still carved (the harvest chamber takes them); hive vents and webs are not
                    // protected here either.
                    if (
                        !state.isAir()
                            && (state.getDestroySpeed(level, pos) < 0.0F
                                || state.is(com.blib.api.common.tag.v1.BLibBlockTags.SHOULD_NOT_BE_DESTROYED))
                    ) {
                        continue;
                    }
                    if (!state.isAir()) {
                        // Play the vanilla break effect for a spread of the broken blocks rather than hundreds.
                        if (samplePositions.size() < DIG_SOUND_SAMPLES && cleared % 8 == 0) {
                            samplePositions.add(cell.immutable());
                            sampleStates.add(state);
                        }
                        cleared++;
                        // Salvage before the block goes: HiveSalvage reads the block entity, which is gone once the
                        // cell is air. The tag
                        // test inside is a single flag read.
                        HiveSalvage.capture(level, location, pos.immutable(), state);
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                        sealLiquidNeighbours(level, pos, neighbourScratch);
                    }
                }
            }
            column.markExcavated();
        }
        for (var i = 0; i < samplePositions.size(); i++) {
            level.levelEvent(2001, samplePositions.get(i), Block.getId(sampleStates.get(i)));
        }
    }

    /**
     * Plugs any liquid the newly opened cell is exposed to, so an active dig doesn't flood (the completion drain only
     * runs on finished pieces). Seals the face rather than deleting the fluid, using the block under the leak where
     * possible; a plug on a cell carved later is simply removed again.
     */
    private static void sealLiquidNeighbours(
        ServerLevel level,
        BlockPos.MutableBlockPos openedCell,
        BlockPos.MutableBlockPos neighbour
    ) {
        for (Direction direction : Direction.values()) {
            neighbour.set(openedCell).move(direction);
            if (level.getFluidState(neighbour).isEmpty()) {
                continue;
            }
            level.setBlock(neighbour.immutable(), plugFor(level, neighbour), 2);
        }
    }

    /**
     * A sealing block that blends in: the block below the leak if it can be copied, else basalt in the nether (lava
     * leaks usually have more lava below) and stone elsewhere.
     */
    private static BlockState plugFor(ServerLevel level, BlockPos leak) {
        var belowPos = leak.below();
        var below = level.getBlockState(belowPos);
        if (below.isSolidRender(level, belowPos) && level.getFluidState(belowPos).isEmpty()) {
            return below;
        }
        if (level.dimension() == net.minecraft.world.level.Level.NETHER) {
            return Blocks.BASALT.defaultBlockState();
        }
        return Blocks.STONE.defaultBlockState();
    }

    // ---- The fill step ----

    /**
     * Stamps one patch: dug-but-unfilled columns within {@link #FILL_RADIUS} of the fill front, floor to
     * {@link CarveSite#reachableCeilingY()}, via a bounded {@code placeInWorld}. If an undug column with air still to
     * dig falls inside the rectangle, the radius shrinks (down to the front column) so resin never lands in unexcavated
     * ground.
     */
    private static void fillStep(ServerLevel level, HiveLocation location, CarveSite site) {
        var center = nextColumn(site, true);
        if (center == null) {
            return; // nothing dug-and-unfilled right now; fill waits on the diggers
        }
        for (int radius = FILL_RADIUS; radius >= 0; radius--) {
            var selected = new ArrayList<CarveSite.ColumnKey>();
            int minX = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (CarveSite.ColumnKey key : site.workOrder) {
                if (cheby(key, center) > radius) {
                    continue;
                }
                var column = site.columns().get(key);
                if (column == null || !column.isExcavated() || column.isFilled()) {
                    continue;
                }
                selected.add(key);
                minX = Math.min(minX, key.x());
                minZ = Math.min(minZ, key.z());
                maxX = Math.max(maxX, key.x());
                maxZ = Math.max(maxZ, key.z());
            }
            if (selected.isEmpty()) {
                return;
            }
            if (radius > 0 && rectangleTouchesUndug(site, minX, minZ, maxX, maxZ)) {
                continue; // shrink: the patch rectangle would stamp resin into ground nobody has dug yet
            }

            // Pay as you fill: this patch's share of the remaining resin debt over remaining unfilled columns. A failed
            // payment
            // freezes only the fill (digging is free) and the next fill tick retries.
            var cost = patchCost(site, selected.size());
            if (cost > location.biomass()) {
                if (!site.starved) {
                    site.starved = true;
                    Alien.LOGGER.info(
                        "Hive at {}: carve starved - {} owed, {} in reserve. Resin frozen; expansion and caste"
                            + " purchases stand aside until this build is funded.",
                        location.centerPos(),
                        site.resinBiomassOwed(),
                        location.biomass()
                    );
                }
                return;
            }
            location.setBiomass(location.biomass() - cost);
            site.payResin(cost);
            site.starved = false;

            var patch = new BoundingBox(minX, site.floorY(), minZ, maxX, site.reachableCeilingY(), maxZ);
            // Salvage first, as every other stamp does: the fill writes resin into wall cells too, and an ore or a
            // chest there just vanished. Only the cells the piece writes (worked out once per site).
            HiveSalvage.sweepBeforeStamp(
                level,
                location,
                patch,
                WRITTEN_CELLS.computeIfAbsent(
                    site,
                    key -> HiveSalvage.writtenCells(site.resolved.template(), site.resolved.settings(), site.resolved.placeAt())
                )
            );
            HiveStructurePlacer.placeWorldPatch(level, site.resolved, patch);
            for (CarveSite.ColumnKey key : selected) {
                site.columns().get(key).markFilled();
            }
            // The same spread sound the veins and node cursors play, once per patch at its center.
            level.playSound(
                null,
                new BlockPos((minX + maxX) / 2, site.floorY() + 1, (minZ + maxZ) / 2),
                com.alien.common.registry.init.AlienSoundEvents.BLOCK_RESIN_SPREAD.get(),
                SoundSource.BLOCKS,
                1.0F,
                1.0F
            );
            return;
        }
    }

    /**
     * Biomass price of resining {@code patchColumns} columns: remaining debt over remaining unfilled columns, rounded
     * up and clamped to the debt. Recomputed from persisted numbers, so rounding never strands a remainder.
     */
    private static int patchCost(CarveSite site, int patchColumns) {
        var owed = site.resinBiomassOwed();
        if (owed <= 0) {
            return 0;
        }
        var unfilled = Math.max(1, site.unfilledColumnCount());
        var perColumn = (owed + unfilled - 1) / unfilled; // ceil division
        return Math.min(owed, perColumn * patchColumns);
    }

    /** True if any column inside the rectangle still has authored air to dig - the patch would jump the dig front. */
    private static boolean rectangleTouchesUndug(CarveSite site, int minX, int minZ, int maxX, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                var key = new CarveSite.ColumnKey(x, z);
                var column = site.columns().get(key);
                if (column != null && !column.isExcavated() && site.airCellsByColumn.containsKey(key)) {
                    return true;
                }
            }
        }
        return false;
    }

    // ---- Completion ----

    /**
     * Every column dug and filled: one full stamp (idempotent; closes the roof, catches stragglers, drains liquids),
     * finalizePlacement (roles + sockets - only now is the piece routable), jelly-vat growth, and the site clears.
     */
    private static void complete(ServerLevel level, HiveLocation location, CarveSite site) {
        // The piece is only finished when fully paid; settle any rounding residue here. If it can't pay, the roof pass
        // waits, like a frozen fill patch.
        var residue = site.resinBiomassOwed();
        if (residue > 0) {
            if (residue > location.biomass()) {
                if (!site.starved) {
                    site.starved = true;
                    Alien.LOGGER.info(
                        "Hive at {}: carve starved at the finish - {} still owed. Roof pass waits for funds.",
                        location.centerPos(),
                        residue
                    );
                }
                return;
            }
            location.setBiomass(location.biomass() - residue);
            site.payResin(residue);
        }
        site.starved = false;

        if (!HiveStructurePlacer.finishWorld(level, location, site.match())) {
            // Should be impossible (the template hydrated this session), but never wedge: finalize anyway without the
            // roof pass, keeping the frontier alive.
            Alien.LOGGER.warn(
                "Hive at {}: completion stamp failed for {} - finalizing with the progressive build as-is.",
                location.centerPos(),
                site.match().piece().id()
            );
        }
        if (site.isFoundingCore()) {
            clearQueenStandDig(level, location);
            // Founding tail: royal ring, open-socket registration and blueprint, deferred to here so routing can't
            // grow halls off an uncarved chamber.
            com.alien.common.gameplay.hive.structure.HiveStructureFounding.finishFoundingStructure(
                level,
                location,
                false
            );
        } else {
            HiveStructurePlacer.finalizePlacement(level, location, site.match(), site.connectedTo());
            HiveRouter.growVatsIfJellyChamber(level, location, site.match());
        }
        // Dismiss the crew: materialized workers fold back into reserves, borrowed drones return to the hive.
        CarveWorkers.disband(level, location, site);
        location.setActiveCarveSite(null);
        Alien.LOGGER.info("Hive at {}: carve complete - {}", location.centerPos(), site.describe());
    }

    // ---- Helpers ----

    /**
     * The build front: the first column in the outward work order that still needs the given kind of work - for dig,
     * the first unexcavated column; for fill, the first dug-but-unfilled one. Null when that track has nothing to do.
     */
    private static @Nullable CarveSite.ColumnKey nextColumn(CarveSite site, boolean fillFront) {
        // When the fill has caught up with the dig there is no dug-but-unfilled column: answer from the running
        // counts instead of walking the whole undug remainder every tick.
        if (fillFront && site.dugUnfilledCount() <= 0) {
            return null;
        }
        var order = site.workOrder;
        for (var i = fillFront ? advanceFillCursor(site) : advanceDigCursor(site); i < order.size(); i++) {
            var key = order.get(i);
            var column = site.columns().get(key);
            if (column == null) {
                continue;
            }
            if (fillFront ? column.isExcavated() && !column.isFilled() : !column.isExcavated()) {
                return key;
            }
        }
        return null;
    }

    /** Moves the dig cursor past columns already dug (or not in the footprint) and returns it. */
    private static int advanceDigCursor(CarveSite site) {
        var order = site.workOrder;
        while (site.digCursor < order.size()) {
            var column = site.columns().get(order.get(site.digCursor));
            if (column != null && !column.isExcavated()) {
                break;
            }
            site.digCursor++;
        }
        return site.digCursor;
    }

    /** Moves the fill cursor past columns already resined (or not in the footprint) and returns it. */
    private static int advanceFillCursor(CarveSite site) {
        var order = site.workOrder;
        while (site.fillCursor < order.size()) {
            var column = site.columns().get(order.get(site.fillCursor));
            if (column != null && !column.isFilled()) {
                break;
            }
            site.fillCursor++;
        }
        return site.fillCursor;
    }

    private static int cheby(CarveSite.ColumnKey a, CarveSite.ColumnKey b) {
        return Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z()));
    }
}
