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
 * A fixed-spot hive settlement owned by exactly one lineage faction: the anchor for territory, reserves, leadership and
 * a boss bar. {@link #centerPos} is set at founding and never moves (except for inhibited locations). Saved inside the
 * owning {@link LineageFactionData}; the {@link HiveLocationRegistry} indexes are rebuilt from it at server start.
 * Leadership, the boss bar (created lazily on the first {@link #tick}) and reserves live in their own helpers.
 */
public final class HiveLocation {

    /**
     * Height of the hive's active slab, measured up from the floor: [floorY, floorY + SLAB_HEIGHT). Spawning and resin
     * spread are confined to it, so players far above or below aren't swarmed. TODO: move to {@code HiveConfig}.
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

    private static final String NBT_LAST_RAID_DISPATCH_TICK = "LastRaidDispatchTick";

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

    private static final String NBT_PENDING_FOUNDER = "PendingFounder";

    private static final String NBT_PENDING_EMPRESS = "PendingEmpress";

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

    private static final String NBT_SEALED_DOOR_CELLS = "SealedDoorCells";

    private static final String NBT_OPENED_DOOR_CELLS = "OpenedDoorCells";

    private static final String NBT_END_STYLE_HIVE = "EndStyleHive";

    private static final String NBT_FOUND_IN_PLACE = "FoundInPlace";

    private static final String NBT_BUILD_FREE = "BuildFree";

    private static final String NBT_INVASION = "Invasion";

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

    // Structure state: per-chunk role and piece, plus frontier sockets.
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

    private static final String NBT_BREACH_CELLS = "BreachCells";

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

    /** Ticks left before this hive may rebuild over its burnt resin. See HiveBurnCooldown. */
    private int burnRepairCooldownTicks;

    private long lastGrowthTick;

    private long lastPassiveClaimTick;

    private long lastAbstractSpreadTick;

    /**
     * Game time this hive last sent (or spent) a raid; saved so a restart doesn't reset the per-source raid cooldown.
     */
    private long lastRaidDispatchTick;

    /** Game time each throttled party type last went out. See PARTY_COOLDOWN_TICKS. */
    private long lastSurfacePartyTick;

    private long lastBiomassPartyTick;

    private long lastHostHuntPartyTick;

    private AbstractSpreadAttemptDebug lastAbstractSpreadAttempt;

    /** Peak population, floored at 1 so ratios never divide by zero. */
    private int peakXenomorphCount;

    private long peakDecayElapsedTicks;

    private long evacuatingRemainingTicks;

    /**
     * Ticks with a claimed chunk loaded but no loaded member in any claimed chunk. Drives the no-contact kill in
     * {@link com.alien.common.gameplay.hive.lifecycle.LocationDormancyTask} at
     * {@code config.locationMaxNoContactTicks()}. Pauses while no claimed chunk is loaded; resets when a member is seen
     * inside the territory. Saved.
     */
    private long noContactTicksAccrued;

    /**
     * An exiled empress remnant: her seat decayed and she was left with only her royal guard. Still alive (there has to
     * be something to fight) but no longer counted as one of the lineage's hives: not electable, not counted for
     * emergence or spread caps, no convoys, no migration, no economy.
     */
    private boolean exiled;

    /**
     * How many daughter hives this location has seeded in its lifetime. Never decrements - losing a daughter does not
     * buy the right to make another, or a hive under pressure would breed indefinitely.
     */
    private int daughterHivesFounded;

    /** Game time the last daughter promotion started. See QueenPromotionService for the 7-day gate. */
    private long lastDaughterFoundedTick;

    /**
     * The saved daughter queen travelling here by founder convoy (handed off when her chunk unloaded), so she arrives
     * as herself: same UUID, genes and name. Null otherwise; cleared when she is seated.
     */
    private @Nullable net.minecraft.nbt.CompoundTag pendingFounderTag;

    /**
     * The saved empress travelling here by succession convoy, seated when the convoy arrives (same UUID, genes and
     * name). She used to be discarded with nothing bringing her back, so the lineage kept a crown pointing at nobody.
     */
    private @Nullable net.minecraft.nbt.CompoundTag pendingEmpressTag;

    /**
     * How many times an empress has refilled this hive's firewall fund from a sibling. Never decrements - the point is
     * that her rescues are finite PER HIVE, so a besieged one is worth besieging to the end.
     */
    private int empressRescuesReceived;

    /**
     * Whether this hive is under empress influence: a fast mirror of {@code HiveRouter}'s set, written only by
     * {@code EmpressInfluenceSync}. Hot paths (caste caps, party sizes, HiveBalanceTask) ask this every tick, and the
     * router's set is synchronized. Not saved: derived from {@code lineage.empressId()} and restored within one sweep.
     */
    private boolean empressInfluenced;

    /**
     * Whether the royal-replacement "firewall" fund can cover a queen crowning in
     * {@link com.alien.common.gameplay.hive.lifecycle.QueenlessMaturationTask}. Starts true; spent when a queen is
     * crowned that way, refilled when {@link #firewallStableAccruedTicks} reaches
     * {@code config.firewallCooldownTicks()}. While false the final molt into a queen is denied, and the hive may
     * eventually die through the normal dormancy rules.
     */
    private boolean firewallFundAvailable;

    /**
     * Ticks accrued while all four stability conditions hold (active ovipositor, jelly above
     * {@code config.firewallJellyFloor()}, positive biomass income, room to grow). Reaching
     * {@code config.firewallCooldownTicks()} refills the fund. Pauses rather than resets when a condition fails.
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
     * Tick at which {@link com.alien.common.gameplay.hive.lifecycle.QueenlessMaturationTask} last advanced the leader a
     * growth stage, or {@link Long#MIN_VALUE}. With {@link #queenlessLeaderSnapshot} it detects leader changes (a molt
     * gives a new UUID) and resets the timer.
     */
    private long queenlessMaturationLastAdvanceTick;

    /** UUID of the alien observed as leader on the last queenless maturation advance. Persisted across restarts. */
    private @Nullable UUID queenlessLeaderSnapshot;

    private int biomass;

    private boolean reproductiveEstablished;

    /**
     * Inhibited: a severed, contained breeder. The growth tasks suppress all hive autonomy (claims, economy, spawning,
     * contests); her combat and egg-laying are unaffected. Saved.
     */
    private boolean inhibited;

    /** See {@link #isForcedEmpressFounding()}. */
    private boolean forcedEmpressFounding;

    /** See {@link #isQueenEvolving()}. */
    private boolean queenEvolving;

    /**
     * Which empress sits on this hive's eggsack as its queen; null when an ordinary queen holds it. Needed because an
     * empress can take a hive she did not found (succession, schism), and {@code founderId} can't tell an empress from
     * a queen without loading her. Saved, so it is correct with nothing loaded.
     */
    private @Nullable UUID sittingEmpressId;

    /** Refined resource produced by queens (1 per game minute each). Used by hive unit purchases to upgrade castes. */
    private int royalJelly;

    /**
     * Rare resource produced by queens (1 per 100 game minutes) and harbingers (1 per minute). Powers high-tier
     * purchases.
     */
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
     * End-style cull clock (wall-clock millis; 0 = not running). Set when an end-style hive is reduced to pure bank (no
     * vents, no living surface members) and cleared when either returns. After seven real days EndHiveTickTask culls
     * it. See EndStyleHiveRules.CULL_GRACE_MILLIS.
     */
    private long endPureBankSinceMillis;

    public long endPureBankSinceMillis() {
        return endPureBankSinceMillis;
    }

    public void setEndPureBankSinceMillis(long millis) {
        this.endPureBankSinceMillis = millis;
    }

    /**
     * End-style: chunks (ChunkPos.toLong) where a worker has ever placed a vent. Once per chunk: workers never replace
     * a broken vent; only a player can.
     */
    private final java.util.Set<Long> endWorkerVentedChunks = new java.util.HashSet<>();

    /**
     * Chunks (ChunkPos.toLong) that already carry a support pillar, so pillar spacing survives reloads and upkeep
     * re-stamps never densify what was deliberately left open. See HiveSupportPillars.
     */
    private final java.util.Set<Long> supportPillarChunks = new java.util.HashSet<>();

    /**
     * Cells (BlockPos.asLong) of doorways the builder walled off because they lead nowhere. They sit in a piece's
     * authored air, so upkeep must treat them as wall, and a re-stamp puts them back. See HiveStructureUpkeep.
     */
    private final java.util.Set<Long> sealedDoorCells = new java.util.HashSet<>();

    /**
     * Cells (BlockPos.asLong) of authored wall the router cut away to join a corridor to a hub's side. The piece's
     * template still has wall there, so a re-stamp clears them again and upkeep does not count them as holes. The
     * mirror of {@link #sealedDoorCells}. See HiveRouter.carveDoorway and HiveStructureUpkeep.
     */
    private final java.util.Set<Long> openedDoorCells = new java.util.HashSet<>();

    public java.util.Set<Long> endWorkerVentedChunks() {
        return endWorkerVentedChunks;
    }

    public java.util.Set<Long> supportPillarChunks() {
        return supportPillarChunks;
    }

    public java.util.Set<Long> sealedDoorCells() {
        return sealedDoorCells;
    }

    public java.util.Set<Long> openedDoorCells() {
        return openedDoorCells;
    }

    /**
     * Forgets the seal on one doorway: the {@code doorSize} x {@code doorSize} opening centred on {@code face} of
     * {@code chunk}, from the hive floor up (as the builder caps it). Called whenever the builder opens that doorway on
     * purpose, or upkeep would see the new passage as a hole in the seal and wall it back up.
     */
    public void unsealDoorway(ChunkPos chunk, net.minecraft.core.Direction face, int doorSize) {
        if (sealedDoorCells.isEmpty() || face.getAxis() == net.minecraft.core.Direction.Axis.Y) {
            return;
        }
        int floorY = hiveFloorY();
        int start = (16 - doorSize) / 2;
        var pos = new BlockPos.MutableBlockPos();
        for (int along = start; along < start + doorSize; along++) {
            for (int y = floorY; y < floorY + doorSize; y++) {
                switch (face) {
                    case NORTH -> pos.set(chunk.getMinBlockX() + along, y, chunk.getMinBlockZ());
                    case SOUTH -> pos.set(chunk.getMinBlockX() + along, y, chunk.getMaxBlockZ());
                    case WEST -> pos.set(chunk.getMinBlockX(), y, chunk.getMinBlockZ() + along);
                    default -> pos.set(chunk.getMaxBlockX(), y, chunk.getMinBlockZ() + along);
                }
                sealedDoorCells.remove(pos.asLong());
            }
        }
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
     * Founded exactly where the queen stood, on purpose (the poison jelly block's forced settlement waives the surface
     * rule). Saved so DaughterHiveSiting doesn't re-site the hive and teleport her away after a relog.
     */
    private boolean foundInPlace;

    public boolean isFoundInPlace() {
        return foundInPlace;
    }

    public void markFoundInPlace() {
        this.foundInPlace = true;
    }

    /**
     * Founded in build-free mode. Stamped at founding and saved, so each hive keeps the type it was founded as: turning
     * the setting on or off only changes hives founded afterwards. A carved hive has no clusters to use, and a
     * build-free hive has no rooms to build from, so switching an existing hive over would break it.
     */
    private boolean buildFree;

    /**
     * False only for a hive from a save made before hives kept their own mode, until {@link #resolveLegacyBuildFree}
     * runs right after the config file is read. Hives load (with BLib's factions) before the config does, so reading
     * the setting at load time got the default (or the previous world's setting in single player).
     */
    private boolean buildFreeKnown;

    public boolean isBuildFree() {
        return buildFreeKnown ? buildFree : com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled();
    }

    /** Gives an old-save hive the mode the config (now read) has, once; does nothing for a hive that has its own. */
    public void resolveLegacyBuildFree(boolean configured) {
        if (!buildFreeKnown) {
            buildFree = configured;
            buildFreeKnown = true;
        }
    }

    /** Build-free invasion bookkeeping (InvasionDispatch): the party on its way, cooldowns, beachheads. Saved. */
    private final com.alien.common.gameplay.hive.war.InvasionState invasion = new com.alien.common.gameplay.hive.war.InvasionState();

    public com.alien.common.gameplay.hive.war.InvasionState invasion() {
        return invasion;
    }

    /** Accumulated active-combat time (ticks) - the siege clock territory attrition keys on. */
    private long siegeCombatTicks;

    /**
     * Hive locations this one is at war with, by faction id. Contested chunks become warzones until one side has no
     * members left. Saved and symmetric.
     */
    private final LinkedHashSet<ResourceLocation> warEnemies = new LinkedHashSet<>();

    /** Game time the current war opened (its first enemy). Zero when at peace. */
    private long warStartedTick;

    /**
     * Rivals this hive is headed for war with but not yet fighting, and the terms of the wait: intersecting slabs get
     * three Minecraft days of grace; overlapping territory at different levels waits until both sides can field fifty.
     * Saved.
     */
    private final LinkedHashMap<ResourceLocation, PendingWar> pendingWars = new LinkedHashMap<>();

    /**
     * Building stops on the weaker side of a slab-intersection grace period so it can grow its population first.
     * Cleared when the grace ends or the pairing dissolves.
     */
    private boolean buildFrozenForWarPrep;

    /**
     * This hive lost a war (ran out of members). It is not crowned or rescued, since a successor would waste a lineage
     * slot and an empress charge on a hive that dies anyway. Permanent.
     */
    private boolean lostAWar;

    /**
     * Last stand: set when a hive at war loses its queen. Members get +25% stats, and the queen's own reserve floor is
     * unlocked once nobody else is left to send.
     */
    private boolean lastStand;

    private final Map<ChunkPos, Long> chunkClaimTicks;

    private final Set<ChunkPos> decoratedChunks;

    // Structure state: per-chunk role and template piece, plus open frontier doorways. Empty for hives founded before
    // this existed.
    private final Map<ChunkPos, HiveStructureRole> structureRoleByChunk;

    private final Map<ChunkPos, String> structurePieceByChunk;

    /**
     * A finished piece, keyed by its origin chunk. {@code structurePieceByChunk} only says what is where; re-stamping a
     * template also needs the origin and rotation. The upkeep pass rebuilds a {@code PieceMatch} from this.
     */
    public record BuiltPlacement(
        String pieceId,
        Rotation rotation
    ) {}

    private final Map<ChunkPos, BuiltPlacement> builtPlacements;

    /**
     * Pieces reported damaged by a block break, scanned ahead of the cursor. Transient and bounded. The cursor visits
     * one piece per {@code UPKEEP_INTERVAL_TICKS}, so this fast lane stops detection scaling with hive size; the cursor
     * remains the safety net for unreported damage (fluids, decay, worldgen edits).
     */
    private final java.util.Set<ChunkPos> flaggedBreachChunks = new java.util.LinkedHashSet<>();

    /** Exact broken hive blocks and what they were, so a corridor breach can be put back without a template. */
    private final java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState> flaggedBreachCells =
        new java.util.LinkedHashMap<>();

    private final Set<FrontierSocket> frontierSockets;

    private final HiveLocationReserves localReserves;

    /**
     * In-flight hive parties (recovery, revenge, surface spawn, etc.), saved via
     * {@link com.alien.common.gameplay.hive.party.HivePartyCodec}. Hive-level, not empress-gated.
     */
    private final java.util.List<com.alien.common.gameplay.hive.party.HiveParty> parties;

    /**
     * Per-player attack-retribution campaigns (territorial-intrusion 2-wave model). Keyed by player UUID. See
     * {@link com.alien.common.gameplay.hive.party.AttackCampaign}.
     */
    private final java.util.Map<UUID, com.alien.common.gameplay.hive.party.AttackCampaign> attackCampaigns;

    /**
     * Everyone who has set foot in this territory, and when they first did. Separate from {@link #attackCampaigns},
     * which only records players who damaged a member; this one catches someone who walked in, did damage to the hive,
     * and left.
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
     * The hive's one in-progress build; null when nothing is mid-carve. Set by {@code HiveRouter.commission}, advanced
     * and cleared by {@code CarveSiteWork}.
     */
    private com.alien.common.gameplay.hive.structure.carve.@Nullable CarveSite activeCarveSite;

    /**
     * A carve site loaded from NBT but not yet rebuilt (that needs the piece registry, so the server). Hydrated on the
     * first loaded tick by {@code CarveSiteWork}, and re-saved as-is until then so an unvisited hive never loses its
     * site.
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
        // A new hive takes the mode the config has now and keeps it, so switching the setting later never breaks it.
        this.buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled();
        this.buildFreeKnown = true;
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
        this.lastRaidDispatchTick = 0L;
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
     * Relocates this location's anchor, before anything is built around it: founding lowers an open-air centre onto the
     * ground (HiveStructureFounding, ConvoyArrival) and a daughter queen settles into her site (DaughterHiveSiting).
     * The registry's centre index is not updated here, so every caller keeps the centre in the same chunk; a move to
     * another chunk would have to re-register the location.
     */
    public void setCenterPos(BlockPos centerPos) {
        this.centerPos = centerPos;
    }

    /** Y of the hive's floor, which the slab band is measured from. */
    public int hiveFloorY() {
        // End-style: the slab is centred on the queen, since islands scatter vertically.
        if (endStyleHive) {
            return centerPos.getY() - com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.VERTICAL_SLAB_HALF_HEIGHT;
        }
        // Build-free: also centred on the queen, so a queen placed mid-structure still covers the floors below her.
        if (isBuildFree()) {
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
        if (isBuildFree()) {
            return centerPos.getY() + com.alien.common.gameplay.hive.config.BuildFreeMode.slabHalfHeight();
        }
        return centerPos.getY() + SLAB_HEIGHT;
    }

    /**
     * Sentinel from {@link #standingFloorY}: no standable ground was found in that column (or its chunk is not loaded).
     */
    public static final int NO_GROUND = Integer.MIN_VALUE;

    /**
     * The Y of the floor block a mob or egg would stand on in this column; standing height is this plus one.
     * <p>
     * Normal and End hives return {@code hiveFloorY()}. In build-free mode that is only the bottom of the band, with
     * nothing carved there, so this searches the column outward from the queen's founding height (down, then up) for a
     * solid top with two dry passable blocks above. Never loads a chunk: unloaded or no standable cell returns
     * {@link #NO_GROUND}.
     */
    public int standingFloorY(net.minecraft.world.level.Level level, int x, int z) {
        if (!isBuildFree() || endStyleHive) {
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
        // The registry's founder lookup is built from this field; rebuild it on the next ask.
        HiveLocationRegistry.INSTANCE.invalidateFounderIndex();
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
     * How long a hive waits before sending another party of the same kind: three Minecraft days, so parties don't drain
     * reserves faster than the hive can breed. A raid should be an event, not a conveyor belt.
     */
    public static final long PARTY_COOLDOWN_TICKS = 3L * 24000L;

    public long lastSurfacePartyTick() {
        return lastSurfacePartyTick;
    }

    public void setLastSurfacePartyTick(long tick) {
        this.lastSurfacePartyTick = Math.max(0L, tick);
    }

    /** Game time of this hive's last raid dispatch, or 0 if it never raided. */
    public long lastRaidDispatchTick() {
        return lastRaidDispatchTick;
    }

    public void setLastRaidDispatchTick(long tick) {
        this.lastRaidDispatchTick = Math.max(0L, tick);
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
     * Whether the founding queen has become reproductive (made her ovipositor). Until then the hive saves biomass for
     * the ovipositor instead of spending it on claims. Set once, saved.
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
     * Founded by a forced empress (a player fed her a royal jelly block). Deliberately faster: the founding core digs
     * at double speed and its royal chamber costs no carving biomass. Saved, since the founding dig spans sessions.
     */
    public boolean isForcedEmpressFounding() {
        return forcedEmpressFounding;
    }

    public void setForcedEmpressFounding(boolean value) {
        this.forcedEmpressFounding = value;
    }

    /**
     * Her queen is molting into an empress in place. A saved marker for inspection only: nothing gates on it, because
     * succession never misfires during a molt (the molting queen stays loaded until the empress replaces her in the
     * same tick). Set by evolve-in-place; cleared when the empress emerges or the molt is abandoned.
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
     * Siege clock: territory attrition needs prolonged combat (about 15 minutes of active aggro), not brief skirmishes.
     * Members record qualifying hits here (the Alien hurt hook); PopulationPressureDecayTask turns them into siege
     * time.
     */
    public long lastCombatDamageTick() {
        return lastCombatDamageTick;
    }

    /**
     * A war decided on but not started. {@code slabsMeet} picks the wait rule: three days of grace for hives in the
     * same band, or the fifty-member threshold for shared ground at different levels. {@code extensions} counts
     * three-day reprieves already granted; after two the war starts regardless.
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

    /** Records a new enemy. Returns true only the first time this enemy is added, so callers announce once. */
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

    // Structure state accessors.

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
     * Whether a build is mid-carve: from commission until {@code finalizePlacement}, and while a loaded site tag awaits
     * hydration. {@code HiveRouter.route} gates on this, since a mid-carve piece exposes no doorways.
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
     * Whether the active build's last resin payment bounced. Discretionary spends (claims, caste purchases) stand aside
     * while true so biomass finishes the build first. False when nothing is building or payments are going through.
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
            // A new queen chamber brings new salvage containers: drop the cached list so they are used at once.
            if (pieceId.contains("queen_chamber")) {
                com.alien.common.gameplay.hive.structure.carve.HiveSalvage.invalidate(this);
            }
        }
    }

    public HiveLocationReserves localReserves() {
        return localReserves;
    }

    /** Live mutable list of in-flight parties; append/remove and save. */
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

    // Half of Long.MIN_VALUE: "never" must stay far in the past when subtracted from a game time. Long.MIN_VALUE
    // itself overflows to a negative number there, which reads as "just now" forever.
    private long lastVisitPruneTick = Long.MIN_VALUE / 2;

    /**
     * Records a first visit and forgets ones too old to matter. Later visits don't overwrite the first, so this is an
     * order of arrival; old entries age out so the ledger doesn't grow forever in the save.
     */
    public void recordTerritoryVisit(UUID playerId, long tick) {
        territoryVisits.putIfAbsent(playerId, tick);

        // The sweep is O(entries) and this runs for every player in territory on every aggro pass, so prune once a
        // minute.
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
     * Drops a member that left this location (a daughter cut loose to found her own hive, a founder leaving the hive
     * that adopted her) from its loaded and known member sets. Leaving the location faction alone doesn't do it: those
     * sets are filled by territory and only emptied on unload, so she would still count as this hive's queen.
     */
    public static void forgetMember(ResourceLocation locationFactionId, UUID uuid) {
        var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(locationFactionId));
        if (location == null) {
            return;
        }
        var changed = removeFrom(location.loadedMembersByType, uuid);
        changed |= removeFrom(location.knownMembersByType, uuid);
        if (
            changed && Alien.MOD.factions().get(location.lineageFactionId()) instanceof com.blib.api.common.faction.v1.Faction<?> faction
                && faction.data() instanceof LineageFactionData lineage
        ) {
            lineage.markDirty();
        }
    }

    private static boolean removeFrom(Map<EntityType<?>, Set<UUID>> byType, UUID uuid) {
        var changed = false;
        var iterator = byType.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getValue().remove(uuid)) {
                changed = true;
                if (entry.getValue().isEmpty()) {
                    iterator.remove();
                }
            }
        }
        return changed;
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
     * Game time the last daughter promotion started, or 0. Separate from the shared spread clock
     * ({@link #lastAbstractSpreadTick()}), which only stops double-counting and is measured in minutes; this is the
     * seven-day pacing between daughters.
     */
    public long lastDaughterFoundedTick() {
        return lastDaughterFoundedTick;
    }

    public void setLastDaughterFoundedTick(long lastDaughterFoundedTick) {
        this.lastDaughterFoundedTick = Math.max(0L, lastDaughterFoundedTick);
    }

    /** See the {@code pendingFounderTag} field. */
    public @Nullable net.minecraft.nbt.CompoundTag pendingFounderTag() {
        return pendingFounderTag;
    }

    public void setPendingFounderTag(@Nullable net.minecraft.nbt.CompoundTag tag) {
        this.pendingFounderTag = tag;
    }

    /** See the {@code pendingEmpressTag} field. */
    public @Nullable net.minecraft.nbt.CompoundTag pendingEmpressTag() {
        return pendingEmpressTag;
    }

    public void setPendingEmpressTag(@Nullable net.minecraft.nbt.CompoundTag tag) {
        this.pendingEmpressTag = tag;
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

    /** Ticks left on the hive-wide burnt-resin repair cooldown (0 = none). */
    public int burnRepairCooldownTicks() {
        return burnRepairCooldownTicks;
    }

    public void setBurnRepairCooldownTicks(int ticks) {
        burnRepairCooldownTicks = Math.max(0, ticks);
    }

    /**
     * Per-server-tick driver: decays combat respite, picks the leader, lazily creates and updates the boss bar, then
     * runs structure upkeep.
     */
    public void tick(MinecraftServer server, LineageFactionData lineage) {
        decayCombatRespite();
        leadership.pickBestLeader(loadedMembersByType);

        if (bossBar == null) {
            bossBar = new HiveLocationBossBar(this, lineage.variant(), () -> HiveLocationRegistry.INSTANCE.config());
        }

        bossBar.tick(server, lineage.variant(), lineage);

        tickStructureUpkeep(server);

        // TODO: periodic outer-edge reserve top-up is not hooked in yet.
    }

    /**
     * Reports a block break inside this hive so the damaged piece is scanned within a second or so. Bounded at
     * {@code MAX_FLAGGED_BREACH_CHUNKS} (a nuke breaks a lot of blocks); overflow falls back to the cursor sweep.
     */
    public void flagBreachAt(BlockPos pos) {
        flagBreachAt(pos, null);
    }

    /**
     * Records a broken hive block and what was there, so it can simply be put back. This is what lets corridors (which
     * have no structure piece to re-stamp) heal, and the repair is a map lookup and one setBlock. Bounded at
     * {@code MAX_FLAGGED_BREACH_CELLS}, oldest first.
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

    /**
     * Hive upkeep: keeps finished pieces as built - walls repaired, air cells cleared, interiors dry - since liquids,
     * falling terrain and players change them afterwards. One piece per beat, round-robin, loaded chunks only,
     * repeating forever. See {@code HiveStructureUpkeep} for what is preserved (jelly vats, resin).
     */
    private void tickStructureUpkeep(MinecraftServer server) {
        // Repair crews beat faster than the detector: steering, gait and progress need a 1-second cadence even
        // though new damage is only looked for every UPKEEP_INTERVAL_TICKS.
        if (ageInTicks % com.alien.common.gameplay.hive.structure.HiveBreachRepair.TICK_INTERVAL == 0 && !builtPlacements.isEmpty()) {
            var repairLevel = server.getLevel(dimension);
            if (repairLevel != null) {
                com.alien.common.gameplay.hive.structure.HiveBreachRepair.tick(repairLevel, this);
            }
        }
        // Fast lane: a reported break is scanned on the repair beat, so a hole is noticed in about a second at any hive
        // size.
        if (
            ageInTicks % com.alien.common.gameplay.hive.structure.HiveBreachRepair.TICK_INTERVAL == 0
                && !flaggedBreachChunks.isEmpty()
        ) {
            var flagged = flaggedBreachChunks.iterator();
            var damagedChunk = flagged.next();
            flagged.remove();

            var flaggedLevel = server.getLevel(dimension);
            if (flaggedLevel != null) {
                // Placements are keyed by the piece's origin chunk, not every chunk it covers: find the piece first.
                var flaggedOrigin = com.alien.common.gameplay.hive.structure.HiveStructureUpkeep
                    .originCovering(flaggedLevel, this, damagedChunk);
                var flaggedPlacement = flaggedOrigin == null ? null : builtPlacements.get(flaggedOrigin);
                if (flaggedPlacement != null) {
                    com.alien.common.gameplay.hive.structure.HiveStructureUpkeep
                        .tickPiece(flaggedLevel, this, flaggedOrigin, flaggedPlacement);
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
     * Drops every player from this location's boss bar without tearing it down. For a dead but not yet unregistered
     * location, whose bar would otherwise never re-evaluate visibility.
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
        if (lastRaidDispatchTick > 0L) {
            tag.putLong(NBT_LAST_RAID_DISPATCH_TICK, lastRaidDispatchTick);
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
        if (pendingFounderTag != null) {
            tag.put(NBT_PENDING_FOUNDER, pendingFounderTag.copy());
        }
        if (pendingEmpressTag != null) {
            tag.put(NBT_PENDING_EMPRESS, pendingEmpressTag.copy());
        }
        if (empressRescuesReceived > 0) {
            tag.putInt(NBT_EMPRESS_RESCUES_RECEIVED, empressRescuesReceived);
        }
        // Only saved when it differs from the fresh-location default, so untouched locations' NBT is unchanged.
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
        }
        // The End-hive records are saved whether or not the hive has fought; inside the combat block a never-fought
        // hive lost its broken-vent record and its cull clock on every restart.
        if (endPureBankSinceMillis != 0L) {
            tag.putLong(NBT_END_PURE_BANK_SINCE_MILLIS, endPureBankSinceMillis);
        }
        if (!endWorkerVentedChunks.isEmpty()) {
            tag.putLongArray(NBT_END_WORKER_VENTED_CHUNKS, endWorkerVentedChunks.stream().mapToLong(Long::longValue).toArray());
        }
        // Saved unconditionally; inside the combat block above, a never-fought End-style hive lost it on every save.
        tag.putBoolean(NBT_END_STYLE_HIVE, endStyleHive);
        tag.putBoolean(NBT_FOUND_IN_PLACE, foundInPlace);
        if (buildFreeKnown) {
            tag.putBoolean(NBT_BUILD_FREE, buildFree);
        }
        if (!invasion.isEmpty()) {
            tag.put(NBT_INVASION, invasion.save());
        }
        if (!supportPillarChunks.isEmpty()) {
            tag.putLongArray(NBT_SUPPORT_PILLAR_CHUNKS, supportPillarChunks.stream().mapToLong(Long::longValue).toArray());
        }
        if (!sealedDoorCells.isEmpty()) {
            tag.putLongArray(NBT_SEALED_DOOR_CELLS, sealedDoorCells.stream().mapToLong(Long::longValue).toArray());
        }
        if (!openedDoorCells.isEmpty()) {
            tag.putLongArray(NBT_OPENED_DOOR_CELLS, openedDoorCells.stream().mapToLong(Long::longValue).toArray());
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

        // Structure state: per-chunk role + piece, and frontier sockets.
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

        // Broken corridor and wall blocks outside the stamped pieces. Saved because nothing can re-detect them: they
        // have no template, so a hole made just before a restart was never repaired.
        if (!flaggedBreachCells.isEmpty()) {
            var cells = new ListTag();

            for (var cell : flaggedBreachCells.entrySet()) {
                var row = new CompoundTag();
                row.putLong("Pos", cell.getKey().asLong());
                row.put("State", net.minecraft.nbt.NbtUtils.writeBlockState(cell.getValue()));
                cells.add(row);
            }

            tag.put(NBT_BREACH_CELLS, cells);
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

        // The in-progress build saves on its location. A never-hydrated tag is re-saved as-is, so a hive that never
        // ticks loaded this session still keeps its site.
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
        location.lastRaidDispatchTick = Math.max(0L, tag.getLong(NBT_LAST_RAID_DISPATCH_TICK));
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
        location.pendingFounderTag = tag.contains(NBT_PENDING_FOUNDER, net.minecraft.nbt.Tag.TAG_COMPOUND)
            ? tag.getCompound(NBT_PENDING_FOUNDER)
            : null;
        location.pendingEmpressTag = tag.contains(NBT_PENDING_EMPRESS, net.minecraft.nbt.Tag.TAG_COMPOUND)
            ? tag.getCompound(NBT_PENDING_EMPRESS)
            : null;
        location.empressRescuesReceived = Math.max(0, tag.getInt(NBT_EMPRESS_RESCUES_RECEIVED));
        // Older saves load with the constructor defaults (fund available, nothing accrued), so no migration is needed.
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
        // Saves from before hives kept their own mode take the configured setting once the config is read
        // (resolveLegacyBuildFree, from Alien's config load), then keep it.
        location.buildFreeKnown = tag.contains(NBT_BUILD_FREE);
        location.buildFree = location.buildFreeKnown && tag.getBoolean(NBT_BUILD_FREE);
        if (tag.contains(NBT_INVASION, net.minecraft.nbt.Tag.TAG_COMPOUND)) {
            location.invasion.load(tag.getCompound(NBT_INVASION));
        }
        for (var packed : tag.getLongArray(NBT_SUPPORT_PILLAR_CHUNKS)) {
            location.supportPillarChunks.add(packed);
        }
        for (var packed : tag.getLongArray(NBT_SEALED_DOOR_CELLS)) {
            location.sealedDoorCells.add(packed);
        }
        for (var packed : tag.getLongArray(NBT_OPENED_DOOR_CELLS)) {
            location.openedDoorCells.add(packed);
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

        // Structure state: per-chunk role + piece, and frontier sockets. Absent on older saves (empty defaults).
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
        var breachCells = tag.getList(NBT_BREACH_CELLS, Tag.TAG_COMPOUND);

        for (var i = 0; i < breachCells.size() && i < MAX_FLAGGED_BREACH_CELLS; i++) {
            var row = breachCells.getCompound(i);
            var state = net.minecraft.nbt.NbtUtils.readBlockState(
                BuiltInRegistries.BLOCK.asLookup(),
                row.getCompound("State")
            );

            // A block whose mod is gone reads as air: nothing to put back.
            if (!state.isAir()) {
                location.flaggedBreachCells.put(BlockPos.of(row.getLong("Pos")), state);
            }
        }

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
