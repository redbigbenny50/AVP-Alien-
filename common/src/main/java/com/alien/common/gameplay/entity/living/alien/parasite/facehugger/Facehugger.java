package com.alien.common.gameplay.entity.living.alien.parasite.facehugger;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.parasite.Parasite;
import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.ai.FacehuggerGOAP;
import com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.Carrier;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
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

    // ---------------------------------------------------------------- BLib pathfinding + wall climbing

    // On BLib's pathfinder for all movement so it can climb walls and ceilings like the drones, only while it has a
    // host to reach. No crawl clips: on a wall it plays its run cycle while moving and idle while still. Defined by
    // this class itself: vanilla warns when synced data is defined from another class.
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
            // A nether facehugger treats lava like water, as the nether xenomorphs do.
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
     * A nether facehugger swims through lava the way vanilla swims a mob through water (same propulsion, 0.8 drag,
     * gentle sink). Every other case is vanilla.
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

    /** How long a host stays chased after it was last seen, in ticks. */
    private static final int PURSUIT_MEMORY_TICKS = 10 * 20;

    /** How far a remembered host may be and still be chased, in blocks. */
    private static final double PURSUIT_MEMORY_RANGE = 32.0;

    private @Nullable LivingEntity pursuedHost;

    private int pursuedHostSeenTick;

    /**
     * Notes the nearest host this facehugger can see right now, from its target sensor. See {@link #rememberedPursuit}.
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
     * {@return the host it last saw, if recent enough to keep chasing without sight, else null} Keeps a climb going
     * after the host drops out of view over a ledge.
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

    /** Holds a wall for up to 30 seconds while chasing a host; with nothing to chase it lets go after three seconds. */
    @Override
    public int blib$surfaceHoldLimitTicks() {
        var target = getTarget();
        return (target != null && target.isAlive()) || rememberedPursuit() != null ? 600 : 60;
    }

    @Override
    public SurfaceClimbState blib$getSurfaceClimbState() {
        return climbState;
    }

    /** Not shoved off a wall, or mid-hop over the top of one, by other mobs (see Xenomorph#isPushable). */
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

    /** The last climb permission the climb log reported. */
    private boolean climbAllowedLogged;

    /** Climbing only while it has a host to reach, or while it is still on a wall getting down. */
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

        // /blib debug climbing.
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

    /** How far a facehugger smells a bound sacrifice: no line of sight needed. */
    private static final double BOUND_SCENT_RANGE = 32.0D;

    /** Re-searched every second. */
    private static final int BOUND_SCENT_INTERVAL = 20;

    /**
     * Every bound sacrifice in a level, found once a second for all its facehuggers together: many facehuggers share a
     * hive and bound sacrifices are few, so one pass over the level's entities is cheaper than a 64-block box search
     * per facehugger. Cleared when the server stops (the entities hold their level, so a weak map would not let it go).
     */
    private static final java.util.Map<net.minecraft.world.level.Level, BoundSacrifices> BOUND_BY_LEVEL =
        new java.util.HashMap<>();

    /** Forgets the per-level bound sacrifices when the server stops. */
    public static void clearBoundScent() {
        BOUND_BY_LEVEL.clear();
    }

    private static final class BoundSacrifices {

        long tick = Long.MIN_VALUE / 2;

        java.util.List<net.minecraft.world.entity.LivingEntity> entities = java.util.List.of();
    }

    private static java.util.List<net.minecraft.world.entity.LivingEntity> boundSacrificesIn(
        net.minecraft.server.level.ServerLevel level
    ) {
        var cache = BOUND_BY_LEVEL.computeIfAbsent(level, $ -> new BoundSacrifices());
        var now = level.getGameTime();

        if (now - cache.tick >= BOUND_SCENT_INTERVAL || now < cache.tick) {
            cache.tick = now;
            var found = new java.util.ArrayList<net.minecraft.world.entity.LivingEntity>();

            for (var entity : level.getAllEntities()) {
                if (
                    entity instanceof net.minecraft.world.entity.LivingEntity living
                        && com.alien.common.util.AlienPredicates.isBoundSacrifice(living)
                ) {
                    found.add(living);
                }
            }

            cache.entities = found;
        }

        return cache.entities;
    }

    private java.util.List<net.minecraft.world.entity.LivingEntity> boundScent = java.util.List.of();

    // Half of Long.MIN_VALUE: "never" must stay far in the past when subtracted from a game time. Long.MIN_VALUE
    // itself overflows to a negative number there, which reads as "just now" forever.
    private long boundScentTick = Long.MIN_VALUE / 2;

    /**
     * Bound sacrifices this facehugger can smell, cached for a second. Added to what it sees, and ranked first.
     *
     * @return valid bound hosts within 32 blocks
     */
    public java.util.List<net.minecraft.world.entity.LivingEntity> boundSacrificesNearby() {
        var now = level().getGameTime();

        if (
            (now - boundScentTick >= BOUND_SCENT_INTERVAL || now < boundScentTick)
                && level() instanceof net.minecraft.server.level.ServerLevel serverLevel
        ) {
            boundScentTick = now;
            var range = getBoundingBox().inflate(BOUND_SCENT_RANGE);
            java.util.List<net.minecraft.world.entity.LivingEntity> near = java.util.List.of();

            for (var entity : boundSacrificesIn(serverLevel)) {
                if (entity.isAlive() && range.intersects(entity.getBoundingBox()) && isValidHost(entity)) {
                    if (near.isEmpty()) {
                        near = new java.util.ArrayList<>(2);
                    }
                    near.add(entity);
                }
            }

            boundScent = near;
        }

        return boundScent;
    }

    @Override
    public void tick() {
        super.tick();

        // Profiler laps; free while no session runs.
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
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return isRoyal
            ? com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.ROYAL_FACEHUGGER, alienVariant)
            : com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.FACEHUGGER, alienVariant);
    }
}
