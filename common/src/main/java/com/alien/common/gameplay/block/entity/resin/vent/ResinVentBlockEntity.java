package com.alien.common.gameplay.block.entity.resin.vent;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.vent.HiveVents;
import com.alien.common.gameplay.hive.vent.VentKind;
import com.alien.common.gameplay.level.gameevent.listener.CryForHelpListener;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import com.blib.api.common.time.v1.Cooldown;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.BlockPositionSource;
import net.minecraft.world.level.gameevent.GameEventListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;

/**
 * Vent block entity. Binds to the {@link HiveLocation} that owns its chunk (or its recorded owner); when that
 * location's strain matches the vent's, the vent registers with its
 * {@link com.alien.common.gameplay.hive.vent.HiveVentManager} so AI queries can find it.
 */
public class ResinVentBlockEntity extends BlockEntity implements GameEventListener.Provider<CryForHelpListener> {

    private static final String KIND_TAG = "avp_vent_kind";

    private static final String KIND_CLASSIFIER_VERSION_TAG = "avp_vent_kind_classifier_version";

    /** How often a bound vent re-resolves which hive owns it. A throttle, not state: not saved or synced. */
    private static final int BINDING_REFRESH_INTERVAL_TICKS = 20;

    /** How often an unowned vent retries. Longer than the bound interval because this path runs findNearestInDim. */
    private static final int UNBOUND_RETRY_INTERVAL_TICKS = 100;

    /** Consecutive failed lookups before a vent accepts that its hive is gone. */
    private static final int ORPHAN_STRIKES_BEFORE_DORMANT = 5;

    /**
     * How often a hiveless vent looks again after its strikes run out. Once DORMANT it stops ticking altogether, so in
     * practice this is never reached: a dormant vent wakes only when a hive claims its chunk
     * ({@code HiveLocationClaims.reviveDormantVents}).
     */
    private static final int DORMANT_RETRY_INTERVAL_TICKS = 20 * 180;

    private int orphanStrikes;

    private int ticksSinceBindingRefresh;

    /**
     * Bump when the kind-classification rule changes and saved kinds must be corrected. Version 2 is the shelf-aware
     * surface test; ceiled-dimension vents classified before it re-run classification once.
     */
    private static final int KIND_CLASSIFIER_VERSION = 2;

    private int kindClassifierVersion = 0;

    /** Deliberate placements carry an authoritative kind; stamp them current so the heal pass never re-derives them. */
    public void markKindCurrent() {
        kindClassifierVersion = KIND_CLASSIFIER_VERSION;
    }

    private static final String RETIRED_TAG = "avp_vent_retired";

    /**
     * Set on a surface vent that was retired to FRONTIER on purpose (an unreachable host door that was moved). Saved,
     * so the once-a-second stale-frontier pass never promotes it back to SURFACE.
     */
    private boolean retired;

    public boolean isRetired() {
        return retired;
    }

    /**
     * Set once the stale-frontier pass has checked this vent since it loaded. Not saved: a reload checks it once more.
     */
    private boolean frontierChecked;

    /**
     * {@return true the first time it is asked after this vent loads} so the stale-frontier pass checks it only once.
     */
    public boolean claimFrontierCheck() {
        if (frontierChecked) {
            return false;
        }
        frontierChecked = true;
        return true;
    }

    /** Retires this vent as a FRONTIER vent for good: no pass may promote it back to SURFACE. */
    public void retireToFrontier() {
        this.kind = VentKind.FRONTIER;
        this.retired = true;
        kindClassifierVersion = KIND_CLASSIFIER_VERSION;
        setChanged();
    }

    private static final String BOUND_TAG = "BoundLocationId";

    /** Extra chunks past a hive's territory radius that a legacy orphan vent may be adopted from. */
    private static final int LEGACY_ORPHAN_DRIFT_CHUNKS = 6;

    private final Cooldown alienSpawnCooldown;

    private final CryForHelpListener cryForHelpListener;

    private @Nullable HiveLocationId boundLocationId;

    /**
     * What this vent is FOR. Null until classified: template-stamped structure vents never carry one from placement,
     * and neither does any vent from a world that predates vent kinds. Both are resolved on first tick and persisted.
     */
    private @Nullable VentKind kind;

    public ResinVentBlockEntity(BlockPos blockPos, BlockState blockState) {
        super(AlienBlockEntityTypes.RESIN_VENT.get(), blockPos, blockState);

        var positionSource = new BlockPositionSource(blockPos);

        // 5 s per vent: the cry-for-help fires on every hit a hive member takes and every vent in earshot answers, so
        // vent density stays the difficulty dial and this only caps how fast one vent can pump.
        this.alienSpawnCooldown = Cooldown.withCooldownTime("spawnAlienCooldown", Duration.ofSeconds(5));
        this.cryForHelpListener = new CryForHelpListener(positionSource);
    }

    public Cooldown getAlienSpawnCooldown() {
        return alienSpawnCooldown;
    }

    public @Nullable HiveLocationId getBoundLocationId() {
        return boundLocationId;
    }

    public @Nullable VentKind getKind() {
        return kind;
    }

    /** Stamp a vent with its role at placement time (surface parties and frontier builders both do this). */
    public void setKind(VentKind kind) {
        this.kind = kind;
        setChanged();
    }

    /** Bind this vent to its owning hive at placement, so ownership survives reloads and unclaimed ground. */
    public void setBoundLocation(@Nullable HiveLocationId locationId) {
        this.boundLocationId = locationId;
        setChanged();
    }

    @Override
    protected void saveAdditional(@NotNull CompoundTag compoundTag, @NotNull HolderLookup.Provider provider) {
        super.saveAdditional(compoundTag, provider);
        if (kind != null) {
            compoundTag.putString(KIND_TAG, kind.name());
        }
        if (kindClassifierVersion > 0) {
            compoundTag.putInt(KIND_CLASSIFIER_VERSION_TAG, kindClassifierVersion);
        }
        if (retired) {
            compoundTag.putBoolean(RETIRED_TAG, true);
        }
        // Persist the owner: getByChunk only knows claimed chunks, so a surface vent on unclaimed ground would never be
        // re-owned after a reload.
        if (boundLocationId != null) {
            compoundTag.putString(BOUND_TAG, boundLocationId.value().toString());
        }
    }

    @Override
    protected void loadAdditional(@NotNull CompoundTag compoundTag, @NotNull HolderLookup.Provider provider) {
        super.loadAdditional(compoundTag, provider);
        kind = compoundTag.contains(KIND_TAG) ? VentKind.byName(compoundTag.getString(KIND_TAG)) : null;
        kindClassifierVersion = compoundTag.contains(KIND_CLASSIFIER_VERSION_TAG)
            ? compoundTag.getInt(KIND_CLASSIFIER_VERSION_TAG)
            : 0;
        retired = compoundTag.getBoolean(RETIRED_TAG);
        boundLocationId = compoundTag.contains(BOUND_TAG)
            ? HiveLocationId.of(net.minecraft.resources.ResourceLocation.parse(compoundTag.getString(BOUND_TAG)))
            : null;
    }

    public @Nullable HiveLocation getBoundLocation() {
        return boundLocationId == null ? null : HiveLocationRegistry.INSTANCE.get(boundLocationId);
    }

    public static void serverTick(Level level, BlockPos ventPos, BlockState blockState, ResinVentBlockEntity vent) {
        // The cooldown is the only thing here that genuinely needs twenty ticks a second.
        vent.alienSpawnCooldown.tick();

        // Binding refresh, throttled: a world can have hundreds of vents, and an unowned vent runs findNearestInDim (up
        // to about a million iterations). Bound vents re-check once a second, unowned ones every five seconds, and
        // after ORPHAN_STRIKES_BEFORE_DORMANT failures (a dead hive's leftovers) only every few minutes.
        var interval = vent.boundLocationId != null
            ? BINDING_REFRESH_INTERVAL_TICKS
            : vent.orphanStrikes >= ORPHAN_STRIKES_BEFORE_DORMANT
                ? DORMANT_RETRY_INTERVAL_TICKS
                : UNBOUND_RETRY_INTERVAL_TICKS;

        if (++vent.ticksSinceBindingRefresh < interval) {
            return;
        }

        vent.ticksSinceBindingRefresh = 0;

        var ventVariantTypeOption = AlienVariantTypes.getFor(blockState);
        if (ventVariantTypeOption.isNone()) {
            return;
        }
        var ventVariant = ventVariantTypeOption.unwrap().variant();

        // Re-resolve: the chunk's owning location may have changed (claim transfer or death).
        var owningLocation = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), new ChunkPos(ventPos));

        // getByChunk only knows claimed chunks; a surface vent on unclaimed frontier ground falls back to its recorded
        // owner.
        if (owningLocation == null && vent.boundLocationId != null) {
            owningLocation = HiveLocationRegistry.INSTANCE.get(vent.boundLocationId);
        }

        // Legacy vents placed before owners were saved: a vent with a kind is a real placed vent, so adopt the nearest
        // same-strain hive within territory range and record it.
        if (owningLocation == null && vent.kind != null) {
            var nearest = HiveLocationRegistry.INSTANCE.findNearestInDim(level.dimension(), ventPos);
            if (nearest != null) {
                var config = HiveLocationRegistry.INSTANCE.config();
                // Surface parties roam a few chunks past the claim before dropping a vent, so allow that slack.
                var rangeChunks = config.maxTerritoryRadiusChunks() + LEGACY_ORPHAN_DRIFT_CHUNKS;
                var ventChunk = new ChunkPos(ventPos);
                var centerChunk = new ChunkPos(nearest.centerPos());
                var within = Math.max(
                    Math.abs(ventChunk.x - centerChunk.x),
                    Math.abs(ventChunk.z - centerChunk.z)
                ) <= rangeChunks;
                if (within && nearest.lineageVariantOrNull() == ventVariant) {
                    owningLocation = nearest;
                    vent.setBoundLocation(nearest.id());
                }
            }
        }

        if (owningLocation == null) {
            vent.orphanStrikes = Math.min(vent.orphanStrikes + 1, ORPHAN_STRIKES_BEFORE_DORMANT);

            // The hive is gone: go dormant. DORMANT makes getTicker return null, so this block entity stops ticking
            // entirely. Flag 2 (clients only, no neighbour updates) to avoid filling the scheduled-tick queue.
            if (
                vent.orphanStrikes >= ORPHAN_STRIKES_BEFORE_DORMANT
                    && level != null
                    && !blockState.getValue(com.alien.common.gameplay.block.resin.vent.ResinVentBlock.DORMANT)
            ) {
                level.setBlock(
                    ventPos,
                    blockState.setValue(com.alien.common.gameplay.block.resin.vent.ResinVentBlock.DORMANT, true),
                    net.minecraft.world.level.block.Block.UPDATE_CLIENTS
                );
            }
            // Genuinely ownerless: neither a claimed chunk nor a live recorded owner. Drop the binding.
            if (vent.boundLocationId != null) {
                vent.boundLocationId = null;
                vent.setChanged(); // saved, or the binding came back on reload
            }
            return;
        }

        // The owning location's lineage strain must match the vent's, or the vent isn't part of that hive's network.
        var lineageFaction = com.alien.Alien.MOD.factions().get(owningLocation.lineageFactionId());
        if (
            lineageFaction == null
                || !(lineageFaction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage)
                || lineage.variant() != ventVariant
        ) {
            // Strain mismatch: disown.
            if (vent.boundLocationId != null) {
                vent.boundLocationId = null;
                vent.setChanged(); // saved, or the binding came back on reload
            }
            return;
        }

        // Bound to this location: register the vent with its vent manager.
        vent.boundLocationId = owningLocation.id();
        vent.orphanStrikes = 0;

        if (vent.kind == null) {
            // Template-stamped, or from a world older than vent kinds: classify once and save it.
            var config = HiveLocationRegistry.INSTANCE.config();
            vent.setKind(
                HiveVents.classifyUntagged(level, owningLocation, ventPos, config.surfacePartySurfaceBandBlocks())
            );
            vent.kindClassifierVersion = KIND_CLASSIFIER_VERSION;
        } else if (
            vent.kindClassifierVersion < KIND_CLASSIFIER_VERSION
                && level != null
                && level.dimensionType().hasCeiling()
        ) {
            // One-time heal for kinds misclassified against the roof heightmap (see KIND_CLASSIFIER_VERSION): in a
            // ceiled dimension, re-derive the kind with the shelf-aware rule. The version stamp stops it running again.
            var config = HiveLocationRegistry.INSTANCE.config();
            vent.setKind(
                HiveVents.classifyUntagged(level, owningLocation, ventPos, config.surfacePartySurfaceBandBlocks())
            );
            vent.kindClassifierVersion = KIND_CLASSIFIER_VERSION;
            vent.setChanged();
        }
        if (vent.kindClassifierVersion < KIND_CLASSIFIER_VERSION) {
            // Sky dimension: the old rule was already correct; just retire the heal check.
            vent.kindClassifierVersion = KIND_CLASSIFIER_VERSION;
            vent.setChanged();
        }

        owningLocation.ventManager().addVent(ventPos, vent.kind);
    }

    @Override
    public @NotNull CryForHelpListener getListener() {
        return cryForHelpListener;
    }
}
