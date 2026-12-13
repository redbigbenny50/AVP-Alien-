package com.alien.common.gameplay.hive.location;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.faction.HiveLocationFactionProvisioner;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.tick.HiveLocationLoadedTickTask;
import com.alien.common.gameplay.hive.tick.HiveLocationSlowTickTask;
import com.alien.common.gameplay.hive.tick.LineageConvoyTickTask;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-wide registry of {@link HiveLocation}s, indexed by id, by lineage, by (level, chunk), plus per-dimension
 * spatial buckets for nearest queries. Not persisted: rebuilt on server start from every {@link LineageFactionData}.
 * {@link #tick(MinecraftServer)} runs once per server tick from {@code Alien.tickHiveRegistry}, dispatching loaded
 * locations to {@link HiveLocationLoadedTickTask}, sampling slow work, and every
 * {@link HiveConfig#lineageScanIntervalTicks()} ticks running the lineage lifecycle scans.
 */
public final class HiveLocationRegistry {

    public static final HiveLocationRegistry INSTANCE = new HiveLocationRegistry();

    /** 32-chunk buckets, coarse enough that a nearest lookup scans only a handful of buckets. */
    private static final int SPATIAL_BUCKET_CHUNKS = 32;

    private final Map<HiveLocationId, HiveLocation> byId = new HashMap<>();

    private final Map<ResourceLocation, Set<HiveLocationId>> byLineage = new HashMap<>();

    private final Map<ResourceKey<Level>, Map<ChunkPos, HiveLocationId>> byChunk = new HashMap<>();

    private final Map<ResourceKey<Level>, Map<Long, Set<HiveLocationId>>> byCenterDim = new HashMap<>();

    private HiveConfig config = HiveConfig.defaults();

    /**
     * False until {@link #rebuildFromFactions()} has run once this session. Member persistence depends on the registry,
     * and entities can run their despawn check before the rebuild; this latch keeps members persistent through that
     * load window so they aren't despawned.
     */
    private boolean hasRebuilt = false;

    private long ticksSinceLastScan = 0L;

    /** The reinforcement dispatcher runs every 5 seconds. */
    private static final long REINFORCEMENT_DISPATCH_INTERVAL_TICKS = 20L * 5L;

    private long ticksSinceLastDispatch = 0L;

    private long ticksSinceLastHiveSpawn = 0L;

    /**
     * Registered locations by founder, built on demand and dropped whenever a location is added, removed or changes
     * founder. Queens and empresses look themselves up every tick; scanning every location each time cost queens x
     * locations per tick.
     */
    private @Nullable Map<UUID, List<HiveLocation>> byFounder = null;

    private HiveLocationRegistry() {}

    /**
     * Every registered location naming this founder, alive or not, in any dimension. Callers still check
     * {@code isAlive()} and the dimension themselves. Never modify the returned list.
     */
    public List<HiveLocation> foundedBy(UUID founderId) {
        var index = byFounder;
        if (index == null) {
            index = new HashMap<>();
            for (var location : byId.values()) {
                var id = location.founderId();
                if (id != null) {
                    index.computeIfAbsent(id, $ -> new ArrayList<>(1)).add(location);
                }
            }
            byFounder = index;
        }
        return index.getOrDefault(founderId, List.of());
    }

    /** Drops the founder lookup so the next {@link #foundedBy} rebuilds it. */
    public void invalidateFounderIndex() {
        byFounder = null;
    }

    /** Replaces the in-use config object. */
    public void setConfig(HiveConfig config) {
        this.config = config;
    }

    public HiveConfig config() {
        return config;
    }

    /**
     * Marks the location's lineage dirty, from both register and unregister. BLib only saves faction data marked dirty,
     * and a location minted or removed while not loaded (e.g. an inhibitor's severed claim) was otherwise lost on
     * reload. Harmless during the load-time rebuild; {@code clear()} doesn't mark (teardown).
     */
    private static void markLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (
            faction != null
                && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
        ) {
            lineage.markDirty();
        }
    }

    /**
     * Inserts a location into every index. The caller persists it into its owning {@link LineageFactionData}; this
     * registry only keeps in-memory views.
     */
    public void register(HiveLocation location) {
        if (byId.containsKey(location.id())) {
            Alien.LOGGER.warn("HiveLocationRegistry.register called for already-registered id {}", location.id());
            return;
        }

        byId.put(location.id(), location);
        markLineageDirty(location);
        byFounder = null;

        byLineage
            .computeIfAbsent(location.lineageFactionId(), $ -> new LinkedHashSet<>())
            .add(location.id());

        var byChunkForDim = byChunk.computeIfAbsent(location.dimension(), $ -> new HashMap<>());
        for (var chunk : location.claimedChunks()) {
            byChunkForDim.put(chunk, location.id());
        }

        addToSpatialIndex(location);
    }

    /** Removes a location from every index. Doesn't touch the owning {@link LineageFactionData}. */
    public void unregister(HiveLocationId id) {
        var location = byId.remove(id);

        if (location == null) {
            return;
        }

        location.onUnregistered();
        markLineageDirty(location);
        byFounder = null;

        var siblings = byLineage.get(location.lineageFactionId());
        if (siblings != null) {
            siblings.remove(id);
            if (siblings.isEmpty()) {
                byLineage.remove(location.lineageFactionId());
            }
        }

        var byChunkForDim = byChunk.get(location.dimension());
        if (byChunkForDim != null) {
            for (var chunk : location.claimedChunks()) {
                if (id.equals(byChunkForDim.get(chunk))) {
                    byChunkForDim.remove(chunk);
                }
            }
            if (byChunkForDim.isEmpty()) {
                byChunk.remove(location.dimension());
            }
        }

        removeFromSpatialIndex(location);
    }

    public @Nullable HiveLocation get(HiveLocationId id) {
        return byId.get(id);
    }

    public Collection<HiveLocation> all() {
        return Collections.unmodifiableCollection(byId.values());
    }

    /**
     * Moves a registered location to another lineage: its lineage id and this registry's lineage index together. Set on
     * the location alone, the old lineage's index kept it, and when that lineage died the location was unregistered
     * with it (a nuked hive's new irradiated lineage stopped ticking until a restart).
     */
    public void reassignLineage(HiveLocation location, ResourceLocation newLineageFactionId) {
        var oldLineageId = location.lineageFactionId();
        var siblings = byLineage.get(oldLineageId);

        if (siblings != null) {
            siblings.remove(location.id());

            if (siblings.isEmpty()) {
                byLineage.remove(oldLineageId);
            }
        }

        location.setLineageFactionId(newLineageFactionId);

        if (byId.containsKey(location.id())) {
            byLineage.computeIfAbsent(newLineageFactionId, $ -> new LinkedHashSet<>()).add(location.id());
        }
    }

    public Set<HiveLocationId> byLineage(ResourceLocation lineageFactionId) {
        return Collections.unmodifiableSet(
            byLineage.getOrDefault(lineageFactionId, Set.of())
        );
    }

    public @Nullable HiveLocation getByChunk(ResourceKey<Level> dimension, ChunkPos pos) {
        var byChunkForDim = byChunk.get(dimension);
        if (byChunkForDim == null) {
            return null;
        }

        var id = byChunkForDim.get(pos);
        return id == null ? null : byId.get(id);
    }

    /** Nearest live location in a dimension, scanning spatial-bucket rings outward. */
    public @Nullable HiveLocation findNearestInDim(ResourceKey<Level> dimension, BlockPos pos) {
        var dimBuckets = byCenterDim.get(dimension);
        if (dimBuckets == null || dimBuckets.isEmpty()) {
            return null;
        }

        var queryChunk = new ChunkPos(pos);
        var queryBucketX = bucketCoord(queryChunk.x);
        var queryBucketZ = bucketCoord(queryChunk.z);

        HiveLocation nearest = null;
        var nearestDistanceSqr = Double.MAX_VALUE;

        // Expand outward by bucket rings; check one more ring after a hit, since a closer centre may be in the next
        // one.
        for (var ring = 0; ring <= 64; ring++) {
            var foundInThisRing = false;

            for (var dx = -ring; dx <= ring; dx++) {
                for (var dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) {
                        continue;
                    }

                    var bucketKey = bucketKey(queryBucketX + dx, queryBucketZ + dz);
                    var bucket = dimBuckets.get(bucketKey);
                    if (bucket == null) {
                        continue;
                    }

                    for (var locationId : bucket) {
                        var location = byId.get(locationId);
                        if (location == null) {
                            continue;
                        }

                        var distSqr = location.centerPos().distSqr(pos);
                        if (distSqr < nearestDistanceSqr) {
                            nearestDistanceSqr = distSqr;
                            nearest = location;
                            foundInThisRing = true;
                        }
                    }
                }
            }

            if (nearest != null && !foundInThisRing) {
                break;
            }
        }

        return nearest;
    }

    /**
     * Any live location in {@code dimension} whose centre is closer than {@code minimumDistanceChunks} to
     * {@code candidate} (Chebyshev chunk distance), using the spatial buckets rather than every location.
     */
    public @Nullable HiveLocation findTooCloseToCenter(
        ResourceKey<Level> dimension,
        ChunkPos candidate,
        int minimumDistanceChunks
    ) {
        if (minimumDistanceChunks <= 0) {
            return null;
        }

        var dimBuckets = byCenterDim.get(dimension);
        if (dimBuckets == null || dimBuckets.isEmpty()) {
            return null;
        }

        var maxOffset = minimumDistanceChunks - 1;
        var minBucketX = bucketCoord(candidate.x - maxOffset);
        var maxBucketX = bucketCoord(candidate.x + maxOffset);
        var minBucketZ = bucketCoord(candidate.z - maxOffset);
        var maxBucketZ = bucketCoord(candidate.z + maxOffset);

        for (var bucketX = minBucketX; bucketX <= maxBucketX; bucketX++) {
            for (var bucketZ = minBucketZ; bucketZ <= maxBucketZ; bucketZ++) {
                var bucket = dimBuckets.get(bucketKey(bucketX, bucketZ));
                if (bucket == null) {
                    continue;
                }

                for (var locationId : bucket) {
                    var location = byId.get(locationId);
                    if (location == null || !location.isAlive()) {
                        continue;
                    }

                    if (
                        HiveLocationSpacing.chunkDistance(new ChunkPos(location.centerPos()), candidate) < minimumDistanceChunks
                    ) {
                        return location;
                    }
                }
            }
        }

        return null;
    }

    public void onChunkClaimed(HiveLocation location, ChunkPos chunk) {
        byChunk
            .computeIfAbsent(location.dimension(), $ -> new HashMap<>())
            .put(chunk, location.id());
    }

    public void onChunkReleased(HiveLocation location, ChunkPos chunk) {
        var byChunkForDim = byChunk.get(location.dimension());
        if (byChunkForDim != null && location.id().equals(byChunkForDim.get(chunk))) {
            byChunkForDim.remove(chunk);
        }
    }

    /** True once the registry has been built from faction data at least once - see {@link #hasRebuilt}. */
    public boolean hasRebuilt() {
        return hasRebuilt;
    }

    /** The id of a lineage faction that exists but has no readable data (it sleeps), or null when there is none. */
    private static @org.jetbrains.annotations.Nullable ResourceLocation sleepingLineage() {
        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }

            var faction = Alien.MOD.factions().get(factionId);

            if (faction != null && faction.data() == null) {
                return factionId;
            }
        }

        return null;
    }

    /** Walks every loaded lineage's locations and rebuilds all indexes from scratch. Called when factions load. */
    public void rebuildFromFactions() {
        byFounder = null;
        byId.clear();
        byLineage.clear();
        byChunk.clear();
        byCenterDim.clear();
        ticksSinceLastScan = 0L;
        ticksSinceLastDispatch = 0L;
        ticksSinceLastHiveSpawn = 0L;
        HiveLocationSlowTickTask.reset();
        hasRebuilt = true;

        var allIds = Alien.MOD.factions().getAllIds();
        var lineageIdCount = 0;
        var locationCount = 0;

        for (var factionId : allIds) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }

            lineageIdCount++;
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null) {
                Alien.LOGGER.warn("HiveLocationRegistry rebuild: lineage id {} resolves to null faction", factionId);
                continue;
            }

            var data = faction.data();
            if (data == null) {
                Alien.LOGGER.warn(
                    "HiveLocationRegistry rebuild: lineage id {} has null data — BLib may not have loaded yet",
                    factionId
                );
                continue;
            }

            if (!(data instanceof LineageFactionData lineageData)) {
                Alien.LOGGER.warn(
                    "HiveLocationRegistry rebuild: lineage id {} has data type {}, expected LineageFactionData",
                    factionId,
                    data.getClass().getName()
                );
                continue;
            }

            // Backfill the faction id on saves that predate the field.
            if (lineageData.factionId() == null) {
                lineageData.setFactionId(factionId);
            }
            com.alien.common.gameplay.hive.faction.FactionAesthetics.ensureClaimMapStyle(faction, lineageData.variant());

            // Backfill lineage path name + monotonic number.
            if (lineageData.lineageNumber() < 0) {
                var variantFaction = lineageData.parentVariantFactionId() != null
                    ? Alien.MOD.factions().get(lineageData.parentVariantFactionId())
                    : null;
                var allocated = variantFaction != null
                    && variantFaction.data() instanceof com.alien.common.gameplay.hive.faction.VariantFactionData variantData
                        ? variantData.allocateLineageNumber()
                        : 0L;
                lineageData.setLineageNumber(allocated);
                faction.setName(
                    com.alien.common.gameplay.hive.faction.FactionNaming.forLineage(lineageData.variant(), allocated)
                );
            }

            var locations = lineageData.locationsById();
            Alien.LOGGER.info(
                "HiveLocationRegistry rebuild: lineage {} has {} nested locations to register",
                factionId,
                locations.size()
            );

            for (var location : locations.values()) {
                register(location);
                locationCount++;

                HiveLocationFactionProvisioner.ensure(location, lineageData);
            }
        }

        // Backfill variant faction names for saves predating FactionNaming.
        for (var variant : com.alien.common.model.alien.variant.AlienVariant.VALUES) {
            var variantId = com.alien.common.gameplay.hive.id.VariantIds.of(variant);
            var variantFaction = Alien.MOD.factions().get(variantId);
            if (variantFaction == null) {
                continue;
            }
            var expectedName = com.alien.common.gameplay.hive.faction.FactionNaming.forVariant(variant);
            if (!expectedName.equals(variantFaction.name())) {
                variantFaction.setName(expectedName);
            }
            com.alien.common.gameplay.hive.faction.FactionAesthetics.ensureClaimMapStyle(variantFaction, variant);
        }

        // Self-heal: delete location factions whose HiveLocation is missing (they hang the inspector). While any
        // lineage sleeps (its data couldn't be read) its hives look like orphans, so nothing is deleted until all can
        // be read.
        var lineageAsleep = sleepingLineage();
        if (lineageAsleep != null) {
            Alien.LOGGER.error(
                "HiveLocationRegistry: lineage {} could not be read and is asleep - no hive faction will be deleted as an orphan until it reads again.",
                lineageAsleep
            );
        }

        var orphanLocationFactions = 0;
        for (var factionId : new java.util.ArrayList<>(allIds)) {
            if (lineageAsleep != null || !HiveLocationIds.isHiveLocationId(factionId)) {
                continue;
            }
            if (byId.containsKey(HiveLocationId.of(factionId))) {
                continue;
            }
            Alien.LOGGER.warn(
                "HiveLocationRegistry rebuild: deleting orphan location faction {} (no backing HiveLocation)",
                factionId
            );
            Alien.MOD.factions().remove(factionId);
            orphanLocationFactions++;
        }

        Alien.LOGGER.info(
            "HiveLocationRegistry rebuilt: scanned {} factions, found {} lineage ids, registered {} locations across "
                + "{} lineages, pruned {} orphan location factions",
            allIds.size(),
            lineageIdCount,
            locationCount,
            byLineage.size(),
            orphanLocationFactions
        );
    }

    public void repairTerritoryClaims(MinecraftServer server) {
        var reconciledChunks = 0;

        for (var location : byId.values()) {
            var level = server.getLevel(location.dimension());
            if (level == null) {
                continue;
            }

            // Re-claim any built-structure chunk whose claim was lost. Runs before the sync loop so the reclaimed
            // chunks are already in claimedChunks() and the set isn't mutated mid-iteration.
            com.alien.common.gameplay.hive.growth.HiveLocationClaims.reclaimStructureChunks(
                level,
                location,
                level.getGameTime()
            );

            for (var chunk : location.claimedChunks()) {
                // Diagnostic: syncTerritoryClaim strips only lineage- and variant-tier claims, so another location-tier
                // claimant would leave the chunk contested. Logs both ids when that happens.
                var priorClaimants = Alien.MOD.territory().getClaimants(level, chunk);
                if (
                    priorClaimants.size() > 1
                        || (priorClaimants.size() == 1 && !priorClaimants.contains(location.id().value()))
                ) {
                    Alien.LOGGER.warn(
                        "CLAIM-DIAG repair {} chunk {} incoming={} priorClaimants={} (foreign={})",
                        level.dimension().location(),
                        chunk,
                        location.id().value(),
                        priorClaimants,
                        priorClaimants.stream()
                            .filter(id -> !id.equals(location.id().value()))
                            .map(ResourceLocation::toString)
                            .toList()
                    );
                }

                HiveLocationClaims.syncTerritoryClaim(level, location, chunk);

                var afterClaimants = Alien.MOD.territory().getClaimants(level, chunk);
                if (afterClaimants.size() > 1) {
                    Alien.LOGGER.warn(
                        "CLAIM-DIAG repair LEFT {} CLAIMANTS on {} chunk {}: {} - this chunk is now CONTESTED",
                        afterClaimants.size(),
                        level.dimension().location(),
                        chunk,
                        afterClaimants
                    );
                }

                reconciledChunks++;
            }
        }

        if (reconciledChunks > 0) {
            Alien.LOGGER.info(
                "HiveLocationRegistry: reconciled {} BLib territory claims under location faction ids",
                reconciledChunks
            );
        }
    }

    /**
     * Per-server-tick entry point: every location in every dimension gets loaded-location fast work, slow work is
     * sampled within a budget, and the coarse lineage lifecycle scans run periodically.
     */
    public void tick(MinecraftServer server) {
        if (!byId.isEmpty()) {
            for (var location : new ArrayList<>(byId.values())) {
                if (!location.isAlive()) {
                    // A dead hive drops its boss bar viewers now: the bar only re-evaluates as a live location ages, so
                    // it would stay on screen until the location was unregistered.
                    location.dropBossBarViewers();
                    continue;
                }

                location.incrementAge();
                HiveLocationLoadedTickTask.run(server, location);
            }
        }

        // Convoy travel and arrival every tick. Most lineages have no convoys.
        LineageConvoyTickTask.run(server);

        HiveLocationSlowTickTask.run(server);

        // Empress emergence per-tick advancement. Cheap when no queens are emerging.
        com.alien.common.gameplay.hive.empress.EmpressEmergenceRitual.tick(server);

        // Location and lineage death checks run every tick. Location dormancy first, so lineage-empty cleanup sees
        // lineages that lost their last location this tick.
        com.alien.common.gameplay.hive.lifecycle.LocationDormancyTask.scanAll(server);
        // End-style: the leadership duel sweep, per End-style level.
        for (var duelLevel : server.getAllLevels()) {
            com.alien.common.gameplay.hive.empress.EndEmpressDuel.tick(duelLevel);
        }
        com.alien.common.gameplay.hive.lifecycle.LineageDeathHandler.scanAndKill(server);

        // An empress collecting on a hive lost to a nuke. Cheap when nothing is pending, which is almost always.
        com.alien.common.gameplay.hive.lifecycle.NukeRetribution.tick(server);

        // Irradiated ground, walls and cargo leaking into whoever is near them. Throttled to once a second inside.
        com.alien.common.gameplay.radiation.IrradiatedExposureTask.tick(server);

        // A converted hive turning its own walls irradiated, a budget of blocks at a time.
        com.alien.common.gameplay.hive.lifecycle.IrradiatedConversionSweep.tick(server);

        // A newborn irradiated hive raiding everyone who made it.
        com.alien.common.gameplay.hive.lifecycle.IrradiatedBirthRaid.tick(server);

        // Economy: jelly production, then balance buys. Every tick.
        com.alien.common.gameplay.hive.economy.JellyProduction.scanAndProduce(server);
        com.alien.common.gameplay.hive.economy.HiveBalanceTask.scanAll(server);

        ticksSinceLastHiveSpawn++;
        if (ticksSinceLastHiveSpawn >= config.hiveSpawnerIntervalTicks()) {
            ticksSinceLastHiveSpawn = 0L;
            com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner.scanAndSpawn(server);
        }

        ticksSinceLastDispatch++;
        if (ticksSinceLastDispatch >= REINFORCEMENT_DISPATCH_INTERVAL_TICKS) {
            ticksSinceLastDispatch = 0L;
            var t_reinforcement = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.convoy.ReinforcementDispatcher.scanAndDispatch(server);
            if (t_reinforcement != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/reinforcement", t_reinforcement);
            }
            var t_migration = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.convoy.MigrationDispatch.scanAndDispatch(server);
            if (t_migration != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/migration", t_migration);
            }
            var t_raid_dispatch = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.convoy.RaidDispatch.scanAndDispatch(server);
            if (t_raid_dispatch != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/raid_dispatch", t_raid_dispatch);
            }
            // Build-free invasions: each hive checks once a minute (staggered); a party on its way lands when it can.
            com.alien.common.gameplay.hive.war.InvasionDispatch.tick(server);
            com.alien.common.gameplay.hive.empress.EmpressEmergenceTask.scanAndStart(server);
            // Corridor membership before influence: influence derives from the empressId the network sets, so the
            // reverse order would leave a severed lineage buffed for one more pass.
            var t_empress_network = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.empress.EmpressNetworkSync.syncAll(server);
            if (t_empress_network != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/empress_network", t_empress_network);
            }
            // Re-assert the router's memory-only empress-influence set (reconciled, so it survives restarts).
            var t_empress_influence = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.empress.EmpressInfluenceSync.syncAll(server);
            if (t_empress_influence != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/empress_influence", t_empress_influence);
            }
        }

        if (server.overworld().getGameTime() % Math.max(1L, config.contestTickWindow()) == 0L) {
            var t_war_scan = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem.scanAndApply(server);
            if (t_war_scan != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/war_scan", t_war_scan);
            }
            // Open wars resolve on the same cadence, off the registry, so a war nobody is near still reaches a victor.
            var t_war_tick = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem.tickWars(server);
            if (t_war_tick != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/war_tick", t_war_tick);
            }
        }

        ticksSinceLastScan++;
        if (ticksSinceLastScan >= config.lineageScanIntervalTicks()) {
            ticksSinceLastScan = 0L;
            var t_pressure_decay = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.growth.PopulationPressureDecayTask.scanAll(server);
            if (t_pressure_decay != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/pressure_decay", t_pressure_decay);
            }
            // Full lifecycle dispatch (dormancy, contests, lineage death) plus variant-mismatch invariants.
            var t_lineage_invariant = com.alien.common.gameplay.hive.diag.DiagProfiler.isRunning() ? System.nanoTime() : 0L;
            com.alien.common.gameplay.hive.faction.LineageInvariantTask.scanAllWithLifecycle(server);
            if (t_lineage_invariant != 0L) {
                com.alien.common.gameplay.hive.diag.DiagProfiler.record("registry/lineage_invariant", t_lineage_invariant);
            }
        }
    }

    /**
     * Rebuilds a lineage faction whose data was lost but whose locations are still registered: the locations are added
     * back to it (otherwise the new lineage would save with none and the hives would be gone after a restart). The
     * strain is read from the members' strain factions, NORMAL if none can be found.
     */
    private void recreateLineage(ResourceLocation lineageId) {
        var lineageFaction = Alien.MOD.factions()
            .getOrCreate(
                lineageId,
                com.alien.common.registry.init.AlienFactionDataTypes.LINEAGE
            );
        var lineageData = lineageFaction.data();
        if (lineageData == null) {
            return;
        }
        var locations = new ArrayList<HiveLocation>();
        for (var locationId : byLineage.getOrDefault(lineageId, Set.of())) {
            var location = byId.get(locationId);
            if (location != null) {
                locations.add(location);
            }
        }
        var variant = inferVariant(locations);
        var variantFaction = com.alien.common.gameplay.hive.faction.VariantFactionRegistry.getOrCreate(variant);
        com.alien.common.gameplay.hive.faction.FactionAesthetics.applyDefaults(
            lineageFaction,
            variant,
            com.alien.common.gameplay.hive.faction.FactionAesthetics.Tier.LINEAGE
        );
        lineageData.setFactionId(lineageId);
        lineageData.setVariant(variant);
        lineageData.setParentVariantFactionId(variantFaction.id());
        if (lineageData.lineageNumber() < 0) {
            var variantData = variantFaction.data();
            lineageData.setLineageNumber(variantData != null ? variantData.allocateLineageNumber() : 0L);
        }
        lineageFaction.setName(
            com.alien.common.gameplay.hive.faction.FactionNaming.forLineage(variant, lineageData.lineageNumber())
        );
        for (var location : locations) {
            lineageData.setDimension(location.dimension());
            lineageData.addLocation(location);
            HiveLocationFactionProvisioner.ensure(location, lineageData);
        }
    }

    /** The strain most of these locations' members belong to, NORMAL when none is recorded. */
    private static com.alien.common.model.alien.variant.AlienVariant inferVariant(java.util.List<HiveLocation> locations) {
        var counts = new java.util.EnumMap<com.alien.common.model.alien.variant.AlienVariant, Integer>(
            com.alien.common.model.alien.variant.AlienVariant.class
        );
        for (var location : locations) {
            var locationFaction = Alien.MOD.factions().get(location.id().value());
            if (locationFaction == null) {
                continue;
            }
            for (var member : locationFaction.membership().getMembers()) {
                if (!(member instanceof com.blib.api.common.faction.v1.FactionMember.Entity entityMember)) {
                    continue;
                }
                for (var factionId : Alien.MOD.factions().getFactionIds(entityMember.uuid())) {
                    var variant = com.alien.common.gameplay.hive.id.VariantIds.variantOf(factionId);
                    if (variant != null) {
                        counts.merge(variant, 1, Integer::sum);
                    }
                }
            }
        }
        var best = com.alien.common.model.alien.variant.AlienVariant.NORMAL;
        var bestCount = 0;
        for (var entry : counts.entrySet()) {
            if (entry.getValue() > bestCount) {
                best = entry.getKey();
                bestCount = entry.getValue();
            }
        }
        return best;
    }

    /**
     * Cross-tier sanity check; logs rather than crashes. Unregisters locations whose lineage faction is gone (or
     * recreates the faction when they still have substance), deletes orphan location factions, and repairs {@code
     * byChunk} and spatial-bucket drift.
     */
    public void validate() {
        var orphanLineages = new HashSet<ResourceLocation>();

        for (var entry : byLineage.entrySet()) {
            var lineageId = entry.getKey();
            if (!Alien.MOD.factions().exists(lineageId)) {
                orphanLineages.add(lineageId);
            }
        }

        for (var lineageId : orphanLineages) {
            // Repair first, delete last: a crash can roll the faction store and location store back to different
            // moments. If any location still has structure or claims, the missing lineage faction is recreated; only
            // true husks are removed.
            boolean substance = false;
            for (var orphan : byLineage.get(lineageId)) {
                var orphanLocation = byId.get(orphan);
                if (
                    orphanLocation != null
                        && (!orphanLocation.structurePieceByChunk().isEmpty() || !orphanLocation.claimedChunks().isEmpty())
                ) {
                    substance = true;
                    break;
                }
            }
            if (substance) {
                Alien.LOGGER.warn(
                    "HiveLocationRegistry.validate: lineage {} missing but its locations still have substance - recreating the lineage faction.",
                    lineageId
                );
                recreateLineage(lineageId);
                continue;
            }
            Alien.LOGGER.warn(
                "HiveLocationRegistry.validate: lineage {} has {} orphaned husk locations; cleaning up.",
                lineageId,
                byLineage.get(lineageId).size()
            );
            for (var orphan : Set.copyOf(byLineage.get(lineageId))) {
                unregister(orphan);
            }
        }

        // While any lineage sleeps (its data couldn't be read) nothing is deleted; a real orphan waits until all can be
        // read.
        var lineageAsleep = sleepingLineage();
        if (lineageAsleep != null) {
            Alien.LOGGER.error(
                "HiveLocationRegistry: lineage {} could not be read and is asleep - no hive faction will be deleted as an orphan until it reads again.",
                lineageAsleep
            );
        }

        var orphanLocationFactions = 0;
        for (var factionId : new java.util.ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (lineageAsleep != null || !HiveLocationIds.isHiveLocationId(factionId)) {
                continue;
            }
            if (byId.containsKey(HiveLocationId.of(factionId))) {
                continue;
            }
            Alien.LOGGER.warn(
                "HiveLocationRegistry.validate: deleting orphan location faction {} (no backing HiveLocation)",
                factionId
            );
            Alien.MOD.factions().remove(factionId);
            orphanLocationFactions++;
        }
        if (orphanLocationFactions > 0) {
            Alien.LOGGER.warn(
                "HiveLocationRegistry.validate: pruned {} orphan location factions",
                orphanLocationFactions
            );
        }

        var chunkRepairs = 0;
        var spatialRepairs = 0;

        for (var location : byId.values()) {
            var lineageFaction = Alien.MOD.factions().get(location.lineageFactionId());
            if (lineageFaction != null && lineageFaction.data() instanceof LineageFactionData lineageData) {
                HiveLocationFactionProvisioner.ensure(location, lineageData);
            }

            var byChunkForDim = byChunk.get(location.dimension());
            for (var chunk : location.claimedChunks()) {
                if (byChunkForDim == null || !location.id().equals(byChunkForDim.get(chunk))) {
                    if (byChunkForDim == null) {
                        byChunkForDim = byChunk.computeIfAbsent(location.dimension(), $ -> new HashMap<>());
                    }
                    byChunkForDim.put(chunk, location.id());
                    chunkRepairs++;
                }
            }

            var dimBuckets = byCenterDim.get(location.dimension());
            var bucketX = bucketCoord(location.centerPos().getX() >> 4);
            var bucketZ = bucketCoord(location.centerPos().getZ() >> 4);
            var key = bucketKey(bucketX, bucketZ);
            var bucket = dimBuckets == null ? null : dimBuckets.get(key);

            if (bucket == null || !bucket.contains(location.id())) {
                addToSpatialIndex(location);
                spatialRepairs++;
            }
        }

        if (chunkRepairs > 0 || spatialRepairs > 0) {
            Alien.LOGGER.warn(
                "HiveLocationRegistry.validate: repaired {} byChunk entries and {} byCenterDim entries.",
                chunkRepairs,
                spatialRepairs
            );
        }

        Alien.LOGGER.info(
            "HiveLocationRegistry.validate: {} locations across {} lineages OK.",
            byId.size(),
            byLineage.size()
        );
    }

    public void clear() {
        for (var location : byId.values()) {
            location.onUnregistered();
        }
        byFounder = null;
        byId.clear();
        byLineage.clear();
        byChunk.clear();
        byCenterDim.clear();
        ticksSinceLastScan = 0L;
        ticksSinceLastDispatch = 0L;
        ticksSinceLastHiveSpawn = 0L;
        hasRebuilt = false;
    }

    public int locationCount() {
        return byId.size();
    }

    public int lineageCount() {
        return byLineage.size();
    }

    private void addToSpatialIndex(HiveLocation location) {
        var bucketX = bucketCoord(location.centerPos().getX() >> 4);
        var bucketZ = bucketCoord(location.centerPos().getZ() >> 4);
        var key = bucketKey(bucketX, bucketZ);

        byCenterDim
            .computeIfAbsent(location.dimension(), $ -> new HashMap<>())
            .computeIfAbsent(key, $ -> new LinkedHashSet<>())
            .add(location.id());
    }

    private void removeFromSpatialIndex(HiveLocation location) {
        var dimBuckets = byCenterDim.get(location.dimension());
        if (dimBuckets == null) {
            return;
        }

        var bucketX = bucketCoord(location.centerPos().getX() >> 4);
        var bucketZ = bucketCoord(location.centerPos().getZ() >> 4);
        var key = bucketKey(bucketX, bucketZ);

        var bucket = dimBuckets.get(key);
        if (bucket == null) {
            return;
        }

        bucket.remove(location.id());
        if (bucket.isEmpty()) {
            dimBuckets.remove(key);
        }
        if (dimBuckets.isEmpty()) {
            byCenterDim.remove(location.dimension());
        }
    }

    private static int bucketCoord(int chunkCoord) {
        return Math.floorDiv(chunkCoord, SPATIAL_BUCKET_CHUNKS);
    }

    private static long bucketKey(int x, int z) {
        return (((long) x) << 32) | (z & 0xFFFFFFFFL);
    }
}
