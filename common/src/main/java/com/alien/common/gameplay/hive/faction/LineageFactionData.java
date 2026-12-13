package com.alien.common.gameplay.hive.faction;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.convoy.Convoy;
import com.alien.common.gameplay.hive.convoy.ConvoyCodec;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.common.faction.v1.FactionData;
import com.blib.api.common.faction.v1.FactionMember;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * One queen's bloodline. Lives in a single dimension, owns one or more {@link HiveLocation}s and may have an empress.
 * Its location records are saved as nested NBT inside the lineage shard.
 */
public class LineageFactionData extends FactionData {

    private static final String NBT_VARIANT_ID = "VariantId";

    private static final String NBT_FACTION_ID = "FactionId";

    private static final String NBT_PARENT_VARIANT_FACTION_ID = "ParentVariantFactionId";

    private static final String NBT_DIMENSION = "Dimension";

    private static final String NBT_FOUNDER_ID = "FounderId";

    private static final String NBT_PARENT_LINEAGE_ID = "ParentLineageId";

    private static final String NBT_SEPARATION_TICK = "SeparationTick";

    private static final String NBT_EMPRESS_ID = "EmpressId";

    private static final String NBT_PRETENDERS = "Pretenders";

    private static final String NBT_SCHISM_GRACE_UNTIL = "SchismGraceUntilTick";

    private static final String NBT_PRETENDER_ID = "Id";

    private static final String NBT_PRETENDER_CROWNED = "CrownedAt";

    private static final String NBT_AGE_IN_TICKS = "AgeInTicks";

    private static final String NBT_PENDING_EMPRESS_EMERGENCE = "PendingEmpressEmergence";

    private static final String NBT_PENDING_EMPRESS_SEAT = "PendingEmpressSeat";

    private static final String NBT_EMPRESS_COOLDOWN_UNTIL = "EmpressCooldownUntil";

    private static final String NBT_EMPRESS_REVEALED = "EmpressRevealed";

    private static final String NBT_LINEAGE_NUMBER = "LineageNumber";

    private static final String NBT_CLEARED_CHUNKS = "ClearedChunks";

    private static final String NBT_CLEARED_CHUNKS_UNTIL = "ClearedChunksUntil";

    private static final String NBT_NEXT_LOCATION_NUMBER = "NextLocationNumber";

    private static final String NBT_LOCATIONS = "Locations";

    private static final String LEGACY_NBT_PENDING_FOUNDER_QUEEN = "PendingFounderQueen";

    private static final String NBT_CONVOYS = "Convoys";

    private static final String NBT_KILL_ATTRIBUTION_BY_PLAYER = "KillAttributionByPlayer";

    private static final String NBT_LINEAGE_KILL_CREDIT_PLAYER_ID = "LineageKillCreditPlayerId";

    private static final String NBT_REMOVAL_REASON = "RemovalReason";

    private static final AlienVariant DEFAULT_VARIANT = AlienVariant.NORMAL;

    private AlienVariant variant;

    /** Own BLib faction id. Set right after the faction is minted so onMemberAdded guards can evict mismatches. */
    private @Nullable ResourceLocation factionId;

    private @Nullable ResourceLocation parentVariantFactionId;

    private ResourceKey<Level> dimension;

    private @Nullable UUID founderId;

    /** The lineage this one broke away from, if any. See AlienTerritoryWarSystem remembrance. */
    private @Nullable ResourceLocation parentLineageId;

    /** Game time the break-away happened, i.e. when the remembrance window starts. */
    private long separationTick;

    private @Nullable UUID empressId;

    /**
     * Every other empress in this lineage, oldest first; {@link #empressId} stays the sovereign. The oldest rules and
     * the next oldest takes over. Kept beside the single sovereign field so its many readers don't change, and crowning
     * time is stored because "oldest" can't be read off a possibly unloaded entity.
     */
    private final java.util.List<Pretender> pretenders = new java.util.ArrayList<>();

    /**
     * A breakaway lineage's head start: game time until which it cannot be absorbed and buys members without paying
     * biomass (jelly is still charged). The free production matters more than the immunity: a lone schism hive needs to
     * grow before a war with its parent is possible.
     */
    private long schismGraceUntilTick;

    /** An empress of this lineage who is not its sovereign, with the game time she was crowned. */
    private record Pretender(
        UUID id,
        long crownedAtGameTime
    ) {}

    /** Never advanced (member shedding is switched off in HiveManager); saved and shown as-is. */
    private long ageInTicks;

    private boolean pendingEmpressEmergence;

    /**
     * The location whose seated queen has been elected empress but has not molted yet. Election is abstract (empressId
     * is set at once); this remembers where the body still has to appear. Cleared when she molts, or when the seat dies
     * or loses its queen (which also releases {@code empressId}).
     */
    private @Nullable HiveLocationId pendingEmpressSeatId;

    /**
     * Game tick before which this lineage may not crown another empress; set when an empress dies, 0 = none. Without it
     * the next scan would elect a successor at once and the kill would mean nothing.
     */
    private long empressCooldownUntilTick;

    /**
     * Her position has been given away by a second rescue into the same hive. One-way; she does not relocate
     * afterwards, and the reveal message is not repeated.
     */
    private boolean empressRevealed;

    /** Per-variant lineage index assigned at mint (used in {@link FactionNaming} paths). -1 = unassigned. */
    private long lineageNumber;

    /** Monotonic per-lineage location counter. Allocated at location mint via {@link #allocateLocationNumber()}. */
    private long nextLocationNumber;

    /** Insertion-ordered so the "oldest location" tiebreak is stable across restarts. */
    private final Map<HiveLocationId, HiveLocation> locationsById;

    /** In-flight convoys belonging to this lineage. Persisted via {@link ConvoyCodec}. */
    private final List<Convoy> convoys;

    /**
     * Player-kill attribution for raid dispatch: game-tick timestamps of each player's kills of this lineage's members.
     * {@link #recordKillByPlayer} prunes entries older than the raid aggro window.
     */
    private final Map<UUID, List<Long>> killAttributionByPlayer;

    private @Nullable UUID lineageKillCreditPlayerId;

    private @Nullable LineageRemovalReason removalReason;

    /**
     * Chunks of this lineage's cleared (killed or decayed) hives, keyed by {@link ChunkPos#toLong()}, with the game
     * time their spread reprieve ends. Pruned as it is read.
     */
    private final Map<Long, Long> clearedChunkReprieveUntil = new HashMap<>();

    public LineageFactionData() {
        this.variant = DEFAULT_VARIANT;
        this.factionId = null;
        this.parentVariantFactionId = null;
        this.dimension = Level.OVERWORLD;
        this.founderId = null;
        this.empressId = null;
        this.ageInTicks = 0L;
        this.pendingEmpressEmergence = false;
        this.pendingEmpressSeatId = null;
        this.empressCooldownUntilTick = 0L;
        this.empressRevealed = false;
        this.lineageNumber = -1L;
        this.nextLocationNumber = 0L;
        this.locationsById = new LinkedHashMap<>();
        this.convoys = new ArrayList<>();
        this.killAttributionByPlayer = new HashMap<>();
        this.lineageKillCreditPlayerId = null;
        this.removalReason = null;
    }

    @Override
    public void onMemberAdded(FactionMember member) {
        markDirty();
    }

    @Override
    public void onMemberAdded(FactionMember member, Entity entity) {
        // Reactive variant guard: lineage factions accept only their own variant. LocationMembership.join and
        // FactionMembershipTransfer.apply catch the common paths; this covers direct addEntity calls.
        if (!FactionVariantPolicy.variantMatches(entity, variant) && factionId != null) {
            Alien.LOGGER.warn(
                "Hive: evicting variant-mismatched member {} (type={}) from lineage {} (variant={})",
                entity.getUUID(),
                entity.getType(),
                factionId,
                variant
            );
            var faction = Alien.MOD.factions().get(factionId);
            if (faction != null) {
                faction.membership().removeMember(member);
            }
            return;
        }

        // The entity is loaded (it was passed here), so route it into loadedMembersByType now: BLib does not fire
        // onMemberLoaded for entities already loaded when added.
        registerLoadedMember(entity);
        markDirty();
    }

    @Override
    public void onMemberRemoved(FactionMember member) {
        if (member instanceof FactionMember.Entity entityMember) {
            for (var location : locationsById.values()) {
                removeLoadedMemberByUuid(location, entityMember.uuid());
                removeKnownMemberByUuid(location, entityMember.uuid());
            }
        }
        markDirty();
    }

    @Override
    public void onMemberLoaded(Entity entity) {
        registerLoadedMember(entity);
    }

    @Override
    public void onMemberUnloaded(Entity entity) {
        // The entity may have crossed into a sister location's territory since loading; remove it from every owned
        // location.
        for (var location : locationsById.values()) {
            removeLoadedMember(location, entity.getType(), entity.getUUID());
        }
    }

    private void registerLoadedMember(Entity entity) {
        var location = locationContaining(entity);
        if (location == null) {
            return;
        }
        location
            .loadedMembersByType()
            .computeIfAbsent(entity.getType(), $ -> new HashSet<>())
            .add(entity.getUUID());
        var addedKnownMember = location
            .knownMembersByType()
            .computeIfAbsent(entity.getType(), $ -> new HashSet<>())
            .add(entity.getUUID());
        if (addedKnownMember) {
            forgetKnownElsewhere(location, entity.getUUID());
            markDirty();
        }
    }

    /**
     * A member is known to one location of the lineage only: the one it was last loaded in. Without this, a member that
     * moved into a sister hive's claim stayed in the old hive's known set for life and counted as that hive's "away"
     * member (CastePopulation.awayXenomorphCount), so an empty hive never decayed and was never spent in a war.
     */
    public void forgetKnownElsewhere(HiveLocation keep, UUID uuid) {
        for (var location : locationsById.values()) {
            if (!location.id().equals(keep.id())) {
                removeKnownMemberByUuid(location, uuid);
            }
        }
    }

    private @Nullable HiveLocation locationContaining(Entity entity) {
        if (!entity.level().dimension().equals(dimension)) {
            return null;
        }
        var chunk = new ChunkPos(entity.blockPosition());
        var hit = HiveLocationRegistry.INSTANCE.getByChunk(dimension, chunk);

        if (hit == null) {
            return null;
        }

        // Cross-lineage same-variant chunk overlaps are possible; only route to a location we actually own.
        return locationsById.containsKey(hit.id()) ? hit : null;
    }

    private static void removeLoadedMember(HiveLocation location, EntityType<?> type, UUID uuid) {
        var perType = location.loadedMembersByType().get(type);
        if (perType == null) {
            return;
        }
        perType.remove(uuid);
        if (perType.isEmpty()) {
            location.loadedMembersByType().remove(type);
        }
    }

    private static void removeLoadedMemberByUuid(HiveLocation location, UUID uuid) {
        var iterator = location.loadedMembersByType().entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            entry.getValue().remove(uuid);
            if (entry.getValue().isEmpty()) {
                iterator.remove();
            }
        }
    }

    private static void removeKnownMemberByUuid(HiveLocation location, UUID uuid) {
        var iterator = location.knownMembersByType().entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            entry.getValue().remove(uuid);
            if (entry.getValue().isEmpty()) {
                iterator.remove();
            }
        }
    }

    public AlienVariant variant() {
        return variant;
    }

    public void setVariant(AlienVariant variant) {
        this.variant = variant;
        markDirty();
    }

    public @Nullable ResourceLocation factionId() {
        return factionId;
    }

    public void setFactionId(ResourceLocation factionId) {
        this.factionId = factionId;
        markDirty();
    }

    public long lineageNumber() {
        return lineageNumber;
    }

    public void setLineageNumber(long lineageNumber) {
        this.lineageNumber = lineageNumber;
        markDirty();
    }

    public long nextLocationNumber() {
        return nextLocationNumber;
    }

    public void setNextLocationNumber(long nextLocationNumber) {
        this.nextLocationNumber = nextLocationNumber;
        markDirty();
    }

    /** Returns the next location number and advances the counter. Monotonic - dead locations don't release numbers. */
    public long allocateLocationNumber() {
        var n = nextLocationNumber++;
        markDirty();
        return n;
    }

    public @Nullable ResourceLocation parentVariantFactionId() {
        return parentVariantFactionId;
    }

    public void setParentVariantFactionId(ResourceLocation parentVariantFactionId) {
        this.parentVariantFactionId = parentVariantFactionId;
        markDirty();
    }

    public ResourceKey<Level> dimension() {
        return dimension;
    }

    public void setDimension(ResourceKey<Level> dimension) {
        this.dimension = dimension;
        markDirty();
    }

    public @Nullable UUID founderId() {
        return founderId;
    }

    public void setFounderId(@Nullable UUID founderId) {
        this.founderId = founderId;
        markDirty();
    }

    public @Nullable ResourceLocation parentLineageId() {
        return parentLineageId;
    }

    public long separationTick() {
        return separationTick;
    }

    /**
     * Records which lineage this one broke away from, and when. The remembrance period (neutral while the daughter
     * leaves and founds) needs the parent link, or every breakaway reads as an unrelated rival.
     */
    public void setParentLineage(@Nullable ResourceLocation parentLineageId, long separationTick) {
        this.parentLineageId = parentLineageId;
        this.separationTick = Math.max(0L, separationTick);
        markDirty();
    }

    public @Nullable UUID empressId() {
        return empressId;
    }

    public void setEmpressId(@Nullable UUID empressId) {
        this.empressId = empressId;
        // A sovereign is not also in the line of succession: a stale record would hand her own dead id back as heir.
        if (empressId != null) {
            pretenders.removeIf(pretender -> pretender.id().equals(empressId));
        }
        markDirty();
    }

    /**
     * Records an empress who is not the sovereign (situation 6, or any rival crowned while one reigns). With no
     * sovereign she simply becomes it.
     */
    public void addPretender(UUID id, long crownedAtGameTime) {
        if (id.equals(empressId)) {
            return;
        }
        if (empressId == null) {
            setEmpressId(id);
            return;
        }
        for (var pretender : pretenders) {
            if (pretender.id().equals(id)) {
                return;
            }
        }
        pretenders.add(new Pretender(id, crownedAtGameTime));
        pretenders.sort(java.util.Comparator.comparingLong(Pretender::crownedAtGameTime));
        markDirty();
    }

    /** Whether this lineage is inside its breakaway grace period. */
    public boolean isInSchismGrace(long gameTime) {
        return gameTime < schismGraceUntilTick;
    }

    public void beginSchismGrace(long untilGameTime) {
        this.schismGraceUntilTick = untilGameTime;
        markDirty();
    }

    public void removePretender(UUID id) {
        if (pretenders.removeIf(pretender -> pretender.id().equals(id))) {
            markDirty();
        }
    }

    /** Every empress of this lineage that is not the sovereign, oldest first. */
    public java.util.List<UUID> pretenders() {
        return pretenders.stream().map(Pretender::id).toList();
    }

    /**
     * Promotes the oldest pretender to sovereign; call when the sovereign dies. Returns false when there is nobody, so
     * the ordinary queenless path (and the crowning cooldown) still runs.
     */
    public boolean promoteNextEmpress() {
        if (pretenders.isEmpty()) {
            return false;
        }
        // Never the dying sovereign's own record (left over from when she was crowned past the line).
        pretenders.removeIf(pretender -> pretender.id().equals(empressId));
        if (pretenders.isEmpty()) {
            return false;
        }
        var heir = pretenders.remove(0);
        setEmpressId(heir.id());
        return true;
    }

    public long ageInTicks() {
        return ageInTicks;
    }

    public boolean pendingEmpressEmergence() {
        return pendingEmpressEmergence;
    }

    public void setPendingEmpressEmergence(boolean pendingEmpressEmergence) {
        this.pendingEmpressEmergence = pendingEmpressEmergence;
        markDirty();
    }

    /** The elected-but-not-yet-molted empress seat, or null. See the field javadoc. */
    public @Nullable HiveLocationId pendingEmpressSeatId() {
        return pendingEmpressSeatId;
    }

    public void setPendingEmpressSeatId(@Nullable HiveLocationId pendingEmpressSeatId) {
        this.pendingEmpressSeatId = pendingEmpressSeatId;
        markDirty();
    }

    /**
     * Locations that still count as hives of this lineage: alive and not exiled empress remnants. Use this anywhere a
     * count drives a decision; raw locationsById() is still right for display.
     */
    public int activeLocationCount() {
        var count = 0;
        for (var location : locationsById().values()) {
            // isAlive() matters: dead locations keep their map entry, and counting them let an empress arrive with only
            // two live
            // hives. The same count gates spread caps, migration, reinforcement, war projection and the schism.
            if (location.isAlive() && !location.isExiled()) {
                count++;
            }
        }
        return count;
    }

    /** True once a second rescue has given her position away. See the field javadoc. */
    public boolean empressRevealed() {
        return empressRevealed;
    }

    public void setEmpressRevealed(boolean empressRevealed) {
        this.empressRevealed = empressRevealed;
        markDirty();
    }

    /** Game tick before which no new empress may be crowned. 0 = none. See the field javadoc. */
    public long empressCooldownUntilTick() {
        return empressCooldownUntilTick;
    }

    public void setEmpressCooldownUntilTick(long empressCooldownUntilTick) {
        this.empressCooldownUntilTick = empressCooldownUntilTick;
        markDirty();
    }

    public Map<HiveLocationId, HiveLocation> locationsById() {
        return locationsById;
    }

    /** Live mutable list of in-flight convoys. Callers should call {@link #markDirty()} after modifying. */
    public List<Convoy> convoys() {
        return convoys;
    }

    public Set<HiveLocationId> locationIds() {
        return locationsById.keySet();
    }

    public void addLocation(HiveLocation location) {
        locationsById.put(location.id(), location);
        markDirty();
    }

    public @Nullable HiveLocation removeLocation(HiveLocationId id) {
        var removed = locationsById.remove(id);
        if (removed != null) {
            markDirty();
        }
        return removed;
    }

    /** Gives the chunks of a cleared hive a spread reprieve until {@code untilTick}. */
    public void recordClearedChunks(java.util.Collection<ChunkPos> chunks, long untilTick) {
        if (chunks.isEmpty()) {
            return;
        }
        for (var chunk : chunks) {
            clearedChunkReprieveUntil.merge(chunk.toLong(), untilTick, Math::max);
        }
        markDirty();
    }

    /** Whether {@code chunk} belonged to a cleared hive of this lineage whose reprieve has not yet run out. */
    public boolean isClearedChunkInReprieve(ChunkPos chunk, long now) {
        if (clearedChunkReprieveUntil.isEmpty()) {
            return false;
        }
        if (clearedChunkReprieveUntil.values().removeIf(until -> until <= now)) {
            markDirty();
        }
        return clearedChunkReprieveUntil.containsKey(chunk.toLong());
    }

    public Map<UUID, List<Long>> killAttributionByPlayer() {
        return killAttributionByPlayer;
    }

    /**
     * Records that {@code playerId} killed a member of this lineage at {@code currentTick}. Prunes timestamps outside
     * the raid aggro window so the list stays bounded.
     */
    public void recordKillByPlayer(UUID playerId, long currentTick, long aggroWindowTicks) {
        var timestamps = killAttributionByPlayer.computeIfAbsent(playerId, $ -> new ArrayList<>());
        if (timestamps.removeIf(t -> currentTick - t > aggroWindowTicks)) {
            markDirty();
        }
        timestamps.add(currentTick);
        lineageKillCreditPlayerId = playerId;
        markDirty();
    }

    public @Nullable UUID lineageKillCreditPlayerId() {
        return lineageKillCreditPlayerId;
    }

    public void recordLineageKillCredit(UUID playerId) {
        lineageKillCreditPlayerId = playerId;
        markDirty();
    }

    /** Count of recent kills by {@code playerId}, dropping entries older than {@code aggroWindowTicks}. */
    public int countRecentKills(UUID playerId, long currentTick, long aggroWindowTicks) {
        var timestamps = killAttributionByPlayer.get(playerId);
        if (timestamps == null) {
            return 0;
        }
        pruneKillTimestamps(playerId, timestamps, currentTick, aggroWindowTicks);
        var pruned = killAttributionByPlayer.get(playerId);
        return pruned == null ? 0 : pruned.size();
    }

    public void clearKillAttributionForPlayer(UUID playerId) {
        if (killAttributionByPlayer.remove(playerId) != null) {
            markDirty();
        }
    }

    private void pruneKillTimestamps(UUID playerId, List<Long> timestamps, long currentTick, long aggroWindowTicks) {
        var changed = timestamps.removeIf(t -> currentTick - t > aggroWindowTicks);
        if (!timestamps.isEmpty()) {
            if (changed) {
                markDirty();
            }
            return;
        }

        if (killAttributionByPlayer.remove(playerId) != null) {
            markDirty();
        }
    }

    public @Nullable LineageRemovalReason removalReason() {
        return removalReason;
    }

    public void setRemovalReason(@Nullable LineageRemovalReason removalReason) {
        this.removalReason = removalReason;
        markDirty();
    }

    public boolean isAlive() {
        return removalReason == null;
    }

    @Override
    public void load(CompoundTag tag) {
        if (tag.contains(NBT_VARIANT_ID)) {
            this.variant = AlienVariant.getById(tag.getByte(NBT_VARIANT_ID)).unwrapOr(DEFAULT_VARIANT);
        }

        if (tag.contains(NBT_FACTION_ID)) {
            this.factionId = ResourceLocation.parse(tag.getString(NBT_FACTION_ID));
        }

        if (tag.contains(NBT_PARENT_VARIANT_FACTION_ID)) {
            this.parentVariantFactionId = ResourceLocation.parse(tag.getString(NBT_PARENT_VARIANT_FACTION_ID));
        }

        if (tag.contains(NBT_DIMENSION)) {
            this.dimension = ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(tag.getString(NBT_DIMENSION)));
        }

        if (tag.hasUUID(NBT_FOUNDER_ID)) {
            this.founderId = tag.getUUID(NBT_FOUNDER_ID);
            if (tag.contains(NBT_PARENT_LINEAGE_ID)) {
                this.parentLineageId = ResourceLocation.tryParse(tag.getString(NBT_PARENT_LINEAGE_ID));
                this.separationTick = tag.getLong(NBT_SEPARATION_TICK);
            }
        }

        // Order is rebuilt from the stored stamps, not list order, so an edited or partial save still gives the right
        // succession.
        pretenders.clear();
        var pretenderList = tag.getList(NBT_PRETENDERS, net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (var index = 0; index < pretenderList.size(); index++) {
            var entry = pretenderList.getCompound(index);
            if (entry.hasUUID(NBT_PRETENDER_ID)) {
                pretenders.add(
                    new Pretender(entry.getUUID(NBT_PRETENDER_ID), entry.getLong(NBT_PRETENDER_CROWNED))
                );
            }
        }
        pretenders.sort(java.util.Comparator.comparingLong(Pretender::crownedAtGameTime));
        this.schismGraceUntilTick = tag.getLong(NBT_SCHISM_GRACE_UNTIL);

        if (tag.hasUUID(NBT_EMPRESS_ID)) {
            this.empressId = tag.getUUID(NBT_EMPRESS_ID);
        }

        this.ageInTicks = tag.getLong(NBT_AGE_IN_TICKS);
        this.pendingEmpressEmergence = tag.getBoolean(NBT_PENDING_EMPRESS_EMERGENCE);

        if (tag.contains(NBT_PENDING_EMPRESS_SEAT)) {
            var seat = ResourceLocation.tryParse(tag.getString(NBT_PENDING_EMPRESS_SEAT));
            this.pendingEmpressSeatId = seat == null ? null : HiveLocationId.of(seat);
        } else {
            this.pendingEmpressSeatId = null;
        }

        this.empressCooldownUntilTick = tag.getLong(NBT_EMPRESS_COOLDOWN_UNTIL);
        this.empressRevealed = tag.getBoolean(NBT_EMPRESS_REVEALED);
        this.lineageNumber = tag.contains(NBT_LINEAGE_NUMBER) ? tag.getLong(NBT_LINEAGE_NUMBER) : -1L;
        this.nextLocationNumber = tag.getLong(NBT_NEXT_LOCATION_NUMBER);

        clearedChunkReprieveUntil.clear();
        var clearedChunks = tag.getLongArray(NBT_CLEARED_CHUNKS);
        var clearedUntil = tag.getLongArray(NBT_CLEARED_CHUNKS_UNTIL);
        for (var i = 0; i < Math.min(clearedChunks.length, clearedUntil.length); i++) {
            clearedChunkReprieveUntil.put(clearedChunks[i], clearedUntil[i]);
        }

        locationsById.clear();
        var removedMismatchedReserveEntries = 0;
        var convertedPendingFounderQueens = 0;
        if (tag.contains(NBT_LOCATIONS)) {
            var listTag = tag.getList(NBT_LOCATIONS, Tag.TAG_COMPOUND);
            for (var i = 0; i < listTag.size(); i++) {
                var locationTag = listTag.getCompound(i);
                var location = HiveLocation.load(locationTag);
                if (locationTag.getBoolean(LEGACY_NBT_PENDING_FOUNDER_QUEEN)) {
                    var queenType = Queen.getType(variant);
                    if (queenType != null) {
                        location.localReserves().tryAdd((EntityType<?>) queenType, 1);
                        convertedPendingFounderQueens++;
                    }
                }
                removedMismatchedReserveEntries += location.localReserves().removeVariantMismatches(variant);
                locationsById.put(location.id(), location);
            }
        }
        if (convertedPendingFounderQueens > 0) {
            markDirty();
        }
        if (removedMismatchedReserveEntries > 0) {
            Alien.LOGGER.warn(
                "Hive: removed {} variant-mismatched reserve entries while loading lineage {} (variant={})",
                removedMismatchedReserveEntries,
                factionId,
                variant
            );
            markDirty();
        }

        convoys.clear();
        if (tag.contains(NBT_CONVOYS)) {
            convoys.addAll(ConvoyCodec.loadAll(tag.getList(NBT_CONVOYS, Tag.TAG_COMPOUND)));
        }

        killAttributionByPlayer.clear();
        if (tag.contains(NBT_KILL_ATTRIBUTION_BY_PLAYER)) {
            var listTag = tag.getList(NBT_KILL_ATTRIBUTION_BY_PLAYER, Tag.TAG_COMPOUND);
            for (var i = 0; i < listTag.size(); i++) {
                var entry = listTag.getCompound(i);
                if (!entry.hasUUID("PlayerId")) {
                    continue;
                }
                var timestampsTag = entry.getList("Timestamps", Tag.TAG_LONG);
                if (timestampsTag.isEmpty()) {
                    continue;
                }
                var timestamps = new ArrayList<Long>();
                for (var j = 0; j < timestampsTag.size(); j++) {
                    if (timestampsTag.get(j) instanceof LongTag timestamp) {
                        timestamps.add(timestamp.getAsLong());
                    }
                }
                if (timestamps.isEmpty()) {
                    continue;
                }
                killAttributionByPlayer.put(entry.getUUID("PlayerId"), timestamps);
            }
        }

        lineageKillCreditPlayerId = tag.hasUUID(NBT_LINEAGE_KILL_CREDIT_PLAYER_ID)
            ? tag.getUUID(NBT_LINEAGE_KILL_CREDIT_PLAYER_ID)
            : null;

        if (tag.contains(NBT_REMOVAL_REASON)) {
            this.removalReason = LineageRemovalReason.load(tag.getCompound(NBT_REMOVAL_REASON));
        }
    }

    @Override
    public void save(CompoundTag tag) {
        tag.putByte(NBT_VARIANT_ID, (byte) variant.getId());

        if (factionId != null) {
            tag.putString(NBT_FACTION_ID, factionId.toString());
        }

        if (parentVariantFactionId != null) {
            tag.putString(NBT_PARENT_VARIANT_FACTION_ID, parentVariantFactionId.toString());
        }

        tag.putString(NBT_DIMENSION, dimension.location().toString());

        if (founderId != null) {
            tag.putUUID(NBT_FOUNDER_ID, founderId);
        }
        if (parentLineageId != null) {
            tag.putString(NBT_PARENT_LINEAGE_ID, parentLineageId.toString());
            tag.putLong(NBT_SEPARATION_TICK, separationTick);
        }

        if (empressId != null) {
            tag.putUUID(NBT_EMPRESS_ID, empressId);
        }
        if (!pretenders.isEmpty()) {
            var pretenderList = new net.minecraft.nbt.ListTag();
            for (var pretender : pretenders) {
                var entry = new net.minecraft.nbt.CompoundTag();
                entry.putUUID(NBT_PRETENDER_ID, pretender.id());
                entry.putLong(NBT_PRETENDER_CROWNED, pretender.crownedAtGameTime());
                pretenderList.add(entry);
            }
            tag.put(NBT_PRETENDERS, pretenderList);
        }
        if (schismGraceUntilTick > 0L) {
            tag.putLong(NBT_SCHISM_GRACE_UNTIL, schismGraceUntilTick);
        }

        tag.putLong(NBT_AGE_IN_TICKS, ageInTicks);
        tag.putBoolean(NBT_PENDING_EMPRESS_EMERGENCE, pendingEmpressEmergence);
        if (pendingEmpressSeatId != null) {
            tag.putString(NBT_PENDING_EMPRESS_SEAT, pendingEmpressSeatId.value().toString());
        }
        tag.putLong(NBT_EMPRESS_COOLDOWN_UNTIL, empressCooldownUntilTick);
        if (empressRevealed) {
            tag.putBoolean(NBT_EMPRESS_REVEALED, true);
        }
        if (lineageNumber >= 0) {
            tag.putLong(NBT_LINEAGE_NUMBER, lineageNumber);
        }
        tag.putLong(NBT_NEXT_LOCATION_NUMBER, nextLocationNumber);

        if (!clearedChunkReprieveUntil.isEmpty()) {
            var clearedChunks = new long[clearedChunkReprieveUntil.size()];
            var clearedUntil = new long[clearedChunks.length];
            var i = 0;
            for (var entry : clearedChunkReprieveUntil.entrySet()) {
                clearedChunks[i] = entry.getKey();
                clearedUntil[i] = entry.getValue();
                i++;
            }
            tag.putLongArray(NBT_CLEARED_CHUNKS, clearedChunks);
            tag.putLongArray(NBT_CLEARED_CHUNKS_UNTIL, clearedUntil);
        }

        var locationsTag = new ListTag();
        for (var location : locationsById.values()) {
            locationsTag.add(location.save());
        }
        tag.put(NBT_LOCATIONS, locationsTag);

        tag.put(NBT_CONVOYS, ConvoyCodec.saveAll(convoys));

        if (!killAttributionByPlayer.isEmpty()) {
            var listTag = new ListTag();
            for (var entry : killAttributionByPlayer.entrySet()) {
                if (entry.getValue().isEmpty()) {
                    continue;
                }
                var entryTag = new CompoundTag();
                entryTag.putUUID("PlayerId", entry.getKey());
                var timestampsTag = new ListTag();
                for (var timestamp : entry.getValue()) {
                    timestampsTag.add(LongTag.valueOf(timestamp));
                }
                entryTag.put("Timestamps", timestampsTag);
                listTag.add(entryTag);
            }
            tag.put(NBT_KILL_ATTRIBUTION_BY_PLAYER, listTag);
        }

        if (lineageKillCreditPlayerId != null) {
            tag.putUUID(NBT_LINEAGE_KILL_CREDIT_PLAYER_ID, lineageKillCreditPlayerId);
        }

        if (removalReason != null) {
            tag.put(NBT_REMOVAL_REASON, LineageRemovalReason.save(removalReason));
        }
    }
}
