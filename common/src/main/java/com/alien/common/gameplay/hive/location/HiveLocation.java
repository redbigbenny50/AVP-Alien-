package com.alien.common.gameplay.hive.location;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.structure.FrontierSocket;
import com.alien.common.gameplay.hive.structure.HiveStructureRole;
import com.alien.common.model.alien.variant.AlienVariant;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * A fixed-spot hive settlement owned by exactly one lineage faction. The canonical anchor for territory, reserves,
 * leadership, and a boss bar.
 * <p>
 * Per the redesign, {@link #centerPos} is set at founding and never moves. Records of this type live nested inside
 * their owning {@link LineageFactionData}'s NBT — the lineage shard is the authoritative on-disk home. The
 * {@link HiveLocationRegistry}'s indexes are rebuilt from that NBT at server start (see
 * {@code HIVE_REDESIGN_12_PERFORMANCE.md} § 3).
 * <p>
 * Phase 3 wires three behavioral managers behind the data: {@link HiveLocationLeadership} (per-territory leader pick),
 * {@link HiveLocationBossBar} (distance-visible per-location bar), and {@link HiveLocationReserves} (cap-aware spawn
 * budget). The boss bar is constructed lazily on first {@link #tick} call because it needs the lineage's variant.
 */
public final class HiveLocation {

    /**
     * Vertical extent of the hive's active "slab", measured upward from {@link #centerPos}'s Y. The hive's structures
     * are 16 blocks tall, so the slab spans [floorY, floorY + SLAB_HEIGHT). Spawning and resin spread are confined to
     * this band so players are not swarmed when far above or below the hive even while standing in a claimed chunk.
     * <p>
     * TODO(phase1-config): move these to {@code HiveConfig} once config persistence lands so they are tunable in-game.
     * Hardcoded for now.
     */
    public static final int SLAB_HEIGHT = 16;

    /** Upkeep cadence: one built piece re-drained per beat (~5s), so the whole hive cycles cheaply. */
    private static final int UPKEEP_INTERVAL_TICKS = 100;

    /** Ceiling on reported breaches queued at once - a crater must not become an unbounded set. */
    private static final int MAX_FLAGGED_BREACH_CHUNKS = 64;

    /** Hard bound on remembered breach cells - a nuke must never turn this into a memory leak. */
    private static final int MAX_FLAGGED_BREACH_CELLS = 256;

    /** Round-robin cursor over the built pieces for the upkeep pass. Transient - order need not survive a reload. */
    private int upkeepCursor = 0;

    /**
     * Extra blocks of leeway added above and below the slab when testing whether a Y is "inside" the hive. A small
     * tolerance avoids edge cases where a spawn or resin target one block outside the structure shell is wrongly
     * rejected.
     */
    private static final int SLAB_TOLERANCE = 2;

    private static final String NBT_ID = "Id";

    private static final String NBT_LINEAGE_FACTION_ID = "LineageFactionId";

    private static final String NBT_DIMENSION = "Dimension";

    private static final String NBT_CENTER_POS = "CenterPos";

    private static final String NBT_FOUNDER_ID = "FounderId";

    private static final String NBT_AGE_IN_TICKS = "AgeInTicks";

    private static final String NBT_LAST_GROWTH_TICK = "LastGrowthTick";

    private static final String NBT_LAST_PASSIVE_CLAIM_TICK = "LastPassiveClaimTick";

    private static final String NBT_LAST_ABSTRACT_SPREAD_TICK = "LastAbstractSpreadTick";

    private static final String NBT_LAST_SURFACE_PARTY_TICK = "LastSurfacePartyTick";

    private static final String NBT_LAST_BIOMASS_PARTY_TICK = "LastBiomassPartyTick";

    private static final String NBT_LAST_HOST_HUNT_PARTY_TICK = "LastHostHuntPartyTick";

    private static final String NBT_LAST_ABSTRACT_SPREAD_ATTEMPT = "LastAbstractSpreadAttempt";

    private static final String NBT_PEAK_XENOMORPH_COUNT = "PeakXenomorphCount";

    private static final String NBT_PEAK_DECAY_ELAPSED = "PeakDecayElapsedTicks";

    private static final String NBT_EVACUATING_REMAINING = "EvacuatingRemainingTicks";

    private static final String NBT_NO_CONTACT_TICKS_ACCRUED = "NoContactTicksAccrued";

    private static final String NBT_EXILED = "Exiled";

    private static final String NBT_DAUGHTER_HIVES_FOUNDED = "DaughterHivesFounded";

    private static final String NBT_LAST_DAUGHTER_FOUNDED_TICK = "LastDaughterFoundedTick";

    private static final String NBT_EMPRESS_RESCUES_RECEIVED = "EmpressRescuesReceived";

    private static final String NBT_COMBAT_RESPITE_REMAINING_TICKS = "CombatRespiteRemainingTicks";

    private static final String NBT_COMBAT_KILLS_SINCE_LAST_RESPITE = "CombatKillsSinceLastRespite";

    private static final String NBT_LOCATION_NUMBER = "LocationNumber";

    private static final String NBT_QUEENLESS_MATURATION_LAST_ADVANCE = "QueenlessMaturationLastAdvanceTick";

    private static final String NBT_QUEENLESS_LEADER_SNAPSHOT = "QueenlessLeaderSnapshot";

    private static final String NBT_FIREWALL_FUND_AVAILABLE = "FirewallFundAvailable";

    private static final String NBT_FIREWALL_STABLE_ACCRUED_TICKS = "FirewallStableAccruedTicks";

    private static final String NBT_FIREWALL_BIOMASS_SAMPLE_TICK = "FirewallBiomassSampleTick";

    private static final String NBT_FIREWALL_BIOMASS_SAMPLE_VALUE = "FirewallBiomassSampleValue";

    private static final String NBT_BIOMASS = "Biomass";

    private static final String NBT_ROYAL_JELLY = "RoyalJelly";

    private static final String NBT_SCOURGE_JELLY = "ScourgeJelly";

    private static final String NBT_PENDING_HARVEST_SPAWNERS = "PendingHarvestSpawners";

    private static final String NBT_ROYAL_JELLY_ACCUMULATOR = "RoyalJellyAccumulator";

    private static final String NBT_QUEEN_SCOURGE_ACCUMULATOR = "QueenScourgeAccumulator";

    private static final String NBT_HARBINGER_SCOURGE_ACCUMULATOR = "HarbingerScourgeAccumulator";

    private static final String NBT_REPRODUCTIVE_ESTABLISHED = "ReproductiveEstablished";

    private static final String NBT_INHIBITED = "Inhibited";

    private static final String NBT_FORCED_EMPRESS = "ForcedEmpressFounding";

    private static final String NBT_QUEEN_EVOLVING = "QueenEvolving";

    private static final String NBT_SITTING_EMPRESS = "SittingEmpressId";

    private static final String NBT_CLAIMED_CHUNKS = "ClaimedChunks";

    private static final String NBT_LAST_COMBAT_DAMAGE_TICK = "LastCombatDamageTick";

    private static final String NBT_END_PURE_BANK_SINCE_MILLIS = "EndPureBankSinceMillis";

    private static final String NBT_END_WORKER_VENTED_CHUNKS = "EndWorkerVentedChunks";

    private static final String NBT_SUPPORT_PILLAR_CHUNKS = "SupportPillarChunks";

    private static final String NBT_END_STYLE_HIVE = "EndStyleHive";

    private static final String NBT_FOUND_IN_PLACE = "FoundInPlace";

    private static final String NBT_SIEGE_COMBAT_TICKS = "SiegeCombatTicks";

    private static final String NBT_WAR_ENEMIES = "WarEnemies";

    private static final String NBT_WAR_STARTED_TICK = "WarStartedTick";

    private static final String NBT_PENDING_WARS = "PendingWars";

    private static final String NBT_PENDING_WAR_ENEMY = "Enemy";

    private static final String NBT_PENDING_WAR_SINCE = "Since";

    private static final String NBT_PENDING_WAR_SLABS_MEET = "SlabsMeet";

    private static final String NBT_PENDING_WAR_EXTENSIONS = "Extensions";

    private static final String NBT_BUILD_FROZEN_FOR_WAR_PREP = "BuildFrozenForWarPrep";

    private static final String NBT_LOST_A_WAR = "LostAWar";

    private static final String NBT_LAST_STAND = "LastStand";

    private static final String NBT_CHUNK_CLAIM_TICKS = "ChunkClaimTicks";

    private static final String NBT_DECORATED_CHUNKS = "DecoratedChunks";

    // Phase 2 structure scaffolding (additive state). Mirrors the claimed/decorated chunk serialization pattern.
    private static final String NBT_STRUCTURE_ROLES = "StructureRoles";

    private static final String NBT_STRUCTURE_PIECES = "StructurePieces";

    private static final String NBT_BUILT_PLACEMENTS = "BuiltPlacements";

    private static final String NBT_FRONTIER_SOCKETS = "FrontierSockets";

    private static final String NBT_LOCAL_RESERVES = "LocalReserves";

    private static final String NBT_PARTIES = "Parties";

    private static final String NBT_ATTACK_CAMPAIGNS = "AttackCampaigns";

    private static final String NBT_TERRITORY_VISITS = "TerritoryVisits";

    private static final String NBT_GRUDGE_PLAYER_ID = "GrudgePlayerId";

    private static final String NBT_RESCUE_CAMPAIGN = "RescueCampaign";

    private static final String NBT_KNOWN_MEMBERS_BY_TYPE = "KnownMembersByType";

    private static final String NBT_LEADERSHIP = "Leadership";

    private static final String NBT_REMOVAL_REASON = "RemovalReason";

    private static final String NBT_BURN_COOLDOWN = "BurnRepairCooldown";

    private static final String NBT_ACTIVE_CARVE_SITE = "ActiveCarveSite";

    private final HiveLocationId id;

    private ResourceLocation lineageFactionId;

    private ResourceKey<Level> dimension;

    private BlockPos centerPos;

    private @Nullable UUID founderId;

    private long ageInTicks;

    /** [stated] Oct 20 - ticks left before this hive may rebuild over its burnt resin. See HiveBurnCooldown. */
    private int burnRepairCooldownTicks;

    private long lastGrowthTick;

    private long lastPassiveClaimTick;

    private long lastAbstractSpreadTick;

    /** Game time each throttled party type last went out. See PARTY_COOLDOWN_TICKS. */
    private long lastSurfacePartyTick;

    private long lastBiomassPartyTick;

    private long lastHostHuntPartyTick;

    private AbstractSpreadAttemptDebug lastAbstractSpreadAttempt;

    /**
     * Decays at 1/min during normal ticking; floored at 1 to avoid the NaN-divide bug from
     * {@code HIVE_SYSTEM_ANALYSIS.md} § 9.1.4.
     */
    private int peakXenomorphCount;

    private long peakDecayElapsedTicks;

    private long evacuatingRemainingTicks;

    /**
     * Accrued ticks during which this location has had no loaded location-faction member in any of its claimed chunks
     * while at least one claimed chunk was loaded. Drives the no-contact safety-net kill in
     * {@link com.alien.common.gameplay.hive.lifecycle.LocationDormancyTask}: when this exceeds
     * {@code config.locationMaxNoContactTicks()} the location dies.
     * <p>
     * Pauses (neither advances nor resets) when no claimed chunk is loaded; resets to 0 when a member is observed
     * inside the territory. Persisted across restarts.
     */
    private long noContactTicksAccrued;

    /**
     * This location is an EXILED EMPRESS REMNANT: her seat fell, the lineage evacuated everything fungible, and she was
     * left behind with whatever praetorians, crushers and predaliens refused to leave.
     * <p>
     * A remnant is still a real, alive location - it has to be, or there would be nothing to fight at - but it STOPS
     * COUNTING as one of the lineage's hives. It cannot be elected as the next empress seat, it does not count toward
     * the emergence threshold or the spread caps, convoys will not route to or from it, and it will not re-trigger
     * migration. It has no economy and no future: the empress here has surrendered her ovipositor and can never lay
     * again. It exists to be killed.
     */
    private boolean exiled;

    /**
     * How many daughter hives this location has seeded in its lifetime. Never decrements - losing a daughter does not
     * buy the right to make another, or a hive under pressure would breed indefinitely.
     */
    private int daughterHivesFounded;

    /** Game time the last daughter promotion STARTED. See QueenPromotionService for the 7-MC-day gate. */
    private long lastDaughterFoundedTick;

    /**
     * How many times an empress has refilled this hive's firewall fund from a sibling. Never decrements - the point is
     * that her rescues are finite PER HIVE, so a besieged one is worth besieging to the end.
     */
    private int empressRescuesReceived;

    /**
     * Whether this hive is under empress influence - a READ-HOT mirror of the router's set.
     * <p>
     * The authority is still {@code HiveRouter}, and {@code EmpressInfluenceSync} is the only writer. This exists
     * because the router keeps influence in a synchronized set backed by a WeakHashMap: correct, and fine while nothing
     * called it, but every per-caste cap check, the member cap, all four party sizes, the nuke footprint and the
     * per-alien stat buff now ask this question - several of them inside HiveBalanceTask, which scans every location
     * every tick with no throttling. That turned a lock acquisition into a hot path. This makes the read a field access
     * and leaves the router's set to do what only it can: notice the TRANSITION and reset DONE/STITCHING so a finished
     * hive resumes building.
     * <p>
     * Deliberately NOT persisted. It is derived from {@code lineage.empressId()}, which is, so the reconcile restores
     * it within one sweep of a world load - the same contract the router itself documents.
     */
    private boolean empressInfluenced;

    /**
     * Whether the royal-replacement "firewall" fund is currently available to cover a queen crowning in
     * {@link com.alien.common.gameplay.hive.lifecycle.QueenlessMaturationTask}. Starts {@code true} (a fresh location
     * always covers its first queen loss). Flips to {@code false} the moment a queen is successfully crowned through
     * that pathway, and back to {@code true} once {@link #firewallStableAccruedTicks} reaches
     * {@code config.firewallCooldownTicks()}. While {@code false}, the final molt into a queen is denied — the location
     * stays queenless (and, if attrition continues, eventually dies via the existing
     * {@link com.alien.common.gameplay.hive.lifecycle.LocationDormancyTask} population/no-contact rules — no separate
     * "permanently dead" mechanic is needed).
     */
    private boolean firewallFundAvailable;

    /**
     * Ticks accrued while this location meets all four stability conditions (has an active ovipositor, jelly reserves
     * above {@code config.firewallJellyFloor()}, a positive biomass income rate, and population room to grow) since the
     * fund was last spent. Reaching {@code config.firewallCooldownTicks()} refills the fund. Pauses (holds progress,
     * does not reset) whenever any condition is unmet — sustained pressure denies refill without erasing prior progress
     * the moment stability briefly returns.
     */
    private long firewallStableAccruedTicks;

    /**
     * Game tick of the last biomass sample taken for the firewall's income-rate check. {@code Long.MIN_VALUE} = none
     * yet.
     */
    private long firewallBiomassSampleTick;

    /** Biomass balance at {@link #firewallBiomassSampleTick}, used to derive the income rate on the next sample. */
    private int firewallBiomassSampleValue;

    private long combatRespiteRemainingTicks;

    private int combatKillsSinceLastRespite;

    /**
     * Per-lineage index assigned at mint, used in {@link com.alien.common.gameplay.hive.faction.FactionNaming}. -1 =
     * unassigned.
     */
    private long locationNumber;

    /**
     * Tick at which {@link com.alien.common.gameplay.hive.lifecycle.QueenlessMaturationTask} last advanced this
     * location's leader through a growth stage. {@link Long#MIN_VALUE} means "no advance yet." Combined with
     * {@link #queenlessLeaderSnapshot}, lets the maturation task detect leader changes (i.e., when an alien finishes
     * cocooning into its next form, the new entity has a fresh UUID — we reset the timer).
     */
    private long queenlessMaturationLastAdvanceTick;

    /** UUID of the alien observed as leader on the last queenless maturation advance. Persisted across restarts. */
    private @Nullable UUID queenlessLeaderSnapshot;

    private int biomass;

    private boolean reproductiveEstablished;

    /**
     * Wild → inhibited flag (Part 2). When true the location is a severed, contained breeder: all hive autonomy (claim
     * expansion, biomass economy, caste spawning, contests) is suppressed by the growth tasks. Her combat and
     * egg-laying are unaffected (those live off the entity / ovipositor path). Persisted.
     */
    private boolean inhibited;

    /** See {@link #isForcedEmpressFounding()}. */
    private boolean forcedEmpressFounding;

    /** See {@link #isQueenEvolving()}. */
    private boolean queenEvolving;

    /**
     * ⭐⭐⭐ WHICH EMPRESS SITS ON THIS HIVE'S EGGSACK, ACTING AS ITS QUEEN. Null when an ordinary queen holds it.
     * <p>
     * ⚠⚠ THE MOD HAS NEVER NEEDED THIS BEFORE AND NOW DOES. {@code lineage.empressId()} says the LINEAGE has an
     * empress; nothing anywhere recorded WHICH HIVE she occupies. Those two facts used to coincide, because a natural
     * empress is always a queen who founded her own hive and then emerged on it — so her seat was simply the hive she
     * founded. They stop coinciding the moment an empress can take over a hive she did not found, which is exactly what
     * the succession and schism paths do.
     * </p>
     * <p>
     * ⚠⚠ AND {@code founderId} CANNOT ANSWER IT: it is a bare UUID with no entity type beside it, so telling an empress
     * from a queen means loading her. An occupancy test that needs the chunk loaded reports "no empress" for every
     * unloaded hive in the lineage — which would send a displaced empress to a throne that is already taken. Persisted
     * here, the answer is correct whether anything is loaded or not.
     * </p>
     */
    private @Nullable UUID sittingEmpressId;

    /** Refined resource produced by queens (1/min). Used by hive unit purchases to upgrade castes. */
    private int royalJelly;

    /** Rare resource produced by queens (1/100min) and harbingers (1/min). Powers high-tier caste purchases. */
    private int scourgeJelly;

    /**
     * Mob spawners captured from terrain during building (already converted to zombie/skeleton types), waiting for a
     * harvest chamber with a free slot. Persisted.
     */
    private final java.util.List<EntityType<?>> pendingHarvestSpawners = new java.util.ArrayList<>();

    /**
     * Tick accumulator: incremented once per loaded queen per tick. At {@code royalJellyTicksPerProduction}, +1 royal.
     */
    private long royalJellyAccumulator;

    /**
     * Tick accumulator: incremented once per loaded queen per tick. At {@code scourgeJellyTicksPerQueenProduction}, +1
     * scourge.
     */
    private long queenScourgeAccumulator;

    /**
     * Tick accumulator: incremented once per loaded harbinger per tick. At
     * {@code scourgeJellyTicksPerHarbingerProduction}, +1 scourge.
     */
    private long harbingerScourgeAccumulator;

    private final Set<ChunkPos> claimedChunks;

    /** Game time of the last qualifying combat hit on a member inside claimed territory (0 = never). */
    private long lastCombatDamageTick;

    /**
     * END-STYLE CULL CLOCK (wall-clock millis; 0 = not running). Set when an end-style hive is reduced to PURE BANK -
     * zero vents, zero living surface members - and cleared the moment either comes back. After seven real days
     * latched, EndHiveTickTask culls the hive and the territory drops. See EndStyleHiveRules.CULL_GRACE_MILLIS.
     */
    private long endPureBankSinceMillis;

    public long endPureBankSinceMillis() {
        return endPureBankSinceMillis;
    }

    public void setEndPureBankSinceMillis(long millis) {
        this.endPureBankSinceMillis = millis;
    }

    /**
     * END-STYLE: chunks where a WORKER has ever placed a vent, keyed by ChunkPos.toLong(). Once ever, per chunk:
     * [stated] "only the workers can place a vent in a chunk and if its broken thats it" - the workers never replace a
     * broken vent, only the player can (a player-placed vent of the strain binds itself normally).
     */
    private final java.util.Set<Long> endWorkerVentedChunks = new java.util.HashSet<>();

    /**
     * Chunks (ChunkPos.toLong) that already carry a support pillar, so pillar spacing survives reloads and upkeep
     * re-stamps never densify what was deliberately left open. See HiveSupportPillars.
     */
    private final java.util.Set<Long> supportPillarChunks = new java.util.HashSet<>();

    public java.util.Set<Long> endWorkerVentedChunks() {
        return endWorkerVentedChunks;
    }

    public java.util.Set<Long> supportPillarChunks() {
        return supportPillarChunks;
    }

    /**
     * Stamped TRUE at founding when the hive was founded in an end-style dimension (EndStyleHiveRules). Persisted so
     * per-location reads (the slab band below, banking, chores) never need a level lookup.
     */
    private boolean endStyleHive;

    public boolean isEndStyleHive() {
        return endStyleHive;
    }

    public void markEndStyleHive() {
        this.endStyleHive = true;
    }

    /**
     * Nov 8 - founded exactly where the queen stood, on purpose: the poison jelly block's forced settlement waives the
     * surface rule ([stated] "using this block on a new queen forces her to make a hive where standing"). Without this,
     * DaughterHiveSiting read the surface centre as a broken founding site and re-sited the hive - teleporting her 187
     * blocks down into a new chamber, which the tester saw as the queen vanishing. Persisted: the queen's own siting
     * flag is transient, so after a relog the hive itself must say it stays put.
     */
    private boolean foundInPlace;

    public boolean isFoundInPlace() {
        return foundInPlace;
    }

    public void markFoundInPlace() {
        this.foundInPlace = true;
    }

    /** Accumulated active-combat time (ticks) - the siege clock territory attrition keys on. */
    private long siegeCombatTicks;

    /**
     * The hive locations this one is AT WAR with, by faction id. [stated] "the contested chunks would become warzones
     * between the two and the hives would be locked into combat. they would attack until one side has no more members."
     * Persisted, because a war outlives a restart; symmetric, because both sides record each other.
     */
    private final LinkedHashSet<ResourceLocation> warEnemies = new LinkedHashSet<>();

    /** Game time the CURRENT war opened (its first enemy). Zero when at peace. */
    private long warStartedTick;

    /**
     * Rivals this hive is HEADED for war with but not yet fighting, and the terms of the wait. [stated] slabs that
     * intersect get three Minecraft days of grace; territory that overlaps at different levels waits until both sides
     * can field fifty. Persisted - the clock and the truce both have to survive a restart.
     */
    private final LinkedHashMap<ResourceLocation, PendingWar> pendingWars = new LinkedHashMap<>();

    /**
     * [stated] "building stops for the hive with the lowest population and they will focus on increasing population to
     * make the war more fair." Set on the weaker side of a slab-intersection grace period; cleared when the grace ends
     * or the pairing dissolves.
     */
    private boolean buildFrozenForWarPrep;

    /**
     * This hive was the side that ran out of members. [stated] "if a hive loses a war then it would exclude it as well
     * otherwise the new smaller hive would die and waste a slot" - a beaten hive is not crowned and is not rescued,
     * because a successor seated in the wreckage burns a lineage slot and an empress charge on something that dies
     * anyway. Permanent: dormancy finishes what the war started.
     */
    private boolean lostAWar;

    /**
     * [stated] "When the queen dies the hive gets a boost 'last stand' this increases their stats by 25% its the hives
     * last push." Set when a hive at war is found queenless; it also unlocks the queen's own reserve floor once there
     * is nobody else left to send.
     */
    private boolean lastStand;

    private final Map<ChunkPos, Long> chunkClaimTicks;

    private final Set<ChunkPos> decoratedChunks;

    // Phase 2 structure scaffolding (additive state). Per-chunk structure role + which template piece occupies it, plus
    // the set of open frontier doorways where the hive can expand. Populated by the founding hook (2.3) and the
    // planner/placer (Phase 3); empty for hives founded before this state existed (graceful default).
    private final Map<ChunkPos, HiveStructureRole> structureRoleByChunk;

    private final Map<ChunkPos, String> structurePieceByChunk;

    /**
     * A finished piece, keyed by its ORIGIN chunk. {@code structurePieceByChunk} records the piece id on every chunk a
     * piece covers, which is enough to ask "what is here" but NOT enough to rebuild it: re-stamping a template needs
     * the origin and the rotation as well. The upkeep pass reconstructs a {@code PieceMatch} from this.
     */
    public record BuiltPlacement(
        String pieceId,
        Rotation rotation
    ) {}

    private final Map<ChunkPos, BuiltPlacement> builtPlacements;

    /**
     * Pieces reported damaged by an actual block break, waiting to be scanned ahead of the cursor.
     * <p>
     * TRANSIENT and BOUNDED. The cursor sweep visits one piece per {@code UPKEEP_INTERVAL_TICKS}, so on a finished hive
     * a given piece is only revisited every few MINUTES - which is why a hole could sit open while a tester watched it.
     * This is the fast lane: a break tells us exactly which chunk to look at, so detection stops scaling with hive
     * size. The cursor stays as the safety net for damage nothing reported (fluids, decay, worldgen edits).
     * </p>
     */
    private final java.util.Set<ChunkPos> flaggedBreachChunks = new java.util.LinkedHashSet<>();

    /** Exact broken hive blocks and what they were, so a corridor breach can be put back without a template. */
    private final java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState> flaggedBreachCells =
        new java.util.LinkedHashMap<>();

    private final Set<FrontierSocket> frontierSockets;

    private final HiveLocationReserves localReserves;

    /**
     * In-flight hive parties (recovery, revenge, surface spawn, etc.). Persisted via
     * {@link com.alien.common.gameplay.hive.party.HivePartyCodec}. Hive-level — unlike {@code Convoy}, not
     * empress-gated.
     */
    private final java.util.List<com.alien.common.gameplay.hive.party.HiveParty> parties;

    /**
     * Per-player attack-retribution campaigns (territorial-intrusion 2-wave model). Keyed by player UUID. See
     * {@link com.alien.common.gameplay.hive.party.AttackCampaign}.
     */
    private final java.util.Map<UUID, com.alien.common.gameplay.hive.party.AttackCampaign> attackCampaigns;

    /**
     * Everyone who has set foot in this territory, and when they first did.
     * <p>
     * Deliberately separate from {@link #attackCampaigns}, which only ever gets an entry when a player DAMAGES a member
     * - that map answers "who has been fighting us", which is a different and equally useful question. This one answers
     * "who has been here at all", and it is the only record that catches someone who walked in quietly, did something
     * drastic, and walked out without throwing a punch.
     */
    private final java.util.Map<UUID, Long> territoryVisits;

    /**
     * Post-replacement grudge: set when this location's founder queen is killed by a player; the crowned successor
     * prioritizes raiding this player on her first raid, then it clears. Null = no grudge.
     */
    private @Nullable UUID grudgePlayerId;

    /**
     * Recovery campaign for this location's lost (captured) founder queen. Null = no queen currently lost. See
     * {@link com.alien.common.gameplay.hive.party.RescueCampaign}.
     */
    private @Nullable com.alien.common.gameplay.hive.party.RescueCampaign rescueCampaign;

    private final HiveLocationLeadership leadership;

    private final com.alien.common.gameplay.hive.vent.HiveVentManager ventManager;

    private final Map<EntityType<?>, Set<UUID>> knownMembersByType;

    private final Map<EntityType<?>, Set<UUID>> loadedMembersByType;

    private @Nullable HiveLocationBossBar bossBar;

    private @Nullable HiveLocationRemovalReason removalReason;

    /**
     * The hive's one in-progress build (construction economy step 3, design §8.3: one at a time). Null when nothing is
     * mid-carve. Set by {@code HiveRouter.commission}, advanced and cleared by {@code CarveSiteWork}.
     */
    private com.alien.common.gameplay.hive.structure.carve.@Nullable CarveSite activeCarveSite;

    /**
     * A carve site loaded from NBT but not yet rebuilt into an object - rebuilding needs the piece registry, which
     * needs the server, so the raw tag waits here until the first loaded tick hydrates it ({@code CarveSiteWork}).
     * Re-saved verbatim if the hive saves again before that happens, so an unvisited hive never loses its site.
     */
    private @Nullable CompoundTag pendingCarveSiteTag;

    public HiveLocation(
        HiveLocationId id,
        ResourceLocation lineageFactionId,
        ResourceKey<Level> dimension,
        BlockPos centerPos,
        @Nullable UUID founderId
    ) {
        this(id);
        this.lineageFactionId = lineageFactionId;
        this.dimension = dimension;
        this.centerPos = centerPos;
        this.founderId = founderId;
    }

    private HiveLocation(HiveLocationId id) {
        this.id = id;
        this.lineageFactionId = ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, "lineage/unbound");
        this.dimension = Level.OVERWORLD;
        this.centerPos = BlockPos.ZERO;
        this.founderId = null;
        this.ageInTicks = 0L;
        this.lastGrowthTick = 0L;
        this.lastPassiveClaimTick = 0L;
        this.lastAbstractSpreadTick = 0L;
        this.lastSurfacePartyTick = 0L;
        this.lastBiomassPartyTick = 0L;
        this.lastHostHuntPartyTick = 0L;
        this.lastAbstractSpreadAttempt = AbstractSpreadAttemptDebug.none();
        this.peakXenomorphCount = 1;
        this.peakDecayElapsedTicks = 0L;
        this.evacuatingRemainingTicks = 0L;
        this.noContactTicksAccrued = 0L;
        this.firewallFundAvailable = true;
        this.firewallStableAccruedTicks = 0L;
        this.firewallBiomassSampleTick = Long.MIN_VALUE;
        this.firewallBiomassSampleValue = 0;
        this.combatRespiteRemainingTicks = 0L;
        this.combatKillsSinceLastRespite = 0;
        this.locationNumber = -1L;
        this.queenlessMaturationLastAdvanceTick = Long.MIN_VALUE;
        this.queenlessLeaderSnapshot = null;
        this.biomass = 0;
        this.royalJelly = 0;
        this.scourgeJelly = 0;
        this.royalJellyAccumulator = 0L;
        this.queenScourgeAccumulator = 0L;
        this.harbingerScourgeAccumulator = 0L;
        this.claimedChunks = new LinkedHashSet<>();
        this.lastCombatDamageTick = 0L;
        this.siegeCombatTicks = 0L;
        this.chunkClaimTicks = new HashMap<>();
        this.decoratedChunks = new HashSet<>();
        this.structureRoleByChunk = new HashMap<>();
        this.structurePieceByChunk = new HashMap<>();
        this.builtPlacements = new HashMap<>();
        this.frontierSockets = new LinkedHashSet<>();
        this.localReserves = new HiveLocationReserves(this::lineageVariantOrNull);
        this.parties = new java.util.ArrayList<>();
        this.attackCampaigns = new java.util.HashMap<>();
        this.territoryVisits = new java.util.HashMap<>();
        this.grudgePlayerId = null;
        this.rescueCampaign = null;
        this.leadership = new HiveLocationLeadership();
        this.ventManager = new com.alien.common.gameplay.hive.vent.HiveVentManager();
        this.knownMembersByType = new HashMap<>();
        this.loadedMembersByType = new HashMap<>();
        this.bossBar = null;
        this.removalReason = null;
    }

    public HiveLocationId id() {
        return id;
    }

    public ResourceLocation lineageFactionId() {
        return lineageFactionId;
    }

    public @Nullable AlienVariant lineageVariantOrNull() {
        var faction = Alien.MOD.factions().get(lineageFactionId);
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            return null;
        }
        return lineage.variant();
    }

    public void setLineageFactionId(ResourceLocation lineageFactionId) {
        this.lineageFactionId = lineageFactionId;
    }

    public ResourceKey<Level> dimension() {
        return dimension;
    }

    public BlockPos centerPos() {
        return centerPos;
    }

    /**
     * Relocates this location's anchor. <b>Founded hives never call this</b> — their center is fixed at founding
     * because their structures and slab band are anchored to it (see the class doc). It exists solely for an inhibited,
     * single-chunk location whose claim follows its queen as she roams: she has no structures or slab to invalidate, so
     * the anchor can chase her current chunk. The inhibitor follow-chunk migrator is the only caller.
     */
    public void setCenterPos(BlockPos centerPos) {
        this.centerPos = centerPos;
    }

    /**
     * Y of the hive's floor — the elevation the hive was founded at. The slab band is measured from here.
     */
    public int hiveFloorY() {
        // END-STYLE: the slab extends HIGHER AND LOWER from the queen ([stated]) - islands scatter vertically, so
        // the band is centered on her rather than sitting on top of her founding Y.
        if (endStyleHive) {
            return centerPos.getY() - com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.VERTICAL_SLAB_HALF_HEIGHT;
        }
        // \u2b50\u2b50 BUILD-FREE: the slab is CENTRED on the queen, not stacked above her. A mapmaker puts her where
        // the fiction wants her - the reactor room, a mid-level corridor - and the hive has to extend DOWN as well as
        // up or every floor beneath her is outside the hive entirely: no resin, no spawning, no vents. Same shape the
        // End branch above uses, borrowed deliberately; nothing else End-related comes with it.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()) {
            return centerPos.getY() - com.alien.common.gameplay.hive.config.BuildFreeMode.slabHalfHeight();
        }
        return centerPos.getY();
    }

    /**
     * Y of the top of the hive's slab band (exclusive). Floor + {@link #SLAB_HEIGHT}.
     */
    public int hiveCeilingY() {
        if (endStyleHive) {
            return centerPos.getY() + com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.VERTICAL_SLAB_HALF_HEIGHT;
        }
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()) {
            return centerPos.getY() + com.alien.common.gameplay.hive.config.BuildFreeMode.slabHalfHeight();
        }
        return centerPos.getY() + SLAB_HEIGHT;
    }

    /**
     * Sentinel from {@link #standingFloorY}: no standable ground was found in that column (or its chunk is not loaded).
     */
    public static final int NO_GROUND = Integer.MIN_VALUE;

    /**
     * The Y of the FLOOR BLOCK a mob or egg would stand on in this column - the "hive floor" for anything that has to
     * be placed, spawned, teleported or scanned on the ground. Standing height is this plus one.
     * <p>
     * 🚨🚨 WHY THIS EXISTS (Oct 1 build-free audit). In a normal hive {@link #hiveFloorY()} IS the ground: the hive is
     * carved flat at its floor. In build-free mode it is only the BOTTOM OF THE BAND - the queen's Y minus
     * {@code buildFreeSlabHalfHeight} (24 by default) - and nothing is carved, so nothing stands there. About fifteen
     * callers used it as the ground anyway: the founding resin patch was stamped 24 blocks under the queen and she was
     * teleported into the rock to stand on it; egg and jelly clusters wrote tendrils into solid stone at that depth;
     * restocked eggs, successor queens and throne guards spawned inside rock.
     * </p>
     * <p>
     * ⭐ NORMAL AND END HIVES ARE UNCHANGED: this returns {@code hiveFloorY()} exactly. Only build-free looks at the
     * terrain - it searches the column outward from the queen's founding height, alternating down then up, for the
     * nearest cell with a solid top below and two passable, dry blocks for feet and head.
     * </p>
     * <p>
     * ⚠ Never loads a chunk: an unloaded column returns {@link #NO_GROUND}, as does a column with no standable cell in
     * the band. Callers must handle it.
     * </p>
     */
    public int standingFloorY(net.minecraft.world.level.Level level, int x, int z) {
        if (!com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled() || endStyleHive) {
            return hiveFloorY();
        }
        if (!level.hasChunk(x >> 4, z >> 4)) {
            return NO_GROUND;
        }
        var reference = centerPos.getY();
        var reach = com.alien.common.gameplay.hive.config.BuildFreeMode.slabHalfHeight();
        var pos = new BlockPos.MutableBlockPos();
        for (var dy = 0; dy <= reach; dy++) {
            if (isStandingCell(level, pos, x, reference - dy, z)) {
                return reference - dy - 1;
            }
            if (dy > 0 && isStandingCell(level, pos, x, reference + dy, z)) {
                return reference + dy - 1;
            }
        }
        return NO_GROUND;
    }

    /**
     * The floor at the hive's centre - where the throne is, and where anything sent "home" lands. Never
     * {@link #NO_GROUND}: if the centre column has no standable cell, the queen's own founding feet are used, because
     * she demonstrably stood there.
     */
    public int throneFloorY(net.minecraft.world.level.Level level) {
        var found = standingFloorY(level, centerPos.getX(), centerPos.getZ());
        return found == NO_GROUND ? centerPos.getY() - 1 : found;
    }

    private static boolean isStandingCell(net.minecraft.world.level.Level level, BlockPos.MutableBlockPos pos, int x, int feetY, int z) {
        if (feetY - 1 < level.getMinBuildHeight() || feetY + 1 >= level.getMaxBuildHeight()) {
            return false;
        }
        pos.set(x, feetY - 1, z);
        var below = level.getBlockState(pos);
        if (below.getCollisionShape(level, pos).isEmpty() || !below.getFluidState().isEmpty()) {
            return false;
        }
        return isPassable(level, pos.set(x, feetY, z)) && isPassable(level, pos.set(x, feetY + 1, z));
    }

    private static boolean isPassable(net.minecraft.world.level.Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.getCollisionShape(level, pos).isEmpty() && state.getFluidState().isEmpty();
    }

    /**
     * Whether the given world Y falls inside this hive's active slab band (with a small tolerance above and below).
     * Spawning and resin spread should be confined to Ys for which this returns {@code true}, so the hive only operates
     * at its built level rather than throughout the entire claimed chunk column.
     *
     * @param y a world Y coordinate
     * @return true if {@code y} is within [floorY - tolerance, ceilingY + tolerance)
     */
    public boolean withinSlab(int y) {
        return y >= hiveFloorY() - SLAB_TOLERANCE
            && y < hiveCeilingY() + SLAB_TOLERANCE;
    }

    public @Nullable UUID founderId() {
        return founderId;
    }

    public void setFounderId(@Nullable UUID founderId) {
        this.founderId = founderId;
    }

    public long ageInTicks() {
        return ageInTicks;
    }

    public void incrementAge() {
        this.ageInTicks++;
    }

    public long lastGrowthTick() {
        return lastGrowthTick;
    }

    public void setLastGrowthTick(long lastGrowthTick) {
        this.lastGrowthTick = lastGrowthTick;
    }

    public long lastPassiveClaimTick() {
        return lastPassiveClaimTick;
    }

    public void setLastPassiveClaimTick(long lastPassiveClaimTick) {
        this.lastPassiveClaimTick = Math.max(0L, lastPassiveClaimTick);
    }

    public long lastAbstractSpreadTick() {
        return lastAbstractSpreadTick;
    }

    public void setLastAbstractSpreadTick(long lastAbstractSpreadTick) {
        this.lastAbstractSpreadTick = Math.max(0L, lastAbstractSpreadTick);
    }

    /**
     * How long a hive must WAIT before sending another party of the same kind: three Minecraft days.
     * <p>
     * Parties were going out back-to-back, which drained the reserves as fast as the hive could breed them - the
     * population never had a chance to settle, let alone be promoted into warriors and prowlers. A raid should be an
     * event, not a conveyor belt.
     */
    public static final long PARTY_COOLDOWN_TICKS = 3L * 24000L;

    public long lastSurfacePartyTick() {
        return lastSurfacePartyTick;
    }

    public void setLastSurfacePartyTick(long tick) {
        this.lastSurfacePartyTick = Math.max(0L, tick);
    }

    public long lastBiomassPartyTick() {
        return lastBiomassPartyTick;
    }

    public void setLastBiomassPartyTick(long tick) {
        this.lastBiomassPartyTick = Math.max(0L, tick);
    }

    public long lastHostHuntPartyTick() {
        return lastHostHuntPartyTick;
    }

    public void setLastHostHuntPartyTick(long tick) {
        this.lastHostHuntPartyTick = Math.max(0L, tick);
    }

    /** True if {@code lastTick} is still inside the party cooldown. A zero/absent stamp never blocks. */
    public static boolean onPartyCooldown(long lastTick, long currentGameTime) {
        return lastTick > 0L && currentGameTime - lastTick < PARTY_COOLDOWN_TICKS;
    }

    public AbstractSpreadAttemptDebug lastAbstractSpreadAttempt() {
        return lastAbstractSpreadAttempt;
    }

    public void recordAbstractSpreadAttempt(
        long tick,
        String result,
        @Nullable ChunkPos candidateChunk,
        @Nullable HiveLocationId createdLocationId,
        String detail
    ) {
        this.lastAbstractSpreadAttempt = new AbstractSpreadAttemptDebug(tick, result, candidateChunk, createdLocationId, detail);
    }

    public int peakXenomorphCount() {
        return peakXenomorphCount;
    }

    public void setPeakXenomorphCount(int peakXenomorphCount) {
        this.peakXenomorphCount = Math.max(1, peakXenomorphCount);
    }

    public long peakDecayElapsedTicks() {
        return peakDecayElapsedTicks;
    }

    public void setPeakDecayElapsedTicks(long peakDecayElapsedTicks) {
        this.peakDecayElapsedTicks = Math.max(0L, peakDecayElapsedTicks);
    }

    public long evacuatingRemainingTicks() {
        return evacuatingRemainingTicks;
    }

    public void setEvacuatingRemainingTicks(long evacuatingRemainingTicks) {
        this.evacuatingRemainingTicks = Math.max(0L, evacuatingRemainingTicks);
    }

    public long noContactTicksAccrued() {
        return noContactTicksAccrued;
    }

    public void setNoContactTicksAccrued(long noContactTicksAccrued) {
        this.noContactTicksAccrued = Math.max(0L, noContactTicksAccrued);
    }

    public boolean firewallFundAvailable() {
        return firewallFundAvailable;
    }

    public void setFirewallFundAvailable(boolean firewallFundAvailable) {
        this.firewallFundAvailable = firewallFundAvailable;
    }

    public long firewallStableAccruedTicks() {
        return firewallStableAccruedTicks;
    }

    public void setFirewallStableAccruedTicks(long firewallStableAccruedTicks) {
        this.firewallStableAccruedTicks = Math.max(0L, firewallStableAccruedTicks);
    }

    public long firewallBiomassSampleTick() {
        return firewallBiomassSampleTick;
    }

    public void setFirewallBiomassSampleTick(long firewallBiomassSampleTick) {
        this.firewallBiomassSampleTick = firewallBiomassSampleTick;
    }

    public int firewallBiomassSampleValue() {
        return firewallBiomassSampleValue;
    }

    public void setFirewallBiomassSampleValue(int firewallBiomassSampleValue) {
        this.firewallBiomassSampleValue = firewallBiomassSampleValue;
    }

    public long combatRespiteRemainingTicks() {
        return combatRespiteRemainingTicks;
    }

    public boolean isInCombatRespite() {
        return combatRespiteRemainingTicks > 0L;
    }

    public int combatKillsSinceLastRespite() {
        return combatKillsSinceLastRespite;
    }

    public void recordCombatKill(BlockPos playerPos, HiveConfig config) {
        if (isInCombatRespite() || config.combatRespiteKillThreshold() <= 0) {
            return;
        }

        combatKillsSinceLastRespite = Math.max(0, combatKillsSinceLastRespite) + 1;
        if (combatKillsSinceLastRespite < config.combatRespiteKillThreshold()) {
            return;
        }

        combatKillsSinceLastRespite = 0;
        combatRespiteRemainingTicks = respiteDurationTicks(playerPos, config);
    }

    private long respiteDurationTicks(BlockPos playerPos, HiveConfig config) {
        var min = Math.max(0L, config.combatRespiteMinTicks());
        var max = Math.max(min, config.combatRespiteMaxTicks());
        if (max <= min) {
            return min;
        }

        var centerChunkRadiusBlocks = 16.0;
        var outerRadiusBlocks = Math.max(centerChunkRadiusBlocks + 1.0, config.bossBarDisplayRadiusBlocks());
        var distance = Math.sqrt(playerPos.distSqr(centerPos));
        var normalized = (distance - centerChunkRadiusBlocks) / (outerRadiusBlocks - centerChunkRadiusBlocks);
        normalized = Math.max(0.0, Math.min(1.0, normalized));
        return Math.round(min + (max - min) * normalized);
    }

    public long locationNumber() {
        return locationNumber;
    }

    public void setLocationNumber(long locationNumber) {
        this.locationNumber = locationNumber;
    }

    public long queenlessMaturationLastAdvanceTick() {
        return queenlessMaturationLastAdvanceTick;
    }

    public void setQueenlessMaturationLastAdvanceTick(long tick) {
        this.queenlessMaturationLastAdvanceTick = tick;
    }

    public @Nullable UUID queenlessLeaderSnapshot() {
        return queenlessLeaderSnapshot;
    }

    public void setQueenlessLeaderSnapshot(@Nullable UUID uuid) {
        this.queenlessLeaderSnapshot = uuid;
    }

    public int biomass() {
        return biomass;
    }

    /**
     * Whether this location's founding queen has become reproductive (created her ovipositor / begun laying). Until
     * this is true, the hive should not spend biomass on expansion (chunk claims) so it can accumulate the ovipositor
     * cost instead of bankrupting itself growing. Set once, persists. See the founding-priority design.
     */
    public boolean reproductiveEstablished() {
        return reproductiveEstablished;
    }

    public void setReproductiveEstablished(boolean value) {
        this.reproductiveEstablished = value;
    }

    /** Whether this location is an inhibited (severed, contained-breeder) claim with all hive autonomy suppressed. */
    public boolean isInhibited() {
        return inhibited;
    }

    /**
     * ⭐⭐ FOUNDED BY A FORCED EMPRESS — a player fed a royal jelly block to an empress rather than waiting for one to
     * emerge naturally.
     * <p>
     * [stated] the whole point is impatience: "these idiots dont have paitence for it", so the mode is deliberately
     * FASTER rather than merely allowed — the founding core digs at double speed and its royal chamber costs no carving
     * biomass.
     * </p>
     * <p>
     * ⚠ PERSISTED, because both concessions apply for the life of the founding dig, which easily spans a session. A
     * flag that reset on reload would silently drop her back to natural pace halfway through and look like the feature
     * had stopped working.
     * </p>
     */
    public boolean isForcedEmpressFounding() {
        return forcedEmpressFounding;
    }

    public void setForcedEmpressFounding(boolean value) {
        this.forcedEmpressFounding = value;
    }

    /**
     * ⭐⭐⭐ HER QUEEN IS BECOMING AN EMPRESS. NOT CAPTURED, NOT KILLED — CHANGING.
     * <p>
     * [stated] "this would probably be a new marker instead of captured or killed as evolving so the hive knows shes
     * changing and not try to replace her."
     * </p>
     * <p>
     * \u26a0 WHAT IT ACTUALLY GUARDS, HONESTLY. {@code QueenSuccessionTask} counts LOADED queens
     * ({@code countCaste(location, QUEENS) > 0}) and the molting queen is still a live QUEENS-tagged entity right up to
     * {@code queen.discard()} at completion \u2014 at which point the empress replaces her, and empresses are nested
     * inside the QUEENS tag too. So succession does NOT currently misfire, and this flag is not load-bearing for it.
     * </p>
     * <p>
     * \u2b50 IT IS AN EXPLICIT SIGNAL, WHICH IS WHY IT IS WORTH HAVING ANYWAY. [stated] "so the hive knows shes
     * changing and not try to replace her." Today the hive is protected by an ACCIDENT of entity lifetime \u2014 that
     * she happens to stay loaded and happens to be replaced in the same tick. Any future change to when the old entity
     * is discarded would open exactly the window he is worried about, silently, and only for players who evolve a
     * queen. A named flag is what lets that be checked rather than rediscovered.
     * </p>
     * <p>
     * \u26a0 PERSISTED, because the molt easily spans a save.
     * </p>
     */
    public boolean isQueenEvolving() {
        return queenEvolving;
    }

    public void setQueenEvolving(boolean value) {
        this.queenEvolving = value;
    }

    /** See {@link #sittingEmpressId}. */
    public @Nullable UUID sittingEmpressId() {
        return sittingEmpressId;
    }

    public void setSittingEmpressId(@Nullable UUID value) {
        this.sittingEmpressId = value;
    }

    /** Whether an empress currently holds this hive's throne. Answerable with nothing loaded. */
    public boolean hasSittingEmpress() {
        return sittingEmpressId != null;
    }

    public void setInhibited(boolean value) {
        this.inhibited = value;
    }

    public void setBiomass(int biomass) {
        this.biomass = Math.max(0, biomass);
    }

    public int royalJelly() {
        return royalJelly;
    }

    public void setRoyalJelly(int royalJelly) {
        this.royalJelly = Math.max(0, royalJelly);
    }

    public int scourgeJelly() {
        return scourgeJelly;
    }

    public void setScourgeJelly(int scourgeJelly) {
        this.scourgeJelly = Math.max(0, scourgeJelly);
    }

    /** Live mutable list of captured, unhoused harvest spawners (their converted monster types). */
    public java.util.List<EntityType<?>> pendingHarvestSpawners() {
        return pendingHarvestSpawners;
    }

    public long royalJellyAccumulator() {
        return royalJellyAccumulator;
    }

    public void setRoyalJellyAccumulator(long value) {
        this.royalJellyAccumulator = Math.max(0L, value);
    }

    public long queenScourgeAccumulator() {
        return queenScourgeAccumulator;
    }

    public void setQueenScourgeAccumulator(long value) {
        this.queenScourgeAccumulator = Math.max(0L, value);
    }

    public long harbingerScourgeAccumulator() {
        return harbingerScourgeAccumulator;
    }

    public void setHarbingerScourgeAccumulator(long value) {
        this.harbingerScourgeAccumulator = Math.max(0L, value);
    }

    public Set<ChunkPos> claimedChunks() {
        return claimedChunks;
    }

    /**
     * SIEGE CLOCK. [stated] territory attrition happens "during combat or post combat ... it needs to be prolonged
     * combat for a long duration over 15 minutes or so of active combat/aggro with a player or enemy faction" - not as
     * a background tax, and not from brief surface skirmishes. Members record qualifying hits here (see the hurt hook
     * in the Alien entity base); PopulationPressureDecayTask turns recent hits into accumulated siege time and only
     * shaves territory while the accumulated clock is past the threshold.
     */
    public long lastCombatDamageTick() {
        return lastCombatDamageTick;
    }

    /**
     * A war that has been decided on but has not started. {@code slabsMeet} picks which rule governs the wait: the
     * three-day grace when the two hives build into the same band, or the fifty-member threshold when they merely share
     * ground at different levels. {@code extensions} counts the three-day reprieves a levelled pact has already been
     * granted while waiting for both sides to reach fifty - [stated] after two, the war starts regardless.
     */
    public record PendingWar(
        long sinceTick,
        boolean slabsMeet,
        int extensions
    ) {}

    /** Rivals this hive is headed for war with, and the terms of each wait. */
    public Map<ResourceLocation, PendingWar> pendingWars() {
        return pendingWars;
    }

    /** True once this hive has been beaten in a war: no crowning, no empress rescue, it is left to die. */
    public boolean hasLostAWar() {
        return lostAWar;
    }

    /** True once the queen has fallen mid-war: everyone fights at +25% and the queen's bank is on the table. */
    public boolean isInLastStand() {
        return lastStand;
    }

    /** Raises or clears the last stand. Cleared when the war ends, so a surviving hive is not permanently buffed. */
    public void setLastStand(boolean lastStand) {
        this.lastStand = lastStand;
    }

    /** Marks the defeat. One-way - a hive does not un-lose a war. */
    public void markLostAWar() {
        this.lostAWar = true;
    }

    /** True while construction is halted so this hive can rebuild its numbers before a war it is losing on paper. */
    public boolean isBuildFrozenForWarPrep() {
        return buildFrozenForWarPrep;
    }

    public void setBuildFrozenForWarPrep(boolean frozen) {
        this.buildFrozenForWarPrep = frozen;
    }

    /** Every hive location this one is at war with, by faction id. Mutating this directly skips the announcements. */
    public java.util.Set<ResourceLocation> warEnemies() {
        return warEnemies;
    }

    /** True while at least one war is open. Suppresses banking, despawns and contest flips for the duration. */
    public boolean isAtWar() {
        return !warEnemies.isEmpty();
    }

    public boolean isAtWarWith(ResourceLocation enemyLocationId) {
        return warEnemies.contains(enemyLocationId);
    }

    /** Game time the current war opened; zero at peace. */
    public long warStartedTick() {
        return warStartedTick;
    }

    /** Records a new enemy. Returns true only the FIRST time this enemy is added, so callers announce once. */
    public boolean addWarEnemy(ResourceLocation enemyLocationId, long gameTime) {
        if (!warEnemies.add(enemyLocationId)) {
            return false;
        }
        if (warStartedTick == 0L) {
            warStartedTick = gameTime;
        }
        return true;
    }

    /** Drops an enemy. Returns true if this hive was actually at war with them; clears the clock at peace. */
    public boolean removeWarEnemy(ResourceLocation enemyLocationId) {
        if (!warEnemies.remove(enemyLocationId)) {
            return false;
        }
        if (warEnemies.isEmpty()) {
            warStartedTick = 0L;
        }
        return true;
    }

    public void recordCombatDamage(long gameTime) {
        this.lastCombatDamageTick = Math.max(this.lastCombatDamageTick, gameTime);
    }

    public long siegeCombatTicks() {
        return siegeCombatTicks;
    }

    public void setSiegeCombatTicks(long value) {
        this.siegeCombatTicks = Math.max(0L, value);
    }

    public Map<ChunkPos, Long> chunkClaimTicks() {
        return chunkClaimTicks;
    }

    public Set<ChunkPos> decoratedChunks() {
        return decoratedChunks;
    }

    // --- Phase 2 structure scaffolding accessors (additive; no behavior yet) ---

    public Map<ChunkPos, HiveStructureRole> structureRoleByChunk() {
        return structureRoleByChunk;
    }

    public Map<ChunkPos, String> structurePieceByChunk() {
        return structurePieceByChunk;
    }

    /** Finished pieces by origin chunk - the upkeep pass's work list. */
    public Map<ChunkPos, BuiltPlacement> builtPlacements() {
        return builtPlacements;
    }

    /** Records a completed stamp so the upkeep pass can rebuild it later. */
    public void recordBuiltPlacement(ChunkPos originChunk, String pieceId, Rotation rotation) {
        builtPlacements.put(originChunk, new BuiltPlacement(pieceId, rotation));
    }

    public Set<FrontierSocket> frontierSockets() {
        return frontierSockets;
    }

    /**
     * Whether a build is mid-carve - true from commission until {@code finalizePlacement} runs at completion, and ALSO
     * while a loaded-but-unhydrated site tag is pending. {@code HiveRouter.route} gates on this: a mid-carve piece
     * exposes no doorways, so there is nothing new to route (design §8.3/§8.4).
     */
    public boolean hasActiveCarveSite() {
        return activeCarveSite != null || pendingCarveSiteTag != null;
    }

    public com.alien.common.gameplay.hive.structure.carve.@Nullable CarveSite activeCarveSite() {
        return activeCarveSite;
    }

    /** Sets (or, with null, clears) the active build. Clearing also drops any pending loaded-but-unhydrated tag. */
    public void setActiveCarveSite(com.alien.common.gameplay.hive.structure.carve.@Nullable CarveSite site) {
        this.activeCarveSite = site;
        this.pendingCarveSiteTag = null;
    }

    /** The raw NBT of a site loaded from disk, awaiting first-tick hydration by {@code CarveSiteWork}. */
    public @Nullable CompoundTag pendingCarveSiteTag() {
        return pendingCarveSiteTag;
    }

    /**
     * FACTUAL construction starvation (design §6, step 4): true only while the active build's last resin payment
     * actually bounced. Discretionary spends (expansion claims, caste purchases) check this and stand aside so incoming
     * biomass finishes the frozen build first. False when nothing is building, while a build is merely in progress and
     * paying fine, and for the few seconds after a reload before the site re-attempts its first fill.
     */
    public boolean isConstructionStarved() {
        return activeCarveSite != null && activeCarveSite.isStarved();
    }

    /**
     * Role of a chunk, or {@link HiveStructureRole#UNASSIGNED} if no role has been assigned (e.g. a plain claimed
     * chunk, or a hive founded before structure state existed).
     */
    public HiveStructureRole structureRole(ChunkPos chunk) {
        return structureRoleByChunk.getOrDefault(chunk, HiveStructureRole.UNASSIGNED);
    }

    /**
     * Assigns a chunk's structure role and the template piece occupying it. Pass a null/blank pieceId to record only
     * the role (e.g. a part chunk whose piece is tracked on the center).
     */
    public void assignStructure(ChunkPos chunk, HiveStructureRole role, @Nullable String pieceId) {
        structureRoleByChunk.put(chunk, role);
        if (pieceId != null && !pieceId.isBlank()) {
            structurePieceByChunk.put(chunk, pieceId);
        }
    }

    public HiveLocationReserves localReserves() {
        return localReserves;
    }

    /**
     * Live mutable list of in-flight parties. Callers should treat this as append/remove-and-save, same as
     * {@code Convoy#convoys}.
     */
    public java.util.List<com.alien.common.gameplay.hive.party.HiveParty> parties() {
        return parties;
    }

    /** Live mutable map of per-player attack-retribution campaigns. */
    public java.util.Map<UUID, com.alien.common.gameplay.hive.party.AttackCampaign> attackCampaigns() {
        return attackCampaigns;
    }

    /** First-seen tick per player, oldest entry = who found this place first. */
    public java.util.Map<UUID, Long> territoryVisits() {
        return territoryVisits;
    }

    /** Thirty Minecraft days. Long enough to be a grudge, short enough not to be a census. */
    private static final long TERRITORY_VISIT_MEMORY_TICKS = 24000L * 30L;

    /** How often the ledger is actually swept. The memory is measured in days; the sweep need not be per-visit. */
    private static final long TERRITORY_VISIT_PRUNE_INTERVAL_TICKS = 1200L;

    private long lastVisitPruneTick = Long.MIN_VALUE;

    /**
     * Records a first visit, and forgets the ones old enough not to matter.
     * <p>
     * Later visits deliberately do NOT overwrite the first - the hive remembers when you first turned up, which is what
     * makes this an order of arrival. But without the age-out it was an unbounded ledger: every player who ever stepped
     * inside, kept forever and written to the region file on every save. On a long-running server that grows without
     * limit for no benefit, since nothing consults a visit from months ago.
     */
    public void recordTerritoryVisit(UUID playerId, long tick) {
        territoryVisits.putIfAbsent(playerId, tick);

        // The sweep is O(entries) and this is called for EVERY player standing in territory on every aggro pass, so
        // running it each time was quietly quadratic on a busy hive. Once a minute is ample for a thirty-day memory.
        if (tick - lastVisitPruneTick < TERRITORY_VISIT_PRUNE_INTERVAL_TICKS) {
            return;
        }
        lastVisitPruneTick = tick;

        var cutoff = tick - TERRITORY_VISIT_MEMORY_TICKS;
        if (cutoff > 0) {
            territoryVisits.values().removeIf(firstSeen -> firstSeen < cutoff);
        }
    }

    public @Nullable UUID grudgePlayerId() {
        return grudgePlayerId;
    }

    public void setGrudgePlayerId(@Nullable UUID grudgePlayerId) {
        this.grudgePlayerId = grudgePlayerId;
    }

    public @Nullable com.alien.common.gameplay.hive.party.RescueCampaign rescueCampaign() {
        return rescueCampaign;
    }

    public void setRescueCampaign(@Nullable com.alien.common.gameplay.hive.party.RescueCampaign rescueCampaign) {
        this.rescueCampaign = rescueCampaign;
    }

    public HiveLocationLeadership leadership() {
        return leadership;
    }

    public com.alien.common.gameplay.hive.vent.HiveVentManager ventManager() {
        return ventManager;
    }

    public Map<EntityType<?>, Set<UUID>> knownMembersByType() {
        return knownMembersByType;
    }

    public Map<EntityType<?>, Set<UUID>> loadedMembersByType() {
        return loadedMembersByType;
    }

    /**
     * Returns the boss bar if one has been constructed (only after the first {@link #tick}). Null is OK and meaningful:
     * a location that has never ticked yet has no live bar.
     */
    public @Nullable HiveLocationBossBar bossBar() {
        return bossBar;
    }

    public @Nullable HiveLocationRemovalReason removalReason() {
        return removalReason;
    }

    public void setRemovalReason(@Nullable HiveLocationRemovalReason removalReason) {
        this.removalReason = removalReason;
    }

    /** See the {@code empressInfluenced} field javadoc. Written only by EmpressInfluenceSync. */
    public boolean isEmpressInfluenced() {
        return empressInfluenced;
    }

    public void setEmpressInfluenced(boolean empressInfluenced) {
        this.empressInfluenced = empressInfluenced;
    }

    /** Times an empress has refilled this hive's firewall fund. See the field javadoc. */
    public int empressRescuesReceived() {
        return empressRescuesReceived;
    }

    public void setEmpressRescuesReceived(int empressRescuesReceived) {
        this.empressRescuesReceived = Math.max(0, empressRescuesReceived);
    }

    /** Lifetime count of daughter hives seeded from here. See the field javadoc. */
    public int daughterHivesFounded() {
        return daughterHivesFounded;
    }

    public void setDaughterHivesFounded(int daughterHivesFounded) {
        this.daughterHivesFounded = Math.max(0, daughterHivesFounded);
    }

    /**
     * Game time the last daughter promotion started, or 0 if this hive has never raised one.
     * <p>
     * [stated] "7 day cool down between daughter queen partys". Kept SEPARATE from the shared spread clock
     * ({@link #lastAbstractSpreadTick()}): that one exists so the abstract and visible halves of spreading cannot both
     * count the same daughter, and it is measured in real minutes. This one is the DESIGN pacing between a hive's two
     * lifetime daughters, and it is measured in Minecraft days.
     * </p>
     */
    public long lastDaughterFoundedTick() {
        return lastDaughterFoundedTick;
    }

    public void setLastDaughterFoundedTick(long lastDaughterFoundedTick) {
        this.lastDaughterFoundedTick = Math.max(0L, lastDaughterFoundedTick);
    }

    /** See the {@code exiled} field javadoc - an exiled empress remnant, alive but no longer counted. */
    public boolean isExiled() {
        return exiled;
    }

    public void setExiled(boolean exiled) {
        this.exiled = exiled;
    }

    public boolean isAlive() {
        return removalReason == null;
    }

    /**
     * Per-server-tick driver. Looks up the owning lineage, lazy-inits the boss bar on first call, then drives leader
     * pick → boss bar update → reserve top-up. Phase 3 stops here; later phases append biomass income, claim attempts,
     * convoy interactions, etc.
     */
    /** [stated] Oct 20 - ticks left on the hive-wide burnt-resin repair cooldown (0 = none). */
    public int burnRepairCooldownTicks() {
        return burnRepairCooldownTicks;
    }

    public void setBurnRepairCooldownTicks(int ticks) {
        burnRepairCooldownTicks = Math.max(0, ticks);
    }

    public void tick(MinecraftServer server, LineageFactionData lineage) {
        decayCombatRespite();
        leadership.pickBestLeader(loadedMembersByType);

        if (bossBar == null) {
            bossBar = new HiveLocationBossBar(this, lineage.variant(), () -> HiveLocationRegistry.INSTANCE.config());
        }

        bossBar.tick(server, lineage.variant(), lineage);

        tickStructureUpkeep(server);

        // Phase 3 leaves reserve top-up empty here. Phase 4 will hook the
        // periodic outer-edge top-up from HIVE_REDESIGN_05_RESERVES.md § 3 row 3.
    }

    /**
     * Hive upkeep: keeps finished pieces matching the shape they were built as - walls repaired, air cells clear of
     * intruding blocks, interiors dry. Everything a piece is stamped with is only correct at the instant of the stamp;
     * afterwards liquids seep in, terrain falls, and players can wall off a corridor the routing layer still believes
     * is open - which is how good nursery beds end up reading as unreachable.
     * <p>
     * One built piece per beat, round-robin, loaded chunks only, so the cost never lands on a single tick. It repeats
     * indefinitely: if a lava source is still feeding a room the next cycle simply clears it again, which is the
     * intended "keep draining until it is sealed" behaviour.
     * <p>
     * See {@code HiveStructureUpkeep} for what is preserved rather than cleared (jelly vats, resin).
     */
    /**
     * Reports a block break inside this hive so the damaged piece is scanned within a second or so.
     * <p>
     * Bounded at {@link #MAX_FLAGGED_BREACH_CHUNKS}: one nuke can break a million blocks, and an unbounded set would
     * turn a crater into a memory leak. Overflow simply falls back to the cursor sweep, which is what used to handle
     * everything anyway.
     * </p>
     */
    public void flagBreachAt(BlockPos pos) {
        flagBreachAt(pos, null);
    }

    /**
     * Records a broken hive block, remembering WHAT was there so it can simply be put back.
     * <p>
     * 🚨🚨 CORRIDOR RESIN COULD NOT BE REPAIRED AT ALL. Only the chunk was recorded, and upkeep repairs by re-stamping
     * a STRUCTURE PIECE - so a chunk that resolved to no placement was flagged and then silently dropped. Rooms healed;
     * the tunnels between them never did, and a hole punched into a corridor stayed open forever.
     * </p>
     * <p>
     * ⭐ REMEMBERING THE BLOCK IS WHAT MAKES THIS CHEAP. There is no scan, no template diff and no volume search: the
     * break already tells us the exact position and the exact state, so the repair is a map lookup and one setBlock.
     * Cost is proportional to blocks actually broken, not to hive size - which is the opposite of how the old placement
     * scan behaved.
     * </p>
     * <p>
     * ⚠ BOUNDED at {@link #MAX_FLAGGED_BREACH_CELLS}, and oldest-first: one nuke can break a million blocks, and an
     * unbounded map would be a memory leak with a detonator attached.
     * </p>
     */
    public void flagBreachAt(BlockPos pos, @Nullable net.minecraft.world.level.block.state.BlockState brokenState) {
        if (!builtPlacements.isEmpty() && flaggedBreachChunks.size() < MAX_FLAGGED_BREACH_CHUNKS) {
            flaggedBreachChunks.add(new ChunkPos(pos));
        }

        if (brokenState == null) {
            return;
        }

        if (flaggedBreachCells.size() >= MAX_FLAGGED_BREACH_CELLS) {
            var oldest = flaggedBreachCells.keySet().iterator();

            if (oldest.hasNext()) {
                oldest.next();
                oldest.remove();
            }
        }

        flaggedBreachCells.put(pos.immutable(), brokenState);
    }

    /** Broken hive blocks awaiting restoration, in break order. */
    public java.util.Map<BlockPos, net.minecraft.world.level.block.state.BlockState> flaggedBreachCells() {
        return flaggedBreachCells;
    }

    private void tickStructureUpkeep(MinecraftServer server) {
        // Repair crews beat faster than the detector: steering, gait and progress need a 1-second cadence even
        // though new damage is only LOOKED for every UPKEEP_INTERVAL_TICKS.
        if (ageInTicks % com.alien.common.gameplay.hive.structure.HiveBreachRepair.TICK_INTERVAL == 0 && !builtPlacements.isEmpty()) {
            var repairLevel = server.getLevel(dimension);
            if (repairLevel != null) {
                com.alien.common.gameplay.hive.structure.HiveBreachRepair.tick(repairLevel, this);
            }
        }
        // FAST LANE: a reported break is scanned on the repair beat, not the slow cursor beat, so a hole is noticed in
        // about a second regardless of how many pieces the hive has.
        if (
            ageInTicks % com.alien.common.gameplay.hive.structure.HiveBreachRepair.TICK_INTERVAL == 0
                && !flaggedBreachChunks.isEmpty()
        ) {
            var flagged = flaggedBreachChunks.iterator();
            var damagedChunk = flagged.next();
            flagged.remove();

            var flaggedLevel = server.getLevel(dimension);
            if (flaggedLevel != null) {
                var flaggedPlacement = builtPlacements.get(damagedChunk);
                if (flaggedPlacement != null) {
                    com.alien.common.gameplay.hive.structure.HiveStructureUpkeep
                        .tickPiece(flaggedLevel, this, damagedChunk, flaggedPlacement);
                }
            }
        }

        if (ageInTicks % UPKEEP_INTERVAL_TICKS != 0) {
            return;
        }
        if (builtPlacements.isEmpty()) {
            return;
        }
        var level = server.getLevel(dimension);
        if (level == null) {
            return;
        }
        var origins = new java.util.ArrayList<>(builtPlacements.keySet());
        if (upkeepCursor >= origins.size()) {
            upkeepCursor = 0;
        }
        var origin = origins.get(upkeepCursor++);
        var placement = builtPlacements.get(origin);
        if (placement == null) {
            return;
        }
        com.alien.common.gameplay.hive.structure.HiveStructureUpkeep.tickPiece(level, this, origin, placement);
    }

    private void decayCombatRespite() {
        if (combatRespiteRemainingTicks > 0L) {
            combatRespiteRemainingTicks--;
        }
    }

    /**
     * Drops every player from this location's boss bar, without tearing the bar down.
     * <p>
     * ⚠ For a location that has DIED but not yet been unregistered: its age stops advancing, so the bar's own
     * visibility re-evaluation never runs again and the viewers would otherwise be stuck watching a dead hive.
     * </p>
     */
    public void dropBossBarViewers() {
        if (bossBar != null) {
            bossBar.onRemoved();
        }
    }

    /** Called by the registry when this location is unregistered (lineage absorbed or location death). */
    public void onUnregistered() {
        if (bossBar != null) {
            bossBar.onRemoved();
            bossBar = null;
        }
    }

    public CompoundTag save() {
        var tag = new CompoundTag();

        tag.putString(NBT_ID, id.value().toString());
        tag.putString(NBT_LINEAGE_FACTION_ID, lineageFactionId.toString());
        tag.putString(NBT_DIMENSION, dimension.location().toString());

        var centerComponents = new int[] { centerPos.getX(), centerPos.getY(), centerPos.getZ() };
        tag.putIntArray(NBT_CENTER_POS, centerComponents);

        if (founderId != null) {
            tag.putUUID(NBT_FOUNDER_ID, founderId);
        }

        tag.putLong(NBT_AGE_IN_TICKS, ageInTicks);
        tag.putLong(NBT_LAST_GROWTH_TICK, lastGrowthTick);
        if (lastPassiveClaimTick > 0L) {
            tag.putLong(NBT_LAST_PASSIVE_CLAIM_TICK, lastPassiveClaimTick);
        }
        if (lastAbstractSpreadTick > 0L) {
            tag.putLong(NBT_LAST_ABSTRACT_SPREAD_TICK, lastAbstractSpreadTick);
        }
        if (lastSurfacePartyTick > 0L) {
            tag.putLong(NBT_LAST_SURFACE_PARTY_TICK, lastSurfacePartyTick);
        }
        if (lastBiomassPartyTick > 0L) {
            tag.putLong(NBT_LAST_BIOMASS_PARTY_TICK, lastBiomassPartyTick);
        }
        if (lastHostHuntPartyTick > 0L) {
            tag.putLong(NBT_LAST_HOST_HUNT_PARTY_TICK, lastHostHuntPartyTick);
        }
        if (lastAbstractSpreadAttempt.tick() >= 0L) {
            tag.put(NBT_LAST_ABSTRACT_SPREAD_ATTEMPT, lastAbstractSpreadAttempt.save());
        }
        tag.putInt(NBT_PEAK_XENOMORPH_COUNT, peakXenomorphCount);
        tag.putLong(NBT_PEAK_DECAY_ELAPSED, peakDecayElapsedTicks);
        tag.putLong(NBT_EVACUATING_REMAINING, evacuatingRemainingTicks);
        if (noContactTicksAccrued > 0L) {
            tag.putLong(NBT_NO_CONTACT_TICKS_ACCRUED, noContactTicksAccrued);
        }
        if (exiled) {
            tag.putBoolean(NBT_EXILED, true);
        }
        if (daughterHivesFounded > 0) {
            tag.putInt(NBT_DAUGHTER_HIVES_FOUNDED, daughterHivesFounded);
        }
        if (lastDaughterFoundedTick > 0L) {
            tag.putLong(NBT_LAST_DAUGHTER_FOUNDED_TICK, lastDaughterFoundedTick);
        }
        if (empressRescuesReceived > 0) {
            tag.putInt(NBT_EMPRESS_RESCUES_RECEIVED, empressRescuesReceived);
        }
        // Only persist when it deviates from the fresh-location default (available, nothing accrued, no sample yet) —
        // keeps untouched locations' NBT unchanged, matching the sibling fields' save-if-nonzero convention.
        if (!firewallFundAvailable) {
            tag.putBoolean(NBT_FIREWALL_FUND_AVAILABLE, false);
        }
        if (firewallStableAccruedTicks > 0L) {
            tag.putLong(NBT_FIREWALL_STABLE_ACCRUED_TICKS, firewallStableAccruedTicks);
        }
        if (firewallBiomassSampleTick != Long.MIN_VALUE) {
            tag.putLong(NBT_FIREWALL_BIOMASS_SAMPLE_TICK, firewallBiomassSampleTick);
            tag.putInt(NBT_FIREWALL_BIOMASS_SAMPLE_VALUE, firewallBiomassSampleValue);
        }
        if (combatRespiteRemainingTicks > 0L) {
            tag.putLong(NBT_COMBAT_RESPITE_REMAINING_TICKS, combatRespiteRemainingTicks);
        }
        if (combatKillsSinceLastRespite > 0) {
            tag.putInt(NBT_COMBAT_KILLS_SINCE_LAST_RESPITE, combatKillsSinceLastRespite);
        }
        if (locationNumber >= 0) {
            tag.putLong(NBT_LOCATION_NUMBER, locationNumber);
        }
        if (queenlessMaturationLastAdvanceTick != Long.MIN_VALUE) {
            tag.putLong(NBT_QUEENLESS_MATURATION_LAST_ADVANCE, queenlessMaturationLastAdvanceTick);
        }
        if (queenlessLeaderSnapshot != null) {
            tag.putUUID(NBT_QUEENLESS_LEADER_SNAPSHOT, queenlessLeaderSnapshot);
        }
        tag.putInt(NBT_BIOMASS, biomass);
        tag.putBoolean(NBT_REPRODUCTIVE_ESTABLISHED, reproductiveEstablished);
        tag.putBoolean(NBT_INHIBITED, inhibited);
        tag.putBoolean(NBT_FORCED_EMPRESS, forcedEmpressFounding);
        tag.putBoolean(NBT_QUEEN_EVOLVING, queenEvolving);
        if (sittingEmpressId != null) {
            tag.putUUID(NBT_SITTING_EMPRESS, sittingEmpressId);
        }
        if (royalJelly > 0) {
            tag.putInt(NBT_ROYAL_JELLY, royalJelly);
        }
        if (scourgeJelly > 0) {
            tag.putInt(NBT_SCOURGE_JELLY, scourgeJelly);
        }
        if (!pendingHarvestSpawners.isEmpty()) {
            var pendingHarvestTag = new ListTag();
            for (var type : pendingHarvestSpawners) {
                pendingHarvestTag.add(
                    net.minecraft.nbt.StringTag.valueOf(
                        net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(type).toString()
                    )
                );
            }
            tag.put(NBT_PENDING_HARVEST_SPAWNERS, pendingHarvestTag);
        }
        if (royalJellyAccumulator > 0L) {
            tag.putLong(NBT_ROYAL_JELLY_ACCUMULATOR, royalJellyAccumulator);
        }
        if (queenScourgeAccumulator > 0L) {
            tag.putLong(NBT_QUEEN_SCOURGE_ACCUMULATOR, queenScourgeAccumulator);
        }
        if (harbingerScourgeAccumulator > 0L) {
            tag.putLong(NBT_HARBINGER_SCOURGE_ACCUMULATOR, harbingerScourgeAccumulator);
        }

        if (lastCombatDamageTick > 0L) {
            tag.putLong(NBT_LAST_COMBAT_DAMAGE_TICK, lastCombatDamageTick);
            tag.putLong(NBT_END_PURE_BANK_SINCE_MILLIS, endPureBankSinceMillis);
            tag.putLongArray(NBT_END_WORKER_VENTED_CHUNKS, endWorkerVentedChunks.stream().mapToLong(Long::longValue).toArray());
        }
        // Nov 8 - saved unconditionally: inside the combat block above, an End-style hive that had never fought lost
        // this flag on every save.
        tag.putBoolean(NBT_END_STYLE_HIVE, endStyleHive);
        tag.putBoolean(NBT_FOUND_IN_PLACE, foundInPlace);
        if (!supportPillarChunks.isEmpty()) {
            tag.putLongArray(NBT_SUPPORT_PILLAR_CHUNKS, supportPillarChunks.stream().mapToLong(Long::longValue).toArray());
        }
        if (siegeCombatTicks > 0L) {
            tag.putLong(NBT_SIEGE_COMBAT_TICKS, siegeCombatTicks);
        }
        if (buildFrozenForWarPrep) {
            tag.putBoolean(NBT_BUILD_FROZEN_FOR_WAR_PREP, true);
        }
        if (lostAWar) {
            tag.putBoolean(NBT_LOST_A_WAR, true);
        }
        if (lastStand) {
            tag.putBoolean(NBT_LAST_STAND, true);
        }
        if (!pendingWars.isEmpty()) {
            var pendingTag = new ListTag();
            for (var entry : pendingWars.entrySet()) {
                var pendingEntry = new CompoundTag();
                pendingEntry.putString(NBT_PENDING_WAR_ENEMY, entry.getKey().toString());
                pendingEntry.putLong(NBT_PENDING_WAR_SINCE, entry.getValue().sinceTick());
                pendingEntry.putBoolean(NBT_PENDING_WAR_SLABS_MEET, entry.getValue().slabsMeet());
                pendingEntry.putInt(NBT_PENDING_WAR_EXTENSIONS, entry.getValue().extensions());
                pendingTag.add(pendingEntry);
            }
            tag.put(NBT_PENDING_WARS, pendingTag);
        }
        if (!warEnemies.isEmpty()) {
            var warTag = new ListTag();
            for (var enemy : warEnemies) {
                warTag.add(net.minecraft.nbt.StringTag.valueOf(enemy.toString()));
            }
            tag.put(NBT_WAR_ENEMIES, warTag);
            tag.putLong(NBT_WAR_STARTED_TICK, warStartedTick);
        }

        var claimedTag = new ListTag();
        var claimTicksTag = new ListTag();

        for (var chunk : claimedChunks) {
            var chunkTag = new CompoundTag();
            chunkTag.putInt("X", chunk.x);
            chunkTag.putInt("Z", chunk.z);
            claimedTag.add(chunkTag);

            var claimedAt = chunkClaimTicks.getOrDefault(chunk, 0L);
            var ticksTag = new CompoundTag();
            ticksTag.putInt("X", chunk.x);
            ticksTag.putInt("Z", chunk.z);
            ticksTag.putLong("Tick", claimedAt);
            claimTicksTag.add(ticksTag);
        }

        tag.put(NBT_CLAIMED_CHUNKS, claimedTag);
        tag.put(NBT_CHUNK_CLAIM_TICKS, claimTicksTag);

        var decoratedTag = new ListTag();
        for (var chunk : decoratedChunks) {
            var chunkTag = new CompoundTag();
            chunkTag.putInt("X", chunk.x);
            chunkTag.putInt("Z", chunk.z);
            decoratedTag.add(chunkTag);
        }
        tag.put(NBT_DECORATED_CHUNKS, decoratedTag);

        // Phase 2 structure scaffolding: per-chunk role + piece, and frontier sockets.
        var rolesTag = new ListTag();
        for (var entry : structureRoleByChunk.entrySet()) {
            var entryTag = new CompoundTag();
            entryTag.putInt("X", entry.getKey().x);
            entryTag.putInt("Z", entry.getKey().z);
            entryTag.putString("Role", entry.getValue().name());
            rolesTag.add(entryTag);
        }
        tag.put(NBT_STRUCTURE_ROLES, rolesTag);

        var piecesTag = new ListTag();
        for (var entry : structurePieceByChunk.entrySet()) {
            var entryTag = new CompoundTag();
            entryTag.putInt("X", entry.getKey().x);
            entryTag.putInt("Z", entry.getKey().z);
            entryTag.putString("Piece", entry.getValue());
            piecesTag.add(entryTag);
        }
        tag.put(NBT_STRUCTURE_PIECES, piecesTag);

        var builtTag = new ListTag();
        for (var entry : builtPlacements.entrySet()) {
            var entryTag = new CompoundTag();
            entryTag.putInt("X", entry.getKey().x);
            entryTag.putInt("Z", entry.getKey().z);
            entryTag.putString("Piece", entry.getValue().pieceId());
            entryTag.putString("Rot", entry.getValue().rotation().name());
            builtTag.add(entryTag);
        }
        tag.put(NBT_BUILT_PLACEMENTS, builtTag);

        var socketsTag = new ListTag();
        for (var socket : frontierSockets) {
            socketsTag.add(socket.toTag());
        }
        tag.put(NBT_FRONTIER_SOCKETS, socketsTag);

        var reservesTag = new CompoundTag();
        localReserves.save(reservesTag);
        tag.put(NBT_LOCAL_RESERVES, reservesTag);

        if (!parties.isEmpty()) {
            tag.put(NBT_PARTIES, com.alien.common.gameplay.hive.party.HivePartyCodec.saveAll(parties));
        }

        if (!attackCampaigns.isEmpty()) {
            var campaignsTag = new ListTag();
            for (var entry : attackCampaigns.entrySet()) {
                var entryTag = entry.getValue().save();
                entryTag.putUUID("PlayerId", entry.getKey());
                campaignsTag.add(entryTag);
            }
            tag.put(NBT_ATTACK_CAMPAIGNS, campaignsTag);
        }

        if (!territoryVisits.isEmpty()) {
            var visitsTag = new ListTag();
            for (var entry : territoryVisits.entrySet()) {
                var entryTag = new CompoundTag();
                entryTag.putUUID("PlayerId", entry.getKey());
                entryTag.putLong("FirstSeen", entry.getValue());
                visitsTag.add(entryTag);
            }
            tag.put(NBT_TERRITORY_VISITS, visitsTag);
        }

        if (grudgePlayerId != null) {
            tag.putUUID(NBT_GRUDGE_PLAYER_ID, grudgePlayerId);
        }

        if (rescueCampaign != null) {
            tag.put(NBT_RESCUE_CAMPAIGN, rescueCampaign.save());
        }

        var knownMembersTag = new ListTag();
        for (var entry : knownMembersByType.entrySet()) {
            var members = entry.getValue();
            if (members.isEmpty()) {
                continue;
            }
            var row = new CompoundTag();
            row.putString("Type", BuiltInRegistries.ENTITY_TYPE.getKey(entry.getKey()).toString());

            var membersTag = new ListTag();
            for (var uuid : members) {
                var memberTag = new CompoundTag();
                memberTag.putUUID("Uuid", uuid);
                membersTag.add(memberTag);
            }
            row.put("Members", membersTag);
            knownMembersTag.add(row);
        }
        tag.put(NBT_KNOWN_MEMBERS_BY_TYPE, knownMembersTag);

        var leadershipTag = new CompoundTag();
        leadership.save(leadershipTag);
        tag.put(NBT_LEADERSHIP, leadershipTag);

        if (removalReason != null) {
            tag.put(NBT_REMOVAL_REASON, HiveLocationRemovalReason.save(removalReason));
        }

        if (burnRepairCooldownTicks > 0) {
            tag.putInt(NBT_BURN_COOLDOWN, burnRepairCooldownTicks);
        }

        // Construction economy step 3, persistence option (a): the in-progress build saves on its owning location.
        // A loaded-but-never-hydrated tag is re-saved verbatim so a hive that saves again without ever ticking loaded
        // (e.g. far from players the whole session) still keeps its site instead of wedging its consumed socket.
        if (activeCarveSite != null) {
            tag.put(NBT_ACTIVE_CARVE_SITE, activeCarveSite.save());
        } else if (pendingCarveSiteTag != null) {
            tag.put(NBT_ACTIVE_CARVE_SITE, pendingCarveSiteTag);
        }

        return tag;
    }

    public static HiveLocation load(CompoundTag tag) {
        var id = HiveLocationId.of(ResourceLocation.parse(tag.getString(NBT_ID)));
        var location = new HiveLocation(id);

        location.lineageFactionId = ResourceLocation.parse(tag.getString(NBT_LINEAGE_FACTION_ID));
        location.dimension = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString(NBT_DIMENSION)));

        if (tag.contains(NBT_CENTER_POS)) {
            var components = tag.getIntArray(NBT_CENTER_POS);
            if (components.length >= 3) {
                location.centerPos = new BlockPos(components[0], components[1], components[2]);
            }
        }

        if (tag.hasUUID(NBT_FOUNDER_ID)) {
            location.founderId = tag.getUUID(NBT_FOUNDER_ID);
        }

        location.ageInTicks = tag.getLong(NBT_AGE_IN_TICKS);
        location.lastGrowthTick = tag.getLong(NBT_LAST_GROWTH_TICK);
        location.lastPassiveClaimTick = tag.contains(NBT_LAST_PASSIVE_CLAIM_TICK)
            ? Math.max(0L, tag.getLong(NBT_LAST_PASSIVE_CLAIM_TICK))
            : Math.max(0L, location.lastGrowthTick);
        location.lastAbstractSpreadTick = Math.max(0L, tag.getLong(NBT_LAST_ABSTRACT_SPREAD_TICK));
        location.lastSurfacePartyTick = Math.max(0L, tag.getLong(NBT_LAST_SURFACE_PARTY_TICK));
        location.lastBiomassPartyTick = Math.max(0L, tag.getLong(NBT_LAST_BIOMASS_PARTY_TICK));
        location.lastHostHuntPartyTick = Math.max(0L, tag.getLong(NBT_LAST_HOST_HUNT_PARTY_TICK));
        location.lastAbstractSpreadAttempt = tag.contains(NBT_LAST_ABSTRACT_SPREAD_ATTEMPT)
            ? AbstractSpreadAttemptDebug.load(tag.getCompound(NBT_LAST_ABSTRACT_SPREAD_ATTEMPT))
            : AbstractSpreadAttemptDebug.none();
        location.peakXenomorphCount = Math.max(1, tag.getInt(NBT_PEAK_XENOMORPH_COUNT));
        location.peakDecayElapsedTicks = Math.max(0L, tag.getLong(NBT_PEAK_DECAY_ELAPSED));
        location.evacuatingRemainingTicks = Math.max(0L, tag.getLong(NBT_EVACUATING_REMAINING));
        location.noContactTicksAccrued = tag.contains(NBT_NO_CONTACT_TICKS_ACCRUED)
            ? Math.max(0L, tag.getLong(NBT_NO_CONTACT_TICKS_ACCRUED))
            : 0L;
        location.exiled = tag.getBoolean(NBT_EXILED);
        location.daughterHivesFounded = Math.max(0, tag.getInt(NBT_DAUGHTER_HIVES_FOUNDED));
        location.lastDaughterFoundedTick = Math.max(0L, tag.getLong(NBT_LAST_DAUGHTER_FOUNDED_TICK));
        location.empressRescuesReceived = Math.max(0, tag.getInt(NBT_EMPRESS_RESCUES_RECEIVED));
        // Hives saved before this state existed load gracefully as a fresh location: fund available, nothing
        // accrued, no sample taken yet — exactly the private-constructor defaults, so no migration is needed.
        location.firewallFundAvailable = !tag.contains(NBT_FIREWALL_FUND_AVAILABLE) || tag.getBoolean(NBT_FIREWALL_FUND_AVAILABLE);
        location.firewallStableAccruedTicks = tag.contains(NBT_FIREWALL_STABLE_ACCRUED_TICKS)
            ? Math.max(0L, tag.getLong(NBT_FIREWALL_STABLE_ACCRUED_TICKS))
            : 0L;
        location.firewallBiomassSampleTick = tag.contains(NBT_FIREWALL_BIOMASS_SAMPLE_TICK)
            ? tag.getLong(NBT_FIREWALL_BIOMASS_SAMPLE_TICK)
            : Long.MIN_VALUE;
        location.firewallBiomassSampleValue = tag.contains(NBT_FIREWALL_BIOMASS_SAMPLE_VALUE)
            ? tag.getInt(NBT_FIREWALL_BIOMASS_SAMPLE_VALUE)
            : 0;
        location.combatRespiteRemainingTicks = Math.max(0L, tag.getLong(NBT_COMBAT_RESPITE_REMAINING_TICKS));
        location.combatKillsSinceLastRespite = Math.max(0, tag.getInt(NBT_COMBAT_KILLS_SINCE_LAST_RESPITE));
        location.locationNumber = tag.contains(NBT_LOCATION_NUMBER) ? tag.getLong(NBT_LOCATION_NUMBER) : -1L;
        location.queenlessMaturationLastAdvanceTick = tag.contains(NBT_QUEENLESS_MATURATION_LAST_ADVANCE)
            ? tag.getLong(NBT_QUEENLESS_MATURATION_LAST_ADVANCE)
            : Long.MIN_VALUE;
        location.queenlessLeaderSnapshot = tag.hasUUID(NBT_QUEENLESS_LEADER_SNAPSHOT)
            ? tag.getUUID(NBT_QUEENLESS_LEADER_SNAPSHOT)
            : null;
        location.biomass = Math.max(0, tag.getInt(NBT_BIOMASS));
        location.reproductiveEstablished = tag.getBoolean(NBT_REPRODUCTIVE_ESTABLISHED);
        location.inhibited = tag.getBoolean(NBT_INHIBITED);
        location.forcedEmpressFounding = tag.getBoolean(NBT_FORCED_EMPRESS);
        location.queenEvolving = tag.getBoolean(NBT_QUEEN_EVOLVING);
        location.sittingEmpressId = tag.hasUUID(NBT_SITTING_EMPRESS) ? tag.getUUID(NBT_SITTING_EMPRESS) : null;
        location.royalJelly = Math.max(0, tag.getInt(NBT_ROYAL_JELLY));
        location.scourgeJelly = Math.max(0, tag.getInt(NBT_SCOURGE_JELLY));
        if (tag.contains(NBT_PENDING_HARVEST_SPAWNERS)) {
            var pendingHarvestTag = tag.getList(NBT_PENDING_HARVEST_SPAWNERS, Tag.TAG_STRING);
            for (var i = 0; i < pendingHarvestTag.size(); i++) {
                var typeId = net.minecraft.resources.ResourceLocation.tryParse(pendingHarvestTag.getString(i));
                if (typeId != null) {
                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getOptional(typeId)
                        .ifPresent(location.pendingHarvestSpawners::add);
                }
            }
        }
        location.royalJellyAccumulator = Math.max(0L, tag.getLong(NBT_ROYAL_JELLY_ACCUMULATOR));
        location.queenScourgeAccumulator = Math.max(0L, tag.getLong(NBT_QUEEN_SCOURGE_ACCUMULATOR));
        location.harbingerScourgeAccumulator = Math.max(0L, tag.getLong(NBT_HARBINGER_SCOURGE_ACCUMULATOR));

        location.lastCombatDamageTick = Math.max(0L, tag.getLong(NBT_LAST_COMBAT_DAMAGE_TICK));
        location.endPureBankSinceMillis = Math.max(0L, tag.getLong(NBT_END_PURE_BANK_SINCE_MILLIS));
        for (var packed : tag.getLongArray(NBT_END_WORKER_VENTED_CHUNKS)) {
            location.endWorkerVentedChunks.add(packed);
        }
        location.endStyleHive = tag.getBoolean(NBT_END_STYLE_HIVE);
        location.foundInPlace = tag.getBoolean(NBT_FOUND_IN_PLACE);
        for (var packed : tag.getLongArray(NBT_SUPPORT_PILLAR_CHUNKS)) {
            location.supportPillarChunks.add(packed);
        }
        location.siegeCombatTicks = Math.max(0L, tag.getLong(NBT_SIEGE_COMBAT_TICKS));
        location.buildFrozenForWarPrep = tag.getBoolean(NBT_BUILD_FROZEN_FOR_WAR_PREP);
        location.lostAWar = tag.getBoolean(NBT_LOST_A_WAR);
        location.lastStand = tag.getBoolean(NBT_LAST_STAND);
        if (tag.contains(NBT_PENDING_WARS)) {
            var pendingTag = tag.getList(NBT_PENDING_WARS, Tag.TAG_COMPOUND);
            for (var i = 0; i < pendingTag.size(); i++) {
                var pendingEntry = pendingTag.getCompound(i);
                var enemy = ResourceLocation.tryParse(pendingEntry.getString(NBT_PENDING_WAR_ENEMY));
                if (enemy != null) {
                    location.pendingWars.put(
                        enemy,
                        new PendingWar(
                            pendingEntry.getLong(NBT_PENDING_WAR_SINCE),
                            pendingEntry.getBoolean(NBT_PENDING_WAR_SLABS_MEET),
                            pendingEntry.getInt(NBT_PENDING_WAR_EXTENSIONS)
                        )
                    );
                }
            }
        }
        if (tag.contains(NBT_WAR_ENEMIES)) {
            var warTag = tag.getList(NBT_WAR_ENEMIES, Tag.TAG_STRING);
            for (var i = 0; i < warTag.size(); i++) {
                var enemy = ResourceLocation.tryParse(warTag.getString(i));
                if (enemy != null) {
                    location.warEnemies.add(enemy);
                }
            }
            location.warStartedTick = Math.max(0L, tag.getLong(NBT_WAR_STARTED_TICK));
        }

        if (tag.contains(NBT_CLAIMED_CHUNKS)) {
            var claimedTag = tag.getList(NBT_CLAIMED_CHUNKS, Tag.TAG_COMPOUND);
            for (var i = 0; i < claimedTag.size(); i++) {
                var chunkTag = claimedTag.getCompound(i);
                location.claimedChunks.add(new ChunkPos(chunkTag.getInt("X"), chunkTag.getInt("Z")));
            }
        }

        if (tag.contains(NBT_CHUNK_CLAIM_TICKS)) {
            var ticksTag = tag.getList(NBT_CHUNK_CLAIM_TICKS, Tag.TAG_COMPOUND);
            for (var i = 0; i < ticksTag.size(); i++) {
                var entryTag = ticksTag.getCompound(i);
                var chunk = new ChunkPos(entryTag.getInt("X"), entryTag.getInt("Z"));
                location.chunkClaimTicks.put(chunk, entryTag.getLong("Tick"));
            }
        }

        if (tag.contains(NBT_DECORATED_CHUNKS)) {
            var decoratedTag = tag.getList(NBT_DECORATED_CHUNKS, Tag.TAG_COMPOUND);
            for (var i = 0; i < decoratedTag.size(); i++) {
                var chunkTag = decoratedTag.getCompound(i);
                location.decoratedChunks.add(new ChunkPos(chunkTag.getInt("X"), chunkTag.getInt("Z")));
            }
        }

        // Phase 2 structure scaffolding: per-chunk role + piece, and frontier sockets. Absent on pre-existing saves
        // (graceful empty default - the maps/sets were initialized in the constructor).
        if (tag.contains(NBT_STRUCTURE_ROLES)) {
            var rolesTag = tag.getList(NBT_STRUCTURE_ROLES, Tag.TAG_COMPOUND);
            for (var i = 0; i < rolesTag.size(); i++) {
                var entryTag = rolesTag.getCompound(i);
                location.structureRoleByChunk.put(
                    new ChunkPos(entryTag.getInt("X"), entryTag.getInt("Z")),
                    HiveStructureRole.byName(entryTag.getString("Role"))
                );
            }
        }

        if (tag.contains(NBT_STRUCTURE_PIECES)) {
            var piecesTag = tag.getList(NBT_STRUCTURE_PIECES, Tag.TAG_COMPOUND);
            for (var i = 0; i < piecesTag.size(); i++) {
                var entryTag = piecesTag.getCompound(i);
                location.structurePieceByChunk.put(
                    new ChunkPos(entryTag.getInt("X"), entryTag.getInt("Z")),
                    entryTag.getString("Piece")
                );
            }
        }

        if (tag.contains(NBT_BUILT_PLACEMENTS)) {
            var builtTag = tag.getList(NBT_BUILT_PLACEMENTS, Tag.TAG_COMPOUND);
            for (var i = 0; i < builtTag.size(); i++) {
                var entryTag = builtTag.getCompound(i);
                Rotation rotation;
                try {
                    rotation = Rotation.valueOf(entryTag.getString("Rot"));
                } catch (IllegalArgumentException ignored) {
                    continue; // unknown rotation from an older/newer save - skip rather than crash the load
                }
                location.builtPlacements.put(
                    new ChunkPos(entryTag.getInt("X"), entryTag.getInt("Z")),
                    new BuiltPlacement(entryTag.getString("Piece"), rotation)
                );
            }
        }

        if (tag.contains(NBT_FRONTIER_SOCKETS)) {
            var socketsTag = tag.getList(NBT_FRONTIER_SOCKETS, Tag.TAG_COMPOUND);
            for (var i = 0; i < socketsTag.size(); i++) {
                location.frontierSockets.add(FrontierSocket.fromTag(socketsTag.getCompound(i)));
            }
        }

        if (tag.contains(NBT_LOCAL_RESERVES)) {
            location.localReserves.load(tag.getCompound(NBT_LOCAL_RESERVES));
        }

        location.parties.clear();
        if (tag.contains(NBT_PARTIES)) {
            location.parties.addAll(
                com.alien.common.gameplay.hive.party.HivePartyCodec.loadAll(tag.getList(NBT_PARTIES, Tag.TAG_COMPOUND))
            );
        }

        location.grudgePlayerId = tag.hasUUID(NBT_GRUDGE_PLAYER_ID) ? tag.getUUID(NBT_GRUDGE_PLAYER_ID) : null;
        location.rescueCampaign = tag.contains(NBT_RESCUE_CAMPAIGN)
            ? com.alien.common.gameplay.hive.party.RescueCampaign.load(tag.getCompound(NBT_RESCUE_CAMPAIGN))
            : null;

        location.territoryVisits.clear();
        if (tag.contains(NBT_TERRITORY_VISITS)) {
            var visitsTag = tag.getList(NBT_TERRITORY_VISITS, Tag.TAG_COMPOUND);
            for (var i = 0; i < visitsTag.size(); i++) {
                var entryTag = visitsTag.getCompound(i);
                location.territoryVisits.put(entryTag.getUUID("PlayerId"), entryTag.getLong("FirstSeen"));
            }
        }

        location.attackCampaigns.clear();
        if (tag.contains(NBT_ATTACK_CAMPAIGNS)) {
            var campaignsTag = tag.getList(NBT_ATTACK_CAMPAIGNS, Tag.TAG_COMPOUND);
            for (var i = 0; i < campaignsTag.size(); i++) {
                var entryTag = campaignsTag.getCompound(i);
                location.attackCampaigns.put(
                    entryTag.getUUID("PlayerId"),
                    com.alien.common.gameplay.hive.party.AttackCampaign.load(entryTag)
                );
            }
        }

        if (tag.contains(NBT_KNOWN_MEMBERS_BY_TYPE)) {
            var knownMembersTag = tag.getList(NBT_KNOWN_MEMBERS_BY_TYPE, Tag.TAG_COMPOUND);
            for (var i = 0; i < knownMembersTag.size(); i++) {
                var row = knownMembersTag.getCompound(i);
                var typeId = ResourceLocation.parse(row.getString("Type"));
                var type = BuiltInRegistries.ENTITY_TYPE.getOptional(typeId).orElse(null);
                if (type == null) {
                    continue;
                }

                var membersTag = row.getList("Members", Tag.TAG_COMPOUND);
                var members = location.knownMembersByType.computeIfAbsent(type, $ -> new HashSet<>());
                for (var j = 0; j < membersTag.size(); j++) {
                    var memberTag = membersTag.getCompound(j);
                    if (memberTag.hasUUID("Uuid")) {
                        members.add(memberTag.getUUID("Uuid"));
                    }
                }
            }
        }

        if (tag.contains(NBT_LEADERSHIP)) {
            location.leadership.load(tag.getCompound(NBT_LEADERSHIP));
        }

        if (tag.contains(NBT_REMOVAL_REASON)) {
            location.removalReason = HiveLocationRemovalReason.load(tag.getCompound(NBT_REMOVAL_REASON));
        }

        location.burnRepairCooldownTicks = Math.max(0, tag.getInt(NBT_BURN_COOLDOWN));

        // Lazy carve-site hydration: rebuilding the site needs the piece registry (needs the server), which isn't
        // available here. Park the raw tag; CarveSiteWork hydrates it on the first loaded tick.
        if (tag.contains(NBT_ACTIVE_CARVE_SITE)) {
            location.pendingCarveSiteTag = tag.getCompound(NBT_ACTIVE_CARVE_SITE);
        }

        return location;
    }

    public record AbstractSpreadAttemptDebug(
        long tick,
        String result,
        @Nullable ChunkPos candidateChunk,
        @Nullable HiveLocationId createdLocationId,
        String detail
    ) {

        private static final String NBT_TICK = "Tick";

        private static final String NBT_RESULT = "Result";

        private static final String NBT_CANDIDATE_CHUNK_X = "CandidateChunkX";

        private static final String NBT_CANDIDATE_CHUNK_Z = "CandidateChunkZ";

        private static final String NBT_CREATED_LOCATION_ID = "CreatedLocationId";

        private static final String NBT_DETAIL = "Detail";

        public AbstractSpreadAttemptDebug {
            if (result == null || result.isBlank()) {
                result = "unknown";
            }
            if (detail == null) {
                detail = "";
            }
        }

        public static AbstractSpreadAttemptDebug none() {
            return new AbstractSpreadAttemptDebug(
                -1L,
                "never",
                null,
                null,
                "No abstract spread attempt has been recorded."
            );
        }

        public CompoundTag save() {
            var tag = new CompoundTag();
            tag.putLong(NBT_TICK, tick);
            tag.putString(NBT_RESULT, result);
            if (candidateChunk != null) {
                tag.putInt(NBT_CANDIDATE_CHUNK_X, candidateChunk.x);
                tag.putInt(NBT_CANDIDATE_CHUNK_Z, candidateChunk.z);
            }
            if (createdLocationId != null) {
                tag.putString(NBT_CREATED_LOCATION_ID, createdLocationId.value().toString());
            }
            tag.putString(NBT_DETAIL, detail);
            return tag;
        }

        public static AbstractSpreadAttemptDebug load(CompoundTag tag) {
            var candidateChunk = tag.contains(NBT_CANDIDATE_CHUNK_X) && tag.contains(NBT_CANDIDATE_CHUNK_Z)
                ? new ChunkPos(tag.getInt(NBT_CANDIDATE_CHUNK_X), tag.getInt(NBT_CANDIDATE_CHUNK_Z))
                : null;
            var createdLocationId = tag.contains(NBT_CREATED_LOCATION_ID)
                ? new HiveLocationId(ResourceLocation.parse(tag.getString(NBT_CREATED_LOCATION_ID)))
                : null;

            return new AbstractSpreadAttemptDebug(
                tag.contains(NBT_TICK) ? tag.getLong(NBT_TICK) : -1L,
                tag.contains(NBT_RESULT) ? tag.getString(NBT_RESULT) : "unknown",
                candidateChunk,
                createdLocationId,
                tag.contains(NBT_DETAIL) ? tag.getString(NBT_DETAIL) : ""
            );
        }
    }
}
