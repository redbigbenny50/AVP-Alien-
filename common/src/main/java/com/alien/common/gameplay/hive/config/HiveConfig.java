package com.alien.common.gameplay.hive.config;

/**
 * Tunables for the hive system, as one record. Defaults come from {@link #defaults()}; {@link HiveConfigFile} loads and
 * saves the per-instance values.
 */
public record HiveConfig(
    // ---------- § 1 Faction lifecycle ----------
    long protoHiveStageInterval,

    // ---------- § 2 Locations ----------
    long settlementTicks,
    long locationMaxNoContactTicks,
    long locationBootstrapGraceTicks,
    int bossBarDisplayRadiusBlocks,
    long angryGraceTicks,
    long contestTickWindow,
    int minimumHiveLocationDistanceChunks,
    int initialHiveLocationClaimRadiusChunks,

    // ---------- § 3 Reserves ----------
    long shedGraceTicks,
    long minLineageAgeForShedding,

    // ---------- § 4 Convoys (common) ----------
    double convoySpeedBlocksPerSecond,
    int arrivalRadiusBlocks,
    int manifestDistanceBlocks,
    int convoyInterceptRadiusBlocks,
    double reinforcementSpeedMultiplier,
    double migrationSpeedMultiplier,
    double raidSpeedMultiplier,

    // ---------- § 5 Reinforcement convoys ----------
    long reinforcementSourceCooldownTicks,
    int reinforcementMinSize,
    int reinforcementMaxSize,

    // ---------- § 6 Migration convoys ----------
    long resettleGraceTicks,
    long migrationBiomassDecayTicks,
    int migrationTerritoryFloorChunks,
    long migrationRallyTicks,
    int migrationBiomassPayloadCap,

    // ---------- § 7 Raid convoys ----------
    int raidThresholdKills,
    long raidAggroWindowTicks,
    int raidMinLocationSizeChunks,
    long perSourceRaidCooldownTicks,
    long raidExpiryTicks,
    int baseRaidSize,
    double raidSizePerClaimedChunk,
    int raidEngageRadiusBlocks,
    int raidFrenzyExtraMemberCap,
    long raidLossDeathWindowTicks,
    int raidLossDeathThreshold,
    long raidLossDownGraceTicks,
    long raidLossAftermathTicks,

    // ---------- § 8 Leadership ----------
    long empressMoltDurationTicks,
    int maxDaughterHivesPerLocation,
    int queenPromotionJellyCost,
    long queenPromotionMoltTicks,
    long localLeaderPickCadenceTicks,
    int empressCandidateMinMembers,
    long empressCrowningCooldownTicks,
    int empressCapPercent,
    int empressRescuesPerHive,
    int empressRescueBudget,
    long firewallCooldownTicks,
    long firewallStabilityScanIntervalTicks,
    int firewallJellyFloor,
    int firewallCrowningJellyCost,
    int minRoyalJellyCap,

    // ---------- § 9 Lineage spread ----------
    int maxLineageSpreadChunks,

    /**
     * How far a brand-new lineage must be founded from any existing hive, in chunks; 0 (the default) disables it. Each
     * lineage is bounded but their number is not, so this lets a server owner spread networks out. Spacing rather than
     * a count cap, so queens travel further instead of silently refusing to found.
     */
    int minLineageSpacingChunks,
    long lineageSpreadCooldownTicks,
    int maxLocationsPerLineage,
    int maxLocationsUnderEmpress,
    int minimumPopulationForHiveSpread,
    int abstractSpreadMinFounderGroupSize,
    int abstractSpreadMaxFounderGroupSize,
    long foragerJoinTicks,

    // ---------- § 10 Growth ----------
    long claimActivityWindowTicks,
    long perLocationClaimCooldownTicks,
    long lineageScanIntervalTicks,
    int maxChunksPerLocation,
    int maxTerritoryRadiusChunks,
    int maxChunksPerLineage,
    int maxClaimsPerScan,
    long resinFullDensityTicks,
    int maxPassiveClaimsPerUnloadedScan,

    // ---------- § 11 Biomass ----------
    int baseChunkCost,
    int ovipositorCreationBiomassCost,
    int resinSpreadBiomassCost,
    double growthFactor,
    double baseUnloadedBiomassPerChunkPerSec,

    /**
     * A flat biomass income every unloaded hive earns on top of the per-chunk rate, to give young hives a boost. A
     * floor rather than a bigger per-chunk rate, because per-chunk income compounds and would make big unwatched hives
     * grow fastest.
     */
    double unloadedBiomassFlatPerSec,
    double unloadedEmpressBonusPerSec,
    double loadedBiomassPerLoadedXenomorphPerSec,
    int loadedBiomassPerNonAlienKill,
    int loadedBiomassPerResinBlockPlaced,
    double loadedBiomassPerOvomorphPerSec,
    double loadedBiomassEmpressPresentBonusPerSec,
    double loadedBiomassIdleBonusPerSec,
    int biomassAccumulationCapMultiplier,

    // ---------- § 12 Persistence and performance ----------
    int biomassDirtyThreshold,
    long lastGrowthTickDirtyThreshold,
    int slowPathLocationUpdatesPerTick,
    int passiveClaimCatchUpWindowCap,

    // ---------- § 13 Population, spawning + jelly economy ----------
    int populationPerChunk,
    /**
     * One threshold, both directions: a location may claim a new chunk only while its adult population is at least
     * {@code claimedChunks x populationPerChunk x this}, and {@code PopulationPressureDecayTask} shaves territory while
     * it is below. At 0.5 a 9-chunk core needs 36 adults. Growth tests {@code >=} and decay {@code <}, so they never
     * both apply.
     */
    double minimumPopulationRatioForClaiming,
    int hiveSpawnerMinimumLoadedXenomorphs,
    boolean reserveSpawnsCanIgnoreResin,
    long hiveSpawnerIntervalTicks,
    int hiveSpawnerMaxSpawnAttemptsPerLocation,
    int hiveSpawnerMaxSpawnsPerLocation,
    int combatRespiteKillThreshold,
    long combatRespiteMinTicks,
    long combatRespiteMaxTicks,
    long royalJellyTicksPerProduction,
    long scourgeJellyTicksPerQueenProduction,
    long scourgeJellyTicksPerHarbingerProduction,

    /**
     * Hives stop repairing their own structure, so player builds inside a hive survive. This turns off both halves of
     * upkeep: re-stamping damaged blocks and clearing authored air cells, so a corridor can be walled off for good.
     * Hives still carve new rooms, spread resin and claim ground.
     */
    boolean noMaintenance,

    // ---------- § 14 Queen lifecycle ----------
    boolean queenFrontEndPhasesEnabled,

    /**
     * A queen founds where she is standing instead of locating an anchor and digging, in ordinary play. Not the same as
     * {@code buildFreeQueenFoundsWherePlaced}, which only works in build-free mode and forces daughter slots to 0; this
     * must never feed {@code BuildFreeMode.daughterSlots}. Also waives SpreadZoneCheck's depth rule so surface hives
     * are allowed; territory spacing still applies.
     */
    boolean queenFoundsWhereStanding,

    // ---------- § 15 Parties ----------
    int surfacePartyBaseSize,
    double surfacePartySizePerClaimedChunk,
    int surfacePartyMaxSize,
    double surfacePartyVentDropChance,
    int surfacePartyMaxVentsPerClaim,

    /**
     * Minimum Manhattan gap, in chunks, between chunks holding surface vents; 0 disables it. The default 1 gives a
     * checkerboard (diagonal neighbours allowed, orthogonal refused). surfacePartyMaxVentsPerClaim separately caps
     * vents within one chunk.
     */
    int surfacePartyVentChunkGap,
    int surfacePartySurfaceBandBlocks,
    int biomassHuntingPartyBaseSize,
    double biomassHuntingPartySizePerClaimedChunk,
    int biomassHuntingPartyMaxSize,
    int hostHuntPartyBaseSize,
    double hostHuntPartySizePerClaimedChunk,
    int hostHuntPartyMaxSize,
    int hostHuntPartyDurationTicks,
    int biomassHuntingPartyBonusSpitterCount,
    long biomassHuntingPartyDurationTicks,
    int attackPartyBaseSize,
    double attackPartySizePerClaimedChunk,
    int attackPartyMaxSize,
    long attackPartyCooldownTicks,
    long attackPartyWave1DelayTicks,
    long attackIntrusionDwellTicks,
    long attackPartyDurationTicks,

    // ---------- § 16 Build-free mode ----------
    /**
     * Master switch for build-free mode; every {@code buildFree*} field below is inert while this is false. A hive that
     * claims, spreads resin, lays eggs and fights but never carves or stamps a structure, for maps where the space is
     * already built. It changes gates, not systems: mostly the structure planner never runs, and things keyed off a
     * chamber use the slab instead.
     */
    boolean buildFreeModeEnabled,

    /** Territory half-width in chunks. Default 9, so 19x19, the same footprint as {@code maxTerritoryRadiusChunks}. */
    int buildFreeTerritoryRadiusChunks,

    /** Territory half-width for an empress-influenced hive. Default 11, so 23x23. */
    int buildFreeEmpressTerritoryRadiusChunks,

    /**
     * Half the slab band: the hive extends this far above and below the queen (default 24, a 48-block band). A normal
     * hive's slab runs only upward from her Y, which would leave every floor below her outside the hive in a prebuilt
     * base.
     */
    int buildFreeSlabHalfHeight,

    /**
     * Ambient loaded-xenomorph ceiling per hive while build-free mode is on (default 40), replacing
     * {@code hiveSpawnerMinimumLoadedXenomorphs} (a maximum despite its name). Parties, raids and vent defenders spawn
     * on top.
     */
    int buildFreeActiveXenomorphs,

    /**
     * Lifetime daughter queens (clamped 0..4). Forced to 0 when {@link #buildFreeQueenFoundsWherePlaced} is true: a
     * daughter can neither found inside her mother's claim nor dig, so she would wander until killed.
     */
    int buildFreeDaughterSlots,

    /**
     * The queen founds where she is placed instead of locating an anchor and digging to it. Leave false for an open
     * world, where she still travels and settles on her own, just without carving.
     */
    boolean buildFreeQueenFoundsWherePlaced,

    /** Raids at all. */
    boolean buildFreeRaidsEnabled,

    /**
     * The three surface parties, separately. A prebuilt interior has no real surface (the heightmap reports the roof),
     * so indoor maps want all three off.
     */
    boolean buildFreeSurfacePartiesEnabled,

    boolean buildFreeHostSurfacePartiesEnabled,

    boolean buildFreeBiomassSurfacePartiesEnabled,

    /** Eggs ringing the queen herself. Default 10, max 30. */
    int buildFreeQueenEggClusterSize,

    /** Whether egg clusters are also seeded out in the territory, away from her. */
    boolean buildFreeAdditionalEggClusters,

    /** Eggs per outlying cluster. Default 6, max 6. */
    int buildFreeEggClusterSize,

    /** How many outlying egg clusters. Default 4, max 8. */
    int buildFreeEggClusterAmount,

    /**
     * Jelly vat clusters scattered through the territory, 6 vats each. Default/max 6. Not decoration: with no vault
     * chamber these are the only vats, which irradiated conversion needs; they double as the mode's loot.
     */
    int buildFreeJellyClusterAmount,

    /** Scourge vat clusters. Default/max 1. */
    int buildFreeScourgeClusterAmount,

    /** Biomass an invading hive pays per beachhead chunk it takes in a rival's territory (InvasionDispatch). */
    int buildFreeInvasionClaimBiomassCost,

    /** Furthest an invasion may reach, in chunks between the two hive centres (Chebyshev). Default 19. */
    int buildFreeInvasionReachChunks,

    /**
     * How many beachhead chunks one invader may hold inside a rival's territory. Default 2, clamped 0..6; 0 disables
     * invasion entirely.
     */
    int buildFreeInvasionBeachheadChunks,

    /** Radius around the queen within which an intruder provokes the harbinger. */
    int buildFreeHarbingerRevealRadius,

    /**
     * Build-free only. Height of one vent storey, in blocks: the slab band is split into storeys and the per-chunk
     * limits below apply to each separately, so floors stagger. Drone vents in a build-free claim are not counted by
     * {@code VentSensors}, so these four fields are their only cap.
     */
    int buildFreeVentVerticalGap,

    /** Build-free only. Max vents in one chunk, per storey. */
    int buildFreeVentsPerChunkPerTier,

    /** Build-free only. Gap in chunks between chunks that contain vents, per storey; 0 lets them touch. */
    int buildFreeVentChunkGap,

    /**
     * Build-free only. Hard ceiling on a hive's drone-made vents; the spacing rules alone would allow ~300 over a 19x19
     * territory.
     */
    int buildFreeVentMaxPerHive,
    // Party size ceilings while an empress rules the lineage. 0 = the normal ceiling raised by empressCapPercent, as
    // before these existed. Added last so saved files and the defaults keep their order.
    int surfacePartyMaxSizeEmpress,
    int biomassHuntingPartyMaxSizeEmpress,
    int hostHuntPartyMaxSizeEmpress,
    int attackPartyMaxSizeEmpress
) {

    private static final int TICKS_PER_SECOND = 20;

    private static final long TICKS_PER_MINECRAFT_DAY = 24000L;

    private static final long TICKS_PER_MINUTE = 60L * TICKS_PER_SECOND;

    // No TICKS_PER_HOUR on purpose: one existed as a real-time hour and was misused as a game day (72 days off). Use
    // TICKS_PER_MINECRAFT_DAY for game days and TICKS_PER_MINUTE for real time.

    /**
     * Catches a shuffled argument list, which the compiler cannot: this record takes 154 positional arguments, mostly
     * {@code int}, and three empress values once shipped in the wrong order. These are impossibility checks, far
     * outside any sane tuning, and they log rather than throw so a bad default never stops the game booting.
     */
    private static void assertDefaultsSane(HiveConfig config) {
        if (config.empressCapPercent() < 100) {
            com.alien.Alien.LOGGER.error(
                "Hive config: empressCapPercent is {} - it RAISES ceilings, so it can never be below 100."
                    + " The defaults list is out of order with the record.",
                config.empressCapPercent()
            );
        }
        if (config.minimumHiveLocationDistanceChunks() <= 0 || config.maxTerritoryRadiusChunks() <= 0) {
            com.alien.Alien.LOGGER.error(
                "Hive config: hive spacing/{}territory radius came out non-positive ({} / {}) - defaults are"
                    + " misaligned, and hives will be able to found on top of each other.",
                "",
                config.minimumHiveLocationDistanceChunks(),
                config.maxTerritoryRadiusChunks()
            );
        }
    }

    public static HiveConfig defaults() {
        var built = buildDefaults();
        assertDefaultsSane(built);
        return built;
    }

    private static HiveConfig buildDefaults() {
        return new HiveConfig(
            // § 1 Faction lifecycle
            5L * TICKS_PER_MINUTE, // protoHiveStageInterval: 5 min between drone→warrior→praetorian→queen advances

            // § 2 Locations
            10L * TICKS_PER_SECOND, // settlementTicks: 10s
            14L * TICKS_PER_MINECRAFT_DAY, // locationMaxNoContactTicks: LocationDormancyTask rule 3
            // Accrues only while a claimed chunk is loaded and no member is in the claim; resets when any member is
            // home. Generous because a false positive deletes a real hive; it only catches a claim held open with
            // nobody in it.
            30L * TICKS_PER_MINUTE, // locationBootstrapGraceTicks: protect newborn locations for 30 min
            96, // bossBarDisplayRadiusBlocks
            60L * TICKS_PER_SECOND, // angryGraceTicks: 60s
            60L * TICKS_PER_SECOND, // contestTickWindow: 60s
            17, // minimumHiveLocationDistanceChunks: 17 so two hive centres are >=17 chunks apart, guaranteeing a
            // full 16-chunk gap between them (16 would leave centers 16 apart = a <16 edge-to-edge gap).
            1, // initialHiveLocationClaimRadiusChunks: 3x3

            // § 3 Reserves
            5L * TICKS_PER_MINUTE, // shedGraceTicks: 5 min
            30L * TICKS_PER_MINUTE, // minLineageAgeForShedding: 30 min

            // § 4 Convoys (common)
            10.0, // convoySpeedBlocksPerSecond
            16, // arrivalRadiusBlocks
            80, // manifestDistanceBlocks
            32, // convoyInterceptRadiusBlocks
            1.0, // reinforcementSpeedMultiplier
            0.7, // migrationSpeedMultiplier
            1.5, // raidSpeedMultiplier

            // § 5 Reinforcement convoys
            5L * TICKS_PER_MINUTE, // reinforcementSourceCooldownTicks
            4, // reinforcementMinSize
            10, // reinforcementMaxSize

            // § 6 Migration convoys
            5L * TICKS_PER_MINUTE, // resettleGraceTicks
            30L * TICKS_PER_MINUTE, // migrationBiomassDecayTicks
            2, // migrationTerritoryFloorChunks
            30L * TICKS_PER_SECOND, // migrationRallyTicks
            500, // migrationBiomassPayloadCap

            // § 7 Raid convoys
            5, // raidThresholdKills
            10L * TICKS_PER_MINUTE, // raidAggroWindowTicks
            8, // raidMinLocationSizeChunks
            5L * TICKS_PER_MINECRAFT_DAY, // perSourceRaidCooldownTicks (5 MC days - a raid is a campaign, not a habit)
            30L * TICKS_PER_MINUTE, // raidExpiryTicks
            4, // baseRaidSize
            0.25, // raidSizePerClaimedChunk
            32, // raidEngageRadiusBlocks
            6, // raidFrenzyExtraMemberCap: max extra members that can frenzy-join an in-progress raid
            30L * TICKS_PER_SECOND, // raidLossDeathWindowTicks: window for counting repeated target deaths
            3, // raidLossDeathThreshold: target deaths within the window that confirm a raid loss
            60L * TICKS_PER_SECOND, // raidLossDownGraceTicks: how long the target stays down before loss is confirmed
            5L * TICKS_PER_MINUTE, // raidLossAftermathTicks: aftermath duration after a raid loss is confirmed

            // § 8 Leadership
            30L * TICKS_PER_SECOND, // empressMoltDurationTicks
            2, // maxDaughterHivesPerLocation: two daughters per hive, ever.
               // With the 8-hive lineage cap this converges exactly on maxLocationsPerLineage (1 -> 3 -> 7 -> 8).
            50, // queenPromotionJellyCost: jelly to raise a praetorian (else a crusher)
            // into a founding queen. Deliberately not tied to firewallCrowningJellyCost (100); the vats back this
            // spend.
            30L * TICKS_PER_SECOND, // queenPromotionMoltTicks: same window as the empress molt
            5L * TICKS_PER_SECOND, // localLeaderPickCadenceTicks (100 ticks)
            0, // empressCandidateMinMembers: population floor for empress
               // eligibility; 0 = off. The design gate is hive count (4+ locations), and member count is a ranking
               // factor (see EmpressCandidatePicker). The old 250 equalled HiveBalanceTask.MEMBER_CAP, so no empress
               // ever emerged.
            5L * TICKS_PER_MINECRAFT_DAY, // empressCrowningCooldownTicks: after an empress dies,
            // her lineage cannot crown another for 5 MC days, giving players breathing room. The next three are all
            // int: keep them in record order (capPercent, rescuesPerHive, rescueBudget).
            150, // empressCapPercent: one blanket percentage on every ceiling
            // an empress raises: working population, all four party sizes and every per-caste purchase cap. The
            // harbinger is capped per raid chamber instead (she grants a second chamber). Values below 100 are clamped
            // in EmpressCaps.
            2, // empressRescuesPerHive: refills of ONE hive's firewall fund
               // before writing it off; die a third time and the hive dies like any other.
            6, // empressRescueBudget: network-wide transfer cap per empress,
               // keyed on her empressId, so she cannot rescue everywhere forever. A fresh empress gets a fresh budget.
            7L * TICKS_PER_MINECRAFT_DAY, // firewallCooldownTicks: 7 MC days of accrued stability to refill the fund
            5L * TICKS_PER_MINUTE, // firewallStabilityScanIntervalTicks: cadence for both the stability check and the
            // biomass income-rate sample
            50, // firewallJellyFloor: jelly reserve floor for the "has jelly reserves" stability condition
            100, // firewallCrowningJellyCost: jelly cost paid when a queen is crowned via QueenlessMaturationTask
            128, // minRoyalJellyCap: floor under the royal jelly ceiling
            // (otherwise the claimed chunk count), so small hives can still bank the 100-jelly royal costs. Keep it
            // above the largest royal-jelly cost in the game.

            // § 9 Lineage spread
            32, // maxLineageSpreadChunks
            // Off by default; a useful starting value is 48 (768 blocks), well clear of one lineage's 19x19 footprint.
            0, // minLineageSpacingChunks
            30L * TICKS_PER_MINUTE, // lineageSpreadCooldownTicks
            8, // maxLocationsPerLineage: a lineage can have at most 8 member hives
            8, // maxLocationsUnderEmpress: up to 8 hives, her origin included,
               // matched to maxLocationsPerLineage so an empress (emerging at 4 hives) never stops lineage growth short
               // of the cap.
            70, // minimumPopulationForHiveSpread: shared with
                // AbstractSpreadAttempt, so it governs the abstract spread path too, not just the visible promotion.
            4, // abstractSpreadMinFounderGroupSize
            10, // abstractSpreadMaxFounderGroupSize
            30L * TICKS_PER_SECOND, // foragerJoinTicks

            // § 10 Growth
            30L * TICKS_PER_SECOND, // claimActivityWindowTicks
            30L * TICKS_PER_SECOND, // perLocationClaimCooldownTicks
            5L * TICKS_PER_MINUTE, // lineageScanIntervalTicks
            256, // maxChunksPerLocation
            9, // maxTerritoryRadiusChunks: 3x3 core + 8 outward = 19x19
               // maxChunksPerLineage below is derived, not picked: locations * (2*radius+1)^2 plus headroom, at the
               // empress radius 8 * 23x23 = 4232. If either input changes, it must too.
            4500, // maxChunksPerLineage
            64, // maxClaimsPerScan (enough to complete a 7x7 ring boundary in one scan, so partial fills
            // align with ring boundaries instead of breaking mid-ring)
            1L * TICKS_PER_MINECRAFT_DAY, // resinFullDensityTicks: 1 MC day
            1, // maxPassiveClaimsPerUnloadedScan

            // § 11 Biomass
            25, // baseChunkCost
            100, // ovipositorCreationBiomassCost
            5, // resinSpreadBiomassCost
            0.05, // growthFactor
            // Per-chunk income stays low because it compounds on long-running servers (more resin, block entities and
            // scheduled ticks); the flat rate below keeps young hives viable.
            0.3, // baseUnloadedBiomassPerChunkPerSec
            6.0, // unloadedBiomassFlatPerSec: a 9-chunk hive banks
                 // ~8.7/s
            1.0, // unloadedEmpressBonusPerSec
            1.0, // loadedBiomassPerLoadedXenomorphPerSec
            25, // loadedBiomassPerNonAlienKill
            5, // loadedBiomassPerResinBlockPlaced
            0.5, // loadedBiomassPerOvomorphPerSec
            5.0, // loadedBiomassEmpressPresentBonusPerSec
            0.1, // loadedBiomassIdleBonusPerSec
            100, // biomassAccumulationCapMultiplier

            // § 12 Persistence and performance
            10, // biomassDirtyThreshold (±10)
            30L * TICKS_PER_MINUTE, // lastGrowthTickDirtyThreshold (30 min)
            4, // slowPathLocationUpdatesPerTick
            4, // passiveClaimCatchUpWindowCap

            // § 13 Population, spawning + jelly economy
            8, // populationPerChunk
            0.5, // minimumPopulationRatioForClaiming
            20, // hiveSpawnerMinimumLoadedXenomorphs
            true, // reserveSpawnsCanIgnoreResin: reserves can materialize without a resin floor
            TICKS_PER_SECOND, // hiveSpawnerIntervalTicks
            32, // hiveSpawnerMaxSpawnAttemptsPerLocation
            4, // hiveSpawnerMaxSpawnsPerLocation
            40, // combatRespiteKillThreshold: 2x hiveSpawnerMinimumLoadedXenomorphs default, intentionally not coupled
            10L * TICKS_PER_SECOND, // combatRespiteMinTicks
            TICKS_PER_MINUTE, // combatRespiteMaxTicks
            TICKS_PER_MINUTE, // royalJellyTicksPerProduction (1 game-min per queen)
            100L * TICKS_PER_MINUTE, // scourgeJellyTicksPerQueenProduction (100 game-min per queen)
            TICKS_PER_MINUTE, // scourgeJellyTicksPerHarbingerProduction (1 game-min per harbinger)

            false, // noMaintenance: hives repair their own structure as normal

            // § 14 Queen lifecycle
            true, // queenFrontEndPhasesEnabled: run developing->location->hibernation before founding
            false, // queenFoundsWhereStanding: ordinary-play "found where standing"; NOT the build-free flag

            // § 15 Parties
            2, // surfacePartyBaseSize
            0.15, // surfacePartySizePerClaimedChunk
            5, // surfacePartyMaxSize: hard ceiling - size scaled with claims unbounded (20+ on a big hive)
            0.35, // surfacePartyVentDropChance: rolled on dawn despawn;
            // vents gate the vent-dependent parties, so it must be high enough to seed one.
            3, // surfacePartyMaxVentsPerClaim: surface vents per chunk
            1, // surfacePartyVentChunkGap: 1 = checkerboard
            6, // surfacePartySurfaceBandBlocks: vertical margin around the terrain heightmap counted as "surface"
               // (also reused by biomass hunting party's vent-spawn-point lookup)
            2, // biomassHuntingPartyBaseSize
            0.15, // biomassHuntingPartySizePerClaimedChunk
            7, // biomassHuntingPartyMaxSize: hard ceiling (bonus spitters ride on top)
            2, // hostHuntPartyBaseSize
            0.1, // hostHuntPartySizePerClaimedChunk
            4, // hostHuntPartyMaxSize: drones sent to fetch hosts
            6000, // hostHuntPartyDurationTicks: 5 minutes to find a host, then give up and refund
            1, // biomassHuntingPartyBonusSpitterCount: extra spitters beyond the base budget, only if reserves allow
            10L * TICKS_PER_MINUTE, // biomassHuntingPartyDurationTicks: active duration before returning home via vent
            2, // attackPartyBaseSize
            0.15, // attackPartySizePerClaimedChunk
            8, // attackPartyMaxSize: hard ceiling - size scaled with claims unbounded (~20 on a big hive)
            3L * TICKS_PER_MINECRAFT_DAY, // attackPartyCooldownTicks: gap between wave 1 and wave 2 (3 MC days)
            1L * TICKS_PER_MINECRAFT_DAY, // attackPartyWave1DelayTicks: wave 1 fires ~1 MC day after the intrusion
            30L * TICKS_PER_SECOND, // attackIntrusionDwellTicks: in-claim-while-hostile dwell before a campaign arms
            10L * TICKS_PER_MINUTE, // attackPartyDurationTicks: active duration hunting the target before giving up

            // § 16 Build-free mode — every value below is inert until buildFreeModeEnabled is true
            false, // buildFreeModeEnabled
            9, // buildFreeTerritoryRadiusChunks: 19x19, same footprint as maxTerritoryRadiusChunks
            11, // buildFreeEmpressTerritoryRadiusChunks: 23x23
            24, // buildFreeSlabHalfHeight: 48-block band centred on the queen (normal hives are +16 up-only)
            40, // buildFreeActiveXenomorphs: replaces the 20 loaded cap, which is sparse across a whole building
            2, // buildFreeDaughterSlots: max 4; forced to 0 when the queen founds where placed
            false, // buildFreeQueenFoundsWherePlaced
            true, // buildFreeRaidsEnabled
            true, // buildFreeSurfacePartiesEnabled
            true, // buildFreeHostSurfacePartiesEnabled
            true, // buildFreeBiomassSurfacePartiesEnabled
            10, // buildFreeQueenEggClusterSize: max 30
            true, // buildFreeAdditionalEggClusters
            6, // buildFreeEggClusterSize: max 6
            4, // buildFreeEggClusterAmount: max 8
            6, // buildFreeJellyClusterAmount: 6 vats each
            1, // buildFreeScourgeClusterAmount
            50, // buildFreeInvasionClaimBiomassCost
            // Lets a rival reach across a 2-chunk gap between two 19x19 territories (centres ~18 chunks apart) without
            // striking from arbitrary range.
            19, // buildFreeInvasionReachChunks
            2, // buildFreeInvasionBeachheadChunks: 0 disables invasion, max 6
            16, // buildFreeHarbingerRevealRadius
            12, // buildFreeVentVerticalGap: four storeys in the default 48-block band
            3, // buildFreeVentsPerChunkPerTier
            1, // buildFreeVentChunkGap
            48, // buildFreeVentMaxPerHive
            0, // surfacePartyMaxSizeEmpress: 0 = surfacePartyMaxSize raised by empressCapPercent
            0, // biomassHuntingPartyMaxSizeEmpress: 0 = biomassHuntingPartyMaxSize raised by empressCapPercent
            0, // hostHuntPartyMaxSizeEmpress: 0 = hostHuntPartyMaxSize raised by empressCapPercent
            0 // attackPartyMaxSizeEmpress: 0 = attackPartyMaxSize raised by empressCapPercent
        );
    }
}
