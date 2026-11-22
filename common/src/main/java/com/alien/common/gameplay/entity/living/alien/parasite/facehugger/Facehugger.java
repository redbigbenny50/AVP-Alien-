package com.alien.common.gameplay.entity.living.alien.parasite.facehugger;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.parasite.Parasite;
import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.ai.FacehuggerGOAP;
import com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.Carrier;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienGameRules;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.entity.v1.EntitySenseCache;
import com.blib.api.common.entity.v1.EntitySenseCacheUser;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.blib.api.common.pathfinding.v1.cache.TerrainCacheRegistry;
import com.blib.api.common.pathfinding.v1.evaluator.PathSurfaceConfig;
import com.blib.api.common.pathfinding.v1.evaluator.PathWaterConfig;
import com.blib.api.common.pathfinding.v1.evaluator.TerrainEvaluatorConfig;
import com.blib.api.common.pathfinding.v1.feature.PathfindingProfile;
import com.blib.api.common.pathfinding.v1.movement.PathSurfaceClimber;
import com.blib.api.common.pathfinding.v1.movement.SurfaceClimbState;
import com.blib.api.common.pathfinding.v1.navigator.PathNavigator;
import com.blib.api.common.pathfinding.v1.navigator.PathNavigatorConfig;
import com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser;
import com.blib.api.common.pathfinding.v1.search.SearchConfig;
import com.blib.api.common.pathfinding.v1.terrain.TerrainClassifiers;
import com.blib.api.common.pathfinding.v1.terrain.TerrainType;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class Facehugger extends Parasite implements EntitySenseCacheUser, GOAPUser<Facehugger>, PathNavigatorUser, PathSurfaceClimber {

    public static AttributeSupplier.Builder createFacehuggerAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 0f)
            .add(Attributes.ARMOR_TOUGHNESS, 0f)
            .add(Attributes.ATTACK_DAMAGE, 0f)
            .add(Attributes.FOLLOW_RANGE, 35F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 0.15F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.1F);
    }

    public final DataAccessor<Boolean> isLunging;

    private final FacehuggerAnimationDispatcher animationDispatcher;

    private final EntitySenseCache entitySenseCache;

    private final FacehuggerData data;

    public Facehugger(EntityType<? extends Facehugger> entityType, Level level) {
        super(entityType, level);
        this.isLunging = new DataAccessor<>(this, AlienDataSyncKeys.FACEHUGGER_IS_LUNGING.get());
        this.animationDispatcher = new FacehuggerAnimationDispatcher(this);
        this.entitySenseCache = EntitySenseCache.builder(this)
            .withScanRadius(40)
            .build();
        this.data = new FacehuggerData(this);
        this.pathNavigator = createPathNavigator(level);
    }

    // ---------------------------------------------------------------- BLib pathfinding + wall climbing (Nov 9)

    /**
     * Nov 9 - [stated] "Face huggers yes": they climb walls and ceilings at full speed, like the drones. That needed
     * them on BLib's pathfinder - they walked with vanilla navigation, which can never plan a climb - so this is also
     * the move off vanilla navigation for every facehugger movement (chasing a host, reaching a carrier, wandering).
     * <p>
     * Climbing is allowed only while it has a host to reach, exactly like a xenomorph's chase, and BLib still plans a
     * climb only when walking cannot reach the host or reaches one above only by a long way round. A facehugger has no
     * crawl clips, so on a wall it plays its run cycle while moving and its idle while still.
     * </p>
     */
    // Nov 10 - defined by this class itself: vanilla warns when synced data is defined from another class.
    private static final SurfaceClimbState.Sync CLIMB_SYNC = new SurfaceClimbState.Sync(
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Facehugger.class,
            net.minecraft.network.syncher.EntityDataSerializers.BYTE
        ),
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Facehugger.class,
            net.minecraft.network.syncher.EntityDataSerializers.VECTOR3
        ),
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Facehugger.class,
            net.minecraft.network.syncher.EntityDataSerializers.VECTOR3
        ),
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Facehugger.class,
            net.minecraft.network.syncher.EntityDataSerializers.FLOAT
        ),
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Facehugger.class,
            net.minecraft.network.syncher.EntityDataSerializers.BYTE
        ),
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Facehugger.class,
            net.minecraft.network.syncher.EntityDataSerializers.FLOAT
        )
    );

    private final SurfaceClimbState climbState = new SurfaceClimbState(this, CLIMB_SYNC);

    /** Full climb speed with ceilings; lets go from up to 15 blocks, the deepest drop an alien takes no damage from. */
    private static final PathSurfaceConfig SURFACE_CONFIG = PathSurfaceConfig.wallsAndCeilings(1.5f, 15);

    private final PathNavigator pathNavigator;

    private PathNavigator createPathNavigator(Level level) {
        var evaluatorConfig = TerrainEvaluatorConfig.builder()
            .addTerrain(TerrainType.GROUND, 1.0f)
            .addTerrain(TerrainType.WATER, 1.5f)
            // Nov 10 - a nether facehugger treats lava exactly like water, as the nether xenomorphs do.
            .withTerrainClassifier(
                isNetherAfflicted() ? TerrainClassifiers.GROUND_AND_SWIM_FLUIDS : TerrainClassifiers.GROUND_AND_WATER
            )
            .withAquaticConfig(
                isNetherAfflicted()
                    ? com.blib.api.common.pathfinding.v1.evaluator.PathAquaticConfig.lavaSwimmer()
                    : com.blib.api.common.pathfinding.v1.evaluator.PathAquaticConfig.DEFAULT
            )
            .withEntitySize(1, 1)
            .withWaterConfig(PathWaterConfig.enabled(1))
            .withSurfaceConfig(SURFACE_CONFIG)
            .withMaxFallDistance(14)
            .build();

        var navigatorConfig = PathNavigatorConfig.builder(evaluatorConfig)
            .withSearchConfig(SearchConfig.fromFollowRange((float) getAttributeValue(Attributes.FOLLOW_RANGE)))
            .withPathfindingProfile(PathfindingProfile.LEGACY_PERMISSIVE)
            .build();

        return new PathNavigator(
            level,
            navigatorConfig,
            TerrainCacheRegistry.getOrCreate(level, evaluatorConfig.getTerrainClassifier())
        );
    }

    @Override
    public PathNavigator getPathNavigator() {
        return pathNavigator;
    }

    /**
     * Nov 10 - a nether facehugger swims through lava the way vanilla swims a mob through water (the same propulsion,
     * the same 0.8 drag, a gentle sink) instead of sinking like a stone. Every other case is vanilla.
     */
    @Override
    public void travel(net.minecraft.world.phys.Vec3 movement) {
        if (isControlledByLocalInstance() && isNetherAfflicted() && isInLava()) {
            moveRelative(0.02F, movement);
            move(net.minecraft.world.entity.MoverType.SELF, getDeltaMovement());
            setDeltaMovement(getDeltaMovement().scale(0.8D).add(0.0D, -0.005D, 0.0D));
            return;
        }

        super.travel(movement);
    }

    @Override
    protected void defineSynchedData(net.minecraft.network.syncher.SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        CLIMB_SYNC.defineDefaults(builder);
    }

    /** Nov 10 - how long a host stays chased after it was last seen, in ticks. */
    private static final int PURSUIT_MEMORY_TICKS = 10 * 20;

    /** How far a remembered host may be and still be chased, in blocks. */
    private static final double PURSUIT_MEMORY_RANGE = 32.0;

    private @Nullable LivingEntity pursuedHost;

    private int pursuedHostSeenTick;

    /**
     * Nov 10 - notes the nearest host this facehugger can see right now, from its target sensor. See
     * {@link #rememberedPursuit}.
     *
     * @param seenHosts the hosts it can see this scan
     */
    public void rememberPursuit(java.util.List<LivingEntity> seenHosts) {
        LivingEntity nearest = null;
        var best = Double.MAX_VALUE;

        for (var host : seenHosts) {
            var distance = distanceToSqr(host);

            if (distance < best && getSensing().hasLineOfSight(host)) {
                best = distance;
                nearest = host;
            }
        }

        if (nearest != null) {
            pursuedHost = nearest;
            pursuedHostSeenTick = tickCount;
        }
    }

    /**
     * {@return the host it last saw, while that was recent enough to keep chasing it without sight, else null} [log] a
     * facehugger climbing a cliff lost sight of the player over the lip and abandoned the climb part way up; this keeps
     * the chase going for ten seconds after the last sighting, within 32 blocks.
     */
    public @Nullable LivingEntity rememberedPursuit() {
        var host = pursuedHost;

        if (
            host == null
                || !host.isAlive()
                || tickCount - pursuedHostSeenTick > PURSUIT_MEMORY_TICKS
                || distanceToSqr(host) > PURSUIT_MEMORY_RANGE * PURSUIT_MEMORY_RANGE
                || !isValidHost(host)
        ) {
            pursuedHost = null;
            return null;
        }

        return host;
    }

    /**
     * Nov 10 - while it still chases a host it holds a wall for as long as it needs; with nothing to chase it lets go
     * after three seconds instead of hanging there.
     */
    @Override
    public int blib$surfaceHoldLimitTicks() {
        var target = getTarget();
        return (target != null && target.isAlive()) || rememberedPursuit() != null ? 600 : 60;
    }

    @Override
    public SurfaceClimbState blib$getSurfaceClimbState() {
        return climbState;
    }

    /** Nov 10 - not shoved off a wall, or mid-hop over the top of one, by other mobs (see Xenomorph#isPushable). */
    @Override
    public boolean isPushable() {
        if (climbState != null && (climbState.isAttached() || climbState.isCrestHopping())) {
            return false;
        }

        return super.isPushable();
    }

    /**
     * Never while on a host's face, riding a carrier, spent (infertile), without AI, or with the
     * {@code xenoWallClimbing} game rule off.
     */
    @Override
    public boolean blib$canClimbSurfacesNow() {
        return level().getGameRules().getBoolean(AlienGameRules.XENO_WALL_CLIMBING)
            && !isNoAi()
            && Boolean.TRUE.equals(isFertile.get())
            && !attachmentManager.isAttachedToHost()
            && !(getVehicle() instanceof Carrier);
    }

    /** Climbing only while it has a host to reach, or while it is still on a wall getting down. */
    /** Nov 10 - the last climb permission the climb log reported. */
    private boolean climbAllowedLogged;

    private void updateSurfaceClimbPermission() {
        // Every 4 ticks, staggered by id; every tick only while on a wall.
        if (!climbState.isAttached() && (tickCount + getId()) % 4 != 0) {
            return;
        }

        var target = getTarget();
        var capable = blib$canClimbSurfacesNow();

        if (capable && ((target != null && target.isAlive()) || climbState.isAttached())) {
            climbReasonSeenAt = tickCount;
        }

        // Off only after two seconds without a reason, so a host flickering in and out of sight does not re-plan it.
        var allowed = capable && tickCount - climbReasonSeenAt < 40;
        pathNavigator.setSurfaceClimbAllowed(allowed);

        // Nov 10 - /blib debug climbing.
        if (com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.isEnabled()) {
            var tag = com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.tagIfWatched(this);
            pathNavigator.setClimbDebugTag(tag, getId());

            if (tag != null && allowed != climbAllowedLogged) {
                com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.write(
                    tag,
                    getId(),
                    allowed
                        ? "climbing ALLOWED (chasing a host)"
                        : capable ? "climbing OFF (nothing to chase)" : "climbing OFF (cannot climb right now)"
                );
            }
        } else if (climbAllowedLogged != allowed) {
            pathNavigator.setClimbDebugTag(null, getId());
        }

        climbAllowedLogged = allowed;
    }

    private int climbReasonSeenAt = Integer.MIN_VALUE / 2;

    @Override
    public Agent.Builder<Facehugger> blib$applyGOAPAgentProperties(Agent.Builder<Facehugger> agentBuilder) {
        return FacehuggerGOAP.applyAgentProperties(agentBuilder);
    }

    @Override
    public @Nullable Graph<Facehugger> blib$getGOAPGraphOrNull() {
        return FacehuggerGOAP.GRAPH;
    }

    @Override
    public EntitySenseCache getEntitySenseCache() {
        return entitySenseCache;
    }

    @Override
    public @Nullable EntityType<? extends Alien> getTypeForVariant(AlienVariant alienVariant) {
        return getType(alienVariant, isRoyal());
    }

    /** Nov 9 - how far a facehugger smells a bound sacrifice: no line of sight needed. */
    private static final double BOUND_SCENT_RANGE = 32.0D;

    /** Re-searched every second: many facehuggers share a hive, and this is a box search. */
    private static final int BOUND_SCENT_INTERVAL = 20;

    private java.util.List<net.minecraft.world.entity.LivingEntity> boundScent = java.util.List.of();

    private long boundScentTick = Long.MIN_VALUE;

    /**
     * Nov 9 - bound sacrifices this facehugger can smell, cached for a second. Added to what it sees, and ranked first.
     *
     * @return valid bound hosts within 32 blocks
     */
    public java.util.List<net.minecraft.world.entity.LivingEntity> boundSacrificesNearby() {
        var now = level().getGameTime();

        if (now - boundScentTick >= BOUND_SCENT_INTERVAL) {
            boundScentTick = now;
            boundScent = level().getEntitiesOfClass(
                net.minecraft.world.entity.LivingEntity.class,
                getBoundingBox().inflate(BOUND_SCENT_RANGE),
                entity -> com.alien.common.util.AlienPredicates.isBoundSacrifice(entity) && isValidHost(entity)
            );
        }

        return boundScent;
    }

    @Override
    public void tick() {
        super.tick();

        // Oct 6 - profiler v3 laps; free while no session runs.
        var perfLap = com.blib.api.common.perf.v1.BLibPerf.start();

        // Spent hugger (embryo implanted): despawn after a Minecraft day if nothing eats it.
        com.alien.common.gameplay.entity.living.alien.MoltFeeding.tickRemainsLifetime(this);

        if (!level().isClientSide()) {
            data.tick();
            updateSurfaceClimbPermission();

            if (isLunging.get() && onGround()) {
                isLunging.set(false);
            }

            com.blib.api.common.perf.v1.BLibPerf.lap(this, "facehugger.remains+data", perfLap);
        }
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);
        data.load(compoundTag);
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);
        data.save(compoundTag);
    }

    @Override
    public boolean isInvulnerableTo(@NotNull DamageSource damageSource) {
        if (getVehicle() instanceof Carrier) {
            return true;
        }
        return super.isInvulnerableTo(damageSource);
    }

    @Override
    protected void doPush(@NotNull Entity entity) {
        if (!entity.getType().is(AlienEntityTypeTags.ALIENS)) {
            // Facehuggers shouldn't collide with any other aliens (especially not other small aliens or ovomorphs).
            super.doPush(entity);
        }
    }

    @Override
    protected void playStepSound(@NotNull BlockPos blockPos, @NotNull BlockState blockState) {
        this.playSound(SoundEvents.SPIDER_STEP, 0.015F, 2F);
    }

    @Override
    public boolean isPersistenceRequired() {
        return super.isPersistenceRequired() || attachmentManager.isAttachedToHost();
    }

    @Override
    protected float getHealthRegenPerSecond() {
        return 0;
    }

    public FacehuggerData getData() {
        return data;
    }

    public FacehuggerAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static @Nullable EntityType<? extends Alien> getType(AlienVariant alienVariant, boolean isRoyal) {
        if (isRoyal) {
            return switch (alienVariant) {
                case NORMAL -> AlienEntityTypes.ROYAL_FACEHUGGER.get();
                case NETHER -> AlienEntityTypes.ROYAL_NETHER_FACEHUGGER.get();
                case ABERRANT -> AlienEntityTypes.ROYAL_ABERRANT_FACEHUGGER.get();
                case IRRADIATED -> null;
            };
        }

        return switch (alienVariant) {
            case NORMAL -> AlienEntityTypes.FACEHUGGER.get();
            case NETHER -> AlienEntityTypes.NETHER_FACEHUGGER.get();
            case ABERRANT -> AlienEntityTypes.ABERRANT_FACEHUGGER.get();
            case IRRADIATED -> AlienEntityTypes.IRRADIATED_FACEHUGGER.get();
        };
    }
}
