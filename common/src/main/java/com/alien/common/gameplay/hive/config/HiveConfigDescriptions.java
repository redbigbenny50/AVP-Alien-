package com.alien.common.gameplay.hive.config;

import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Plain-language descriptions for hive config fields, written to the companion reference file and printed by
 * {@code /avp hive config get} (JSON has no comments). Every field currently has one; a field added later without a
 * description falls back to its humanised name.
 */
public final class HiveConfigDescriptions {

    private static final Map<String, String> DESCRIPTIONS = new LinkedHashMap<>();

    static {
        // ---------- Build-free (structureless) mode ----------
        put(
            "buildFreeModeEnabled",
            "THE MASTER SWITCH FOR STRUCTURELESS MODE - hives founded while this is true claim, spread resin, lay eggs and fight, but never dig or build. For adventure "
                + "maps and prebuilt bases. Each hive keeps the type it was founded as, so switching this only changes hives founded afterwards. The settings below apply to build-free hives."
        );
        put(
            "buildFreeQueenFoundsWherePlaced",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. true: the queen founds exactly where you put her - use this for a set piece. false: she still travels "
                + "and picks her own spot, she just never carves. NOTE: true forces daughter queens to 0, because a "
                + "daughter could neither found inside her mother's territory nor dig elsewhere."
        );
        put(
            "buildFreeTerritoryRadiusChunks",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How far the hive's territory reaches, in chunks from the queen. 9 gives a 19x19 area."
        );
        put(
            "buildFreeEmpressTerritoryRadiusChunks",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Same, for a hive under an empress. 11 gives 23x23."
        );
        put(
            "buildFreeSlabHalfHeight",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How far the hive reaches ABOVE and BELOW the queen, in blocks. 24 gives a 48-block band centred on her - "
                + "raise it for a tall building so upper and lower floors are inside the hive."
        );
        put(
            "buildFreeActiveXenomorphs",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How many xenomorphs wander the hive at rest. Raise it for a big building, lower it for a small one. "
                + "Fights spawn extra on top of this, so it is not a hard limit on what you will face. Max 60."
        );
        put(
            "buildFreeDaughterSlots",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How many daughter queens this hive may ever send out to found their own. 0 keeps it a single hive. "
                + "Max 4. Forced to 0 if the queen founds where placed."
        );
        put(
            "buildFreeRaidsEnabled",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Whether hives send raids at players who have angered them. Turn off for a map where you want the "
                + "aliens to stay where you put them."
        );
        put(
            "buildFreeSurfacePartiesEnabled",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Whether hives send scouting parties to the surface. Turn OFF for an indoor map - the game reads the "
                + "roof as the surface, so they will spend themselves on the skyline. NOTE: when this is off, the parties that leave through "
                + "surface vents are off too, because only scouting parties make those vents: host parties, biomass parties and "
                + "revenge attack parties."
        );
        put(
            "buildFreeHostSurfacePartiesEnabled",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Whether hives send parties out to capture hosts. Same advice: off for indoor maps. "
                + "Needs Surface Parties on: these parties leave through the surface vents that scouting parties make."
        );
        put(
            "buildFreeBiomassSurfacePartiesEnabled",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Whether hives send parties out to gather biomass. Same advice: off for indoor maps. "
                + "Needs Surface Parties on: these parties leave through the surface vents that scouting parties make."
        );
        put(
            "buildFreeQueenEggClusterSize",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Eggs laid in a ring around the queen herself. Max 30."
        );
        put(
            "buildFreeAdditionalEggClusters",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Whether extra egg clusters appear out in the territory as well as around the queen."
        );
        put(
            "buildFreeEggClusterSize",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Eggs in each of those outlying clusters. Max 6."
        );
        put(
            "buildFreeEggClusterAmount",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How many outlying egg clusters. Max 8."
        );
        put(
            "buildFreeJellyClusterAmount",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Clusters of royal jelly vats scattered through the territory - the hive's stores, and worth raiding. "
                + "6 vats per cluster. Max 9."
        );
        put(
            "buildFreeScourgeClusterAmount",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Clusters of scourge jelly vats. Max 1."
        );
        put(
            "buildFreeVentVerticalGap",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Height of one vent storey in blocks, counted up from the bottom of the hive band. The per-chunk vent limit applies to each "
                + "storey separately, so this is roughly one vent level per floor of a building."
        );
        put(
            "buildFreeVentsPerChunkPerTier",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How many vents may share one chunk at the same height."
        );
        put(
            "buildFreeVentChunkGap",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How many chunks must separate vent-bearing chunks. Higher means fewer, more spread out doors."
        );
        put(
            "buildFreeVentMaxPerHive",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Hard ceiling on vents per hive, whatever the spacing rules allow. Counts every vent the hive "
                + "owns, including surface and invasion vents. Lower it if the walls look perforated."
        );
        put(
            "buildFreeInvasionClaimBiomassCost",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. Biomass an invading hive pays for each beachhead chunk it takes in a rival's territory."
        );
        put(
            "buildFreeInvasionReachChunks",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How far apart, in chunks between the two hive centres, a hive may invade. 19 lets two touching "
                + "territories reach each other even with a 2-chunk gap between them."
        );
        put(
            "buildFreeHarbingerRevealRadius",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How close, in blocks, an intruder must get to the queen before the harbinger appears to defend her."
        );

        // ---------- Commonly tuned general fields ----------
        put(
            "populationPerChunk",
            "How much population each claimed chunk supports. Raises or lowers the ceiling on every hive in the "
                + "world."
        );
        put(
            "minimumHiveLocationDistanceChunks",
            "Minimum distance between any two hives, in chunks - daughter hives of the same network as well as "
                + "rival ones. This is the main control on how densely hives pack into an area, and every hive "
                + "costs a server resin, block entities and ticks. Raise it to spread them out; see also "
                + "minLineageSpacingChunks, which governs the distance between separate hive NETWORKS."
        );
        put(
            "maxTerritoryRadiusChunks",
            "How far a normal (non structureless) hive's territory can reach from its centre."
        );
        put(
            "maxChunksPerLocation",
            "Hard cap on how many chunks one hive may own, whatever its radius allows."
        );
        put(
            "hiveSpawnerMinimumLoadedXenomorphs",
            "Despite the name this is a MAXIMUM: how many xenomorphs wander a normal hive at rest."
        );
        put(
            "royalJellyTicksPerProduction",
            "How long a queen takes to make one royal jelly, in ticks. 1200 is one in-game minute. Lower is faster."
        );
        put(
            "queenPromotionJellyCost",
            "Royal jelly needed to raise a praetorian into a new queen."
        );
        put(
            "raidExpiryTicks",
            "How long a raid waits for a target who has logged out before giving up."
        );
        put(
            "settlementTicks",
            "How long a queen must be undisturbed before she settles and founds a hive."
        );
        put(
            "minimumPopulationRatioForClaiming",
            "How full a hive must be before it claims more ground, and below which it starts losing ground."
        );
        put(
            "queenFrontEndPhasesEnabled",
            "LEAVE THIS TRUE. It is a development switch: false skips the queen's developing, travelling and sleeping "
                + "steps, so every queen founds a hive at once wherever she stands."
        );
        put(
            "queenFoundsWhereStanding",
            "Force queens to build a hive at their current location. true: a queen builds her hive exactly where "
                + "she is standing, above ground and all - she never travels or digs down to find a spot. false "
                + "(default): she wanders, digs down, and builds underground the normal way. Hives still cannot "
                + "overlap - a queen standing in another hive's territory is refused either way."
        );
        put(
            "buildFreeInvasionBeachheadChunks",
            "STRUCTURELESS HIVES ONLY - applies to hives founded in Structureless Mode. How many beachhead chunks one "
                + "invading hive may hold inside one rival's territory. 0 turns invasions off. Max 6. An invasion: a hive "
                + "sends up to 20 warriors, prowlers, spitters and runners at a rival of about its size (80% to 115% of "
                + "its members); the runners open a vent in the rival's border, which buys that chunk and starts a war. "
                + "A defender that wins takes the chunk back and may invade in return. 3 days between invasions of the "
                + "same pair, and none while either side is at war."
        );
        put(
            "protoHiveStageInterval",
            "How long (in ticks) a brand-new hive spends in each early growth stage before advancing to the "
                + "next. Higher = slower start."
        );
        put(
            "locationMaxNoContactTicks",
            "How long (in ticks) a queenless hive can sit loaded with none of its xenomorphs inside its "
                + "territory before it dies out. Only counts while part of the hive is loaded."
        );
        put(
            "locationBootstrapGraceTicks",
            "A protection window (in ticks) after a hive is founded during which it cannot lose ground or be "
                + "culled. Gives a new hive time to establish."
        );
        put(
            "bossBarDisplayRadiusBlocks",
            "How close (in blocks) you must be for a hive's health bar to appear on your screen."
        );
        put(
            "contestTickWindow",
            "How often (in ticks) hives check whether to start a war over contested ground, and how often open "
                + "wars are fought and settled. Contested chunks themselves are settled every Scan Time."
        );
        put(
            "initialHiveLocationClaimRadiusChunks",
            "How much ground a hive claims the moment it is founded, as a radius in chunks. 1 = a 3x3 of "
                + "chunks."
        );
        put(
            "shedGraceTicks",
            "Not in use: member shedding is switched off, so this setting currently does nothing. (Meant as: "
                + "how long a xenomorph may stay outside its territory before it is sent back to its hive's reserves.)"
        );
        put(
            "minLineageAgeForShedding",
            "Not in use: member shedding is switched off, so this setting currently does nothing. (Meant as: "
                + "how old a lineage must be before its members can be sent back to reserves at all.)"
        );
        put(
            "convoySpeedBlocksPerSecond",
            "How fast a convoy travels between hives, in blocks per second, while it is not loaded."
        );
        put(
            "arrivalRadiusBlocks",
            "How close (in blocks) a convoy must get to its destination to count as arrived."
        );
        put(
            "manifestDistanceBlocks",
            "How close (in blocks) a player must be for a convoy's members to be spawned as real entities "
                + "instead of travelling as numbers."
        );
        put(
            "convoyInterceptRadiusBlocks",
            "How close (in blocks) a player must get to a convoy to intercept it."
        );
        put(
            "reinforcementSourceCooldownTicks",
            "How long (in ticks) a hive must wait before it can send another batch of reinforcements."
        );
        put(
            "reinforcementMinSize",
            "The fewest xenomorphs a reinforcement convoy will carry."
        );
        put(
            "reinforcementMaxSize",
            "The most xenomorphs a reinforcement convoy will carry."
        );
        put(
            "migrationTerritoryFloorChunks",
            "A queenless hive under an empress that shrinks to this many chunks or fewer gives up and evacuates "
                + "to its nearest sister hive. Needs at least two hives in the empire."
        );
        put(
            "migrationRallyTicks",
            "How long (in ticks) a hive gathers its members before the evacuation actually departs."
        );
        put(
            "migrationBiomassPayloadCap",
            "The most biomass an evacuating hive can carry with it. Anything above this is lost."
        );
        put(
            "raidThresholdKills",
            "How many of a hive's members you must kill before it starts raiding you back."
        );
        put(
            "raidAggroWindowTicks",
            "The window (in ticks) those kills must happen inside to count toward a raid. Kill slowly enough "
                + "and the count fades."
        );
        put(
            "raidMinLocationSizeChunks",
            "How big a hive must be, in claimed chunks, before it is capable of raiding at all."
        );
        put(
            "perSourceRaidCooldownTicks",
            "How long (in ticks) a hive waits after sending a raid before it can send another."
        );
        put(
            "raidFrenzyExtraMemberCap",
            "The most extra members a hive can throw into a raid when it is worked up beyond its normal size."
        );
        put(
            "raidLossDeathWindowTicks",
            "The window (in ticks) over which raider deaths are counted toward the raid giving up."
        );
        put(
            "raidLossDeathThreshold",
            "How many raiders must die inside that window before the raid breaks off."
        );
        put(
            "raidLossDownGraceTicks",
            "How long (in ticks) a raid holds on after taking heavy losses before it actually retreats."
        );
        put(
            "raidLossAftermathTicks",
            "How long (in ticks) a hive stays shaken after losing a raid, before returning to normal."
        );
        put(
            "combatRespiteKillThreshold",
            "How many kills in a fight it takes before a hive backs off and gives you a breather."
        );
        put(
            "combatRespiteMinTicks",
            "The shortest breather (in ticks) a hive will give you after heavy fighting."
        );
        put(
            "combatRespiteMaxTicks",
            "The longest breather (in ticks) a hive will give you after heavy fighting."
        );
        put(
            "empressMoltDurationTicks",
            "How long (in ticks) a queen spends in her royal cocoon becoming an empress. She is helpless "
                + "while it runs."
        );
        put(
            "empressCandidateMinMembers",
            "How many members a hive needs before one of its royals can be considered for empress."
        );
        put(
            "empressCrowningCooldownTicks",
            "How long (in ticks) a lineage must wait after its empress dies or is exiled before it can crown "
                + "another."
        );
        put(
            "empressCapPercent",
            "How much an empress raises her lineage's population ceilings, as a percentage. 150 = ceilings "
                + "are half again as high while she lives. This can never be below 100, because an empress must "
                + "never LOWER a ceiling."
        );
        put(
            "empressRescuesPerHive",
            "How many times an empress will bail out any one queenless hive by handing it another hive's "
                + "replacement-queen fund."
        );
        put(
            "empressRescueBudget",
            "The total number of rescue transfers one empress can make across her whole network, ever."
        );
        put(
            "maxDaughterHivesPerLocation",
            "How many daughter hives a single hive is allowed to spawn off."
        );
        put(
            "queenPromotionMoltTicks",
            "How long (in ticks) a praetorian spends in its cocoon becoming a queen."
        );
        put(
            "firewallCooldownTicks",
            "How long (in ticks) a hive must stay stable (eggs, enough royal jelly, biomass income, room to grow) "
                + "before its fund for crowning a replacement queen refills."
        );
        put(
            "firewallJellyFloor",
            "The least royal jelly a hive must hold to count as stable while its replacement-queen fund refills."
        );
        put(
            "firewallCrowningJellyCost",
            "How much royal jelly a queenless hive spends to crown a replacement queen."
        );
        put(
            "minLineageSpacingChunks",
            "DEFAULT 0 = OFF. How far a brand-new hive NETWORK must be from any existing hive before a wandering "
                + "queen may found one, in chunks. Each network is already limited in size, but nothing limits "
                + "how MANY networks can exist, so on a long-running world they slowly accumulate and every one "
                + "costs the server resin, block entities and ticks. Raise this if hives are getting too dense - "
                + "48 (768 blocks) is a good starting point. A refused queen is not stuck: she simply keeps "
                + "wandering and founds somewhere further out. This does NOT affect an existing network "
                + "spreading its own daughter hives, so it can never stop a hive you already have from growing "
                + "or building. For the distance between individual hives, see minimumHiveLocationDistanceChunks."
        );
        put(
            "maxLineageSpreadChunks",
            "How far (in chunks) a lineage's hives may spread from each other before a new hive counts as a "
                + "separate bloodline."
        );
        put(
            "lineageSpreadCooldownTicks",
            "How long (in ticks) a hive waits between sending out daughter hives. A hive also always waits seven "
                + "days between one daughter and the next."
        );
        put(
            "maxLocationsPerLineage",
            "The most hives one lineage may have at once, with or without an empress."
        );
        put(
            "maxLocationsUnderEmpress",
            "The most hives one lineage may have at once while an empress is alive. It can only lower the "
                + "figure above, never raise it."
        );
        put(
            "minimumPopulationForHiveSpread",
            "How many members a hive needs before it can afford to send founders off to start another."
        );
        put(
            "abstractSpreadMinFounderGroupSize",
            "The fewest xenomorphs sent along to found a new hive."
        );
        put(
            "abstractSpreadMaxFounderGroupSize",
            "The most xenomorphs sent along to found a new hive."
        );
        put(
            "lineageScanIntervalTicks",
            "How often (in ticks) a lineage reviews its territory and decides where to expand."
        );
        put(
            "maxChunksPerLineage",
            "The most ground one lineage may hold in total, in chunks, across all its hives. Every claimed chunk "
                + "carries resin, block entities and scheduled ticks, so this is the main lever on how much a "
                + "server has to carry for one hive network. The default allows eight hives at full empress "
                + "territory (8 x 23x23 = 4232) with a little headroom - set it below that and hives stop "
                + "expanding before they reach their normal size."
        );
        put(
            "maxClaimsPerScan",
            "The most chunks a hive may claim in a single review. Lower = slower, steadier expansion."
        );
        put(
            "maxPassiveClaimsPerUnloadedScan",
            "The most chunks a hive may claim in one go while nobody is nearby to watch it happen."
        );
        put(
            "slowPathLocationUpdatesPerTick",
            "How many hives are brought up to date each tick on the background pass. Lower = gentler on the "
                + "server, slower catch-up."
        );
        put(
            "passiveClaimCatchUpWindowCap",
            "How many lineage scan windows (see Scan Time) of claims an unloaded hive may catch up on in one "
                + "go. A count, not ticks: 4 = four windows. Stops a long absence causing a huge burst of expansion."
        );
        put(
            "reserveSpawnsCanIgnoreResin",
            "true: banked xenomorphs may emerge from any suitable spot. false: they must come out of resin."
        );
        put(
            "hiveSpawnerIntervalTicks",
            "How often (in ticks) a hive tries to bring banked members out into the world."
        );
        put(
            "hiveSpawnerMaxSpawnAttemptsPerLocation",
            "How many spawn attempts a hive gets in one spawner pass, across all its members, before giving up "
                + "for now."
        );
        put(
            "hiveSpawnerMaxSpawnsPerLocation",
            "The most xenomorphs one hive may bring out in a single attempt."
        );
        put(
            "scourgeJellyTicksPerQueenProduction",
            "How long (in ticks) a queen takes to produce one unit of scourge jelly."
        );
        put(
            "scourgeJellyTicksPerHarbingerProduction",
            "How long (in ticks) a harbinger takes to produce one unit of scourge jelly."
        );
        put(
            "minRoyalJellyCap",
            "The least royal jelly a hive will always be allowed to stockpile, whatever its size."
        );
        put(
            "surfacePartyBaseSize",
            "How many xenomorphs a surface party starts with, before size bonuses. Surface parties go up top "
                + "to spread resin and open vents."
        );
        put(
            "surfacePartySizePerClaimedChunk",
            "Extra surface party members per chunk the hive owns."
        );
        put(
            "surfacePartyMaxSize",
            "The most members a surface party may have."
        );
        put(
            "surfacePartyMaxSizeEmpress",
            "The most members a surface party may have while an empress rules the lineage. 0 (the default) uses the "
                + "normal limit raised by empressCapPercent."
        );
        put(
            "surfacePartyVentDropChance",
            "The chance (0 to 1) that a surface party leaves a working vent behind at a spot it visits."
        );
        put(
            "surfacePartyVentChunkGap",
            "Minimum gap between chunks that hold surface vents, in chunks. At the default of 1 surface vents form "
                + "a CHECKERBOARD: vented chunks touch at the corners but never side by side, so vents cannot carpet "
                + "an area. Raise it to spread them further apart, or set 0 to allow vents in every chunk. This is "
                + "separate from surfacePartyMaxVentsPerClaim, which limits how many vents share a single chunk."
        );
        put(
            "surfacePartyMaxVentsPerClaim",
            "The most vents that may exist in one claimed chunk near the surface."
        );
        put(
            "surfacePartySurfaceBandBlocks",
            "How deep (in blocks) below the surface still counts as 'surface' for these parties."
        );
        put(
            "biomassHuntingPartyBaseSize",
            "How many xenomorphs a hunting party starts with, before size bonuses. Hunting parties go out to "
                + "kill for biomass."
        );
        put(
            "biomassHuntingPartySizePerClaimedChunk",
            "Extra hunting party members per chunk the hive owns."
        );
        put(
            "biomassHuntingPartyMaxSize",
            "The most members a hunting party may have."
        );
        put(
            "biomassHuntingPartyMaxSizeEmpress",
            "The most members a hunting party may have while an empress rules the lineage. 0 (the default) uses the "
                + "normal limit raised by empressCapPercent."
        );
        put(
            "biomassHuntingPartyBonusSpitterCount",
            "How many extra spitters are added to a hunting party for ranged support."
        );
        put(
            "biomassHuntingPartyDurationTicks",
            "How long (in ticks) a hunting party stays out before returning home."
        );
        put(
            "hostHuntPartyBaseSize",
            "How many xenomorphs a host hunt starts with, before size bonuses. Host hunts go out to capture "
                + "live hosts for eggs."
        );
        put(
            "hostHuntPartySizePerClaimedChunk",
            "Extra host hunt members per chunk the hive owns."
        );
        put(
            "hostHuntPartyMaxSize",
            "The most members a host hunt may have."
        );
        put(
            "hostHuntPartyMaxSizeEmpress",
            "The most members a host hunt may have while an empress rules the lineage. 0 (the default) uses the "
                + "normal limit raised by empressCapPercent."
        );
        put(
            "hostHuntPartyDurationTicks",
            "How long (in ticks) a host hunt stays out before returning home."
        );
        put(
            "attackPartyBaseSize",
            "How many xenomorphs an attack party starts with, before size bonuses. Attack parties are sent at "
                + "an intruder."
        );
        put(
            "attackPartySizePerClaimedChunk",
            "Extra attack party members per chunk the hive owns."
        );
        put(
            "attackPartyMaxSize",
            "The most members an attack party may have."
        );
        put(
            "attackPartyMaxSizeEmpress",
            "The most members an attack party may have while an empress rules the lineage. 0 (the default) uses the "
                + "normal limit raised by empressCapPercent."
        );
        put(
            "attackPartyCooldownTicks",
            "How long (in ticks) a hive waits between sending attack parties."
        );
        put(
            "attackPartyWave1DelayTicks",
            "How long (in ticks) after being provoked before the first attack wave sets out."
        );
        put(
            "attackIntrusionDwellTicks",
            "How long (in ticks) you must stay inside a hive's territory before it decides you are an "
                + "intruder worth attacking."
        );
        put(
            "attackPartyDurationTicks",
            "How long (in ticks) an attack party keeps hunting before giving up and going home."
        );
        put(
            "baseChunkCost",
            "How much biomass a hive spends to claim one more chunk of ground."
        );
        put(
            "ovipositorCreationBiomassCost",
            "How much biomass a queen spends growing her eggsack."
        );
        put(
            "resinSpreadBiomassCost",
            "How much biomass a hive spends per resin block it spreads."
        );
        put(
            "growthFactor",
            "How much more expensive each chunk gets as a hive grows. Each chunk costs the base chunk cost times "
                + "(1 + chunks already claimed x this). 0 = every chunk costs the same; the default 0.05 makes a "
                + "100-chunk hive pay 6 times the base for its next chunk. Keep it small: 1.0 makes chunks cost "
                + "thousands."
        );
        put(
            "unloadedBiomassFlatPerSec",
            "A flat amount of biomass every hive earns each second while nobody is nearby, added on top of the "
                + "per-chunk rate above. This is what gets a brand-new hive going: at the default 6 a fresh 9-chunk "
                + "hive earns about 8.7 a second instead of 2.7, so it can start catching hosts far sooner."
        );
        put(
            "baseUnloadedBiomassPerChunkPerSec",
            "Biomass earned per claimed chunk each second while nobody is nearby. This is how hives grow "
                + "off-screen. Kept small on purpose: it multiplies by territory, so a large hive network compounds "
                + "quickly on a long-running server. The flat rate below is what makes young hives viable."
        );
        put(
            "unloadedEmpressBonusPerSec",
            "Extra biomass per second, while unloaded, for a lineage that has a living empress."
        );
        put(
            "loadedBiomassPerLoadedXenomorphPerSec",
            "Biomass earned each second for every one of the hive's own xenomorphs that is loaded and active."
        );
        put(
            "loadedBiomassPerNonAlienKill",
            "Biomass earned for each creature the hive kills that is not one of its own."
        );
        put(
            "loadedBiomassPerOvomorphPerSec",
            "Biomass earned each second for every egg the hive is keeping."
        );
        put(
            "loadedBiomassEmpressPresentBonusPerSec",
            "Extra biomass per second while an empress is physically present at the hive."
        );
        put(
            "loadedBiomassIdleBonusPerSec",
            "Extra biomass per second while the hive is calm and unbothered. Rewards being left alone."
        );
        put(
            "biomassAccumulationCapMultiplier",
            "How much biomass a hive may bank, as a multiple of what it currently needs. Stops an old hive "
                + "hoarding without limit."
        );
        put(
            "noMaintenance",
            "Stop hives repairing their own structure, so anything you build or break inside one stays that way. "
                + "true: aliens ignore damage to hive blocks and leave player-placed blocks alone, even in "
                + "corridors - which means a passage CAN be sealed permanently. false (default): a hive repairs "
                + "its own blocks and clears anything left in its corridors. Hives still dig new rooms and spread "
                + "resin either way; this only stops upkeep of what is already built."
        );
    }

    private HiveConfigDescriptions() {}

    /** The description for a field, or {@code null} if none is written. */
    public static @Nullable String of(String fieldName) {
        return DESCRIPTIONS.get(fieldName);
    }

    private static void put(String field, String description) {
        DESCRIPTIONS.put(field, description);
    }
}
