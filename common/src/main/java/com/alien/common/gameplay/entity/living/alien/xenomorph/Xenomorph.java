package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.AlienResources;
import com.alien.common.gameplay.block.entity.capture.anchor.AnchorBlockEntity;
import com.alien.common.gameplay.entity.CrawlingManager;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.GrowthManager;
import com.alien.common.gameplay.entity.living.alien.ResinManager;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.cocoon.CocoonGOAP;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.convoy.ConvoyMemberTracker;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.model.resin.ResinProducer;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienBlockTags;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.block.v1.BlockBreakProgressManager;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.dismemberment.v1.Dismemberable;
import com.blib.api.common.dismemberment.v1.LimbDefinitionRegistry;
import com.blib.api.common.entity.v1.EntitySenseCache;
import com.blib.api.common.entity.v1.EntitySenseCacheUser;
import com.blib.api.common.goap.v1.GOAPUser;
import com.blib.api.common.pathfinding.v1.cache.TerrainCacheRegistry;
import com.blib.api.common.pathfinding.v1.evaluator.PathBlockBreakingConfig;
import com.blib.api.common.pathfinding.v1.evaluator.PathCrawlConfig;
import com.blib.api.common.pathfinding.v1.evaluator.PathLeapConfig;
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
import com.just.ai.goap.graph.Graph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.DynamicGameEventListener;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;

public abstract class Xenomorph extends Alien implements ResinProducer, EntitySenseCacheUser, PathNavigatorUser, PathSurfaceClimber, com.blib.api.common.pathfinding.v1.movement.ThinBarrierPasser {

    private static final float HIVE_INTRUDER_PATH_SEARCH_RANGE = 256.0F;

    private static final int HIVE_INTRUDER_MAX_PATH_LENGTH = 512;

    private static final int HIVE_INTRUDER_TARGET_MEMORY_TICKS = 3 * 20;

    private static final float UNDERWATER_HEIGHT_SCALE = 0.4f;

    private static final float PATH_BLOCK_BREAK_MAX_HARDNESS = 6.0f;

    private static final float PATH_BLOCK_BREAK_DAMAGE_PER_TICK = 50.0f;

    private static final int FRENZIED_RAID_BREAKOUT_INTERVAL_TICKS = 4;

    private static final int RAID_CONTAINMENT_BREAKOUT_INTERVAL_TICKS = 10;

    private static final double RAID_CONTAINMENT_TARGET_RADIUS_BLOCKS = 24.0D;

    private static final double RAID_CONTAINMENT_BREAK_RANGE_BLOCKS = 3.0D;

    private static final double RAID_CONTAINMENT_NAVIGATION_SPEED = 1.25D;

    private static final float RAID_BREAKOUT_BLOCK_DAMAGE_PER_ATTEMPT = 50.0F;

    private static final int RAID_EGG_MAX_ATTEMPT_TICKS = 8 * 20;

    private static final int RAID_EGG_NO_PROGRESS_TICKS = 3 * 20;

    private static final int RAID_EGG_FAILED_COOLDOWN_TICKS = 30 * 20;

    private static final int RAID_EGG_MAX_ATTACKERS = 2;

    /** Path searches one raider may spend choosing an egg per pass (nearest first). */
    private static final int RAID_EGG_PATH_PROBES = 3;

    /** How often the "give up on this egg" path re-check may run. A multiple of the 10-tick breakout cadence. */
    private static final int RAID_EGG_ABANDON_RECHECK_TICKS = 40;

    private static final double RAID_EGG_PROGRESS_EPSILON_SQR = 0.35D * 0.35D;

    private static final ResourceLocation LOST_LIMB_MAX_HEALTH_MODIFIER = AlienResources.location("lost_limb_max_health");

    private static final double MAX_HEALTH_REDUCTION_PER_LOST_LIMB = 0.1D;

    /** How often to look for cobwebs. They are not urgent, and the scan is the expensive part. */
    private static final int COBWEB_SWEEP_INTERVAL_TICKS = 10;

    /** Limb count the max-health modifier currently reflects, so the attribute is only touched when it changes. */
    private int lastAppliedDetachedLimbs = -1;

    private static final PathBlockBreakingConfig PATH_BLOCK_BREAKING_CONFIG = new PathBlockBreakingConfig(
        true,
        2,
        PATH_BLOCK_BREAK_MAX_HARDNESS,
        4.0f,
        8.0f,
        PATH_BLOCK_BREAK_DAMAGE_PER_TICK,
        Xenomorph::canPathBreakBlock
    );

    public final DataAccessor<Integer> attackDurationInTicks;

    public final DataAccessor<Integer> attackId;

    /** Server game time when the current attack began; used only to evaluate the matching hitbox pose. */
    public final DataAccessor<Integer> attackStartedAtGameTime;

    public final DataAccessor<AttackType> attackType;

    public final DataAccessor<Boolean> isLunging;

    public final DataAccessor<Boolean> isCrawling;

    public final DataAccessor<CocoonState> cocoonState;

    public final DataAccessor<CocoonSourceForm> cocoonSourceForm;

    /** Queen-only in use: true while she is hibernating; drives the client hibernate pose. */
    public final DataAccessor<Boolean> isHibernating;

    /** Queen-only in use: true while she is clip-digging to her anchor; drives the client dig animation. */
    public final DataAccessor<Boolean> isDiggingSynced;

    public final DataAccessor<Integer> cocoonAnimationId;

    /** What the current molt will produce, as a registry path; see AlienDataSyncKeys.XENOMORPH_COCOON_TARGET_PATH. */
    public final DataAccessor<String> cocoonTargetPath;

    protected final CrawlingManager crawlingManager;

    private final CocoonManager cocoonManager;

    private final GrowthManager growthManager;

    private final ResinManager resinManager;

    private final XenomorphData xenomorphData;

    private final EntitySenseCache entitySenseCache;

    /** The last nearest-first target scan (see XenomorphTargetSensors). Held here so it goes away with this xeno. */
    private com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.XenomorphTargetSensors.TargetScan targetScan;

    private final PathNavigator pathNavigator;

    private final PathNavigator hiveIntruderPathNavigator;

    private final XenomorphConfig config;

    private final Map<UUID, Integer> failedRaidEggTargets = new HashMap<>();

    private @Nullable UUID raidEggTargetId;

    private int raidEggTargetStartedAtTick;

    private int raidEggNoProgressTicks;

    private double raidEggLastDistanceSqr = Double.MAX_VALUE;

    private final com.alien.common.gameplay.entity.living.alien.xenomorph.ascension.IsolatedRoyalAscension isolatedRoyalAscension;

    private final AttackCooldownTracker cooldownTracker;

    private @Nullable AttackType activeAttack;

    private @Nullable AttackExecutor activeExecutor;

    private @Nullable LivingEntity hiveIntruderTarget;

    private int hiveIntruderTargetExpiresAtTick;

    private boolean wasUnderwaterLastTick;

    public Xenomorph(EntityType<? extends Xenomorph> entityType, Level level, XenomorphConfig config) {
        super(entityType, level);

        // BLib's WaterMoveControl, so water paths can actually be swum; vanilla's MoveControl does not swim. It is
        // amphibious: it steers while in water and falls back to MoveControl.tick() on land, so it is safe on every
        // caste. Config is set first because the steering needs to know whether this nether strain swims in lava.
        this.config = config;
        this.moveControl = new com.blib.api.common.entity.v1.ai.goal.WaterMoveControl(this, isNetherAfflicted());

        this.attackDurationInTicks = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_ATTACK_DURATION_IN_TICKS.get());
        this.attackId = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_ATTACK_ID.get());
        this.attackStartedAtGameTime = new DataAccessor<>(
            this,
            AlienDataSyncKeys.XENOMORPH_ATTACK_STARTED_AT_GAME_TIME.get()
        );
        this.attackType = new DataAccessor<>(this, AlienDataSyncKeys.ATTACK_TYPE.get());
        this.isLunging = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_IS_LUNGING.get());
        this.isCrawling = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_IS_CRAWLING.get());
        this.cocoonState = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_COCOON_STATE.get());
        this.cocoonSourceForm = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_COCOON_SOURCE_FORM.get());
        this.isHibernating = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_IS_HIBERNATING.get());
        this.isDiggingSynced = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_IS_DIGGING.get());
        this.cocoonAnimationId = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_COCOON_ANIMATION_ID.get());
        this.cocoonTargetPath = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_COCOON_TARGET_PATH.get());

        this.crawlingManager = new CrawlingManager(this, isCrawling, config.canCrawl(), config.canCrawlAfterLegLoss());
        this.cocoonManager = new CocoonManager(this);
        this.growthManager = new GrowthManager(this)
            .setGrowOverTime(false);
        this.resinManager = new ResinManager(this);
        this.xenomorphData = new XenomorphData(getRandom());
        this.entitySenseCache = EntitySenseCache.builder(this)
            .withScanRadius(40)
            .addTrackedTag(AlienEntityTypeTags.XENOMORPHS)
            .withRefreshPolicy(cache -> {
                var ticksSinceRefresh = cache.getEntity().tickCount - cache.getLastSenseTick();
                var wasRecentlyHurt = getLastHitByMobTimestamp() > 0
                    && tickCount - getLastHitByMobTimestamp() < 10;

                return ticksSinceRefresh > 20 || (wasRecentlyHurt && ticksSinceRefresh > 10);
            })
            .build();
        this.pathNavigator = createPathNavigator(level, config.pathConfig());
        this.hiveIntruderPathNavigator = createPathNavigator(level, config.pathConfig(), createHiveIntruderSearchConfig());
        this.cooldownTracker = new AttackCooldownTracker();
        this.isolatedRoyalAscension =
            new com.alien.common.gameplay.entity.living.alien.xenomorph.ascension.IsolatedRoyalAscension(this);
        this.wasUnderwaterLastTick = false;

        xenomorphData.setParallelDigCount(config.parallelDigCount());
        isCrawling.onChange($ -> refreshDimensions());
    }

    private PathNavigator createPathNavigator(Level level, XenomorphPathConfig pathConfig) {
        var followRange = (float) getAttributeValue(Attributes.FOLLOW_RANGE);

        return createPathNavigator(
            level,
            pathConfig,
            SearchConfig.fromFollowRange(followRange).withElevationWeight(0.5f)
        );
    }

    private PathNavigator createPathNavigator(Level level, XenomorphPathConfig pathConfig, SearchConfig searchConfig) {
        var crawlConfig = config.canCrawl()
            ? PathCrawlConfig.enabled(pathConfig.crawlHeight())
            : PathCrawlConfig.DISABLED;
        // AVOID never routes through water (BLib's version of setPathfindingMalus(WATER, -1)); NEUTRAL and PREFER path
        // as usual.
        var waterConfig = pathConfig.waterAffinity() == XenomorphPathConfig.WaterAffinity.AVOID
            ? PathWaterConfig.DISABLED
            : PathWaterConfig.enabled((int) Math.ceil(pathConfig.entityHeight() * UNDERWATER_HEIGHT_SCALE));
        var evaluatorConfig = TerrainEvaluatorConfig.builder()
            .addTerrain(TerrainType.GROUND, 1.0f)
            .addTerrain(TerrainType.WATER, 1.5f)
            // Nether strains treat lava as a swim fluid, classified and planned exactly like water.
            .withTerrainClassifier(terrainClassifierFor(pathConfig, isNetherAfflicted()))
            .withAquaticConfig(
                isNetherAfflicted()
                    ? com.blib.api.common.pathfinding.v1.evaluator.PathAquaticConfig.lavaSwimmer()
                    : com.blib.api.common.pathfinding.v1.evaluator.PathAquaticConfig.DEFAULT
            )
            .withEntitySize(pathConfig.entityWidth(), pathConfig.entityHeight())
            .withCrawlConfig(crawlConfig)
            .withWaterConfig(waterConfig)
            .withBlockBreakingConfig(ownHiveSafeBreakingConfig(pathConfig))
            .withLeapConfig(leapConfig())
            // Walls and ceilings per caste, planned only when climbing is allowed and is the way to the target.
            .withSurfaceConfig(surfaceConfig())
            // Dig a blocked step up, so a xeno tunnels a staircase toward a target above it.
            .withStepUpBlockBreaking(true)
            // The large castes are planned straight across fences and fence gates (blib$passesThinBarriers).
            .withCanWalkOverFences(blib$passesThinBarriers())
            .withMaxFallDistance(14)
            .withCanOpenDoors(pathConfig.canOpenDoors())
            .build();

        var navigatorConfig = PathNavigatorConfig.builder(evaluatorConfig)
            .withSearchConfig(searchConfig)
            .withPathfindingProfile(PathfindingProfile.LEGACY_PERMISSIVE)
            .build();

        var classificationCache = TerrainCacheRegistry.getOrCreate(level, evaluatorConfig.getTerrainClassifier());

        return new PathNavigator(level, navigatorConfig, classificationCache);
    }

    /**
     * One shared classifier per path config. The terrain cache is keyed on the classifier instance
     * (TerrainCacheRegistry.getOrCreate), so a lambda per entity meant a private cache per xenomorph. The classifier
     * must stay pure: it reads only the level, position and path config.
     */
    private static final java.util.Map<XenomorphPathConfig, com.blib.api.common.pathfinding.v1.terrain.TerrainClassifier> TERRAIN_CLASSIFIERS =
        new java.util.concurrent.ConcurrentHashMap<>();

    private static com.blib.api.common.pathfinding.v1.terrain.TerrainClassifier terrainClassifierFor(
        XenomorphPathConfig pathConfig,
        boolean swimsInLava
    ) {
        // One classifier, and so one shared cache, per (path config, lava) pair: nether xenos swim lava, others can't.
        return (swimsInLava ? LAVA_TERRAIN_CLASSIFIERS : TERRAIN_CLASSIFIERS).computeIfAbsent(
            pathConfig,
            config -> (reader, pos) -> classifyGroundWaterAvoidingHumanRazorWire(reader, pos, config, swimsInLava)
        );
    }

    private static final java.util.Map<XenomorphPathConfig, com.blib.api.common.pathfinding.v1.terrain.TerrainClassifier> LAVA_TERRAIN_CLASSIFIERS =
        new java.util.concurrent.ConcurrentHashMap<>();

    // Classify first, then check razor wire. The razor-wire volume scan is ~27 block lookups per node, and BLib
    // populates whole 16^3 sections at a time, so scanning every node froze dedicated servers. Most nodes are solid or
    // air and get rejected by classification for a couple of lookups; a walkable node with razor wire still returns
    // null.
    private static @Nullable TerrainType classifyGroundWaterAvoidingHumanRazorWire(
        LevelReader level,
        BlockPos pos,
        XenomorphPathConfig pathConfig,
        boolean swimsInLava
    ) {
        // Leaves are walkable to a xenomorph. BLib's classifyAsGround needs a non-solid feet block and leaves report
        // solid, so without this the router avoided whole forests the collision lets them walk through. Safe for other
        // mobs: the cache is keyed on this xenomorph-only classifier.
        var feet = level.getBlockState(pos);

        // Resin webs are the hive's own furniture: ResinWebBlock already lets aliens pass, but the block is solid and
        // immune to xeno digging, so without this a queen could be walled in by her own webbing. Safe for the same
        // reason as the leaves rule below.
        if (feet.is(AlienBlockTags.RESIN_WEBS)) {
            var belowWeb = level.getBlockState(pos.below());
            if (belowWeb.isSolid() && !belowWeb.liquid()) {
                return avoidRazorWire(level, pos, pathConfig, TerrainType.GROUND);
            }
        }

        if (feet.is(net.minecraft.tags.BlockTags.LEAVES)) {
            var below = level.getBlockState(pos.below());
            if (below.isSolid() && !below.liquid()) {
                return avoidRazorWire(level, pos, pathConfig, TerrainType.GROUND);
            }
        }

        var fluidClassifier = swimsInLava ? TerrainClassifiers.GROUND_AND_SWIM_FLUIDS : TerrainClassifiers.GROUND_AND_WATER;
        return avoidRazorWire(level, pos, pathConfig, fluidClassifier.classify(level, pos));
    }

    /**
     * Whether any block is in the razor-wire tag. Cached until the tags reload ({@link #forgetRazorWireTag}), since it
     * is asked on every walkable node; it was looked up every time.
     */
    private static boolean hasAnyRazorWire() {
        var known = razorWireKnown;

        if (known < 0) {
            var tags = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getTag(AlienBlockTags.HUMAN_RAZOR_WIRE);
            known = tags.isPresent() && tags.get().size() > 0 ? 1 : 0;
            razorWireKnown = known;
        }

        return known == 1;
    }

    /** -1 unknown, 0 none, 1 some. */
    private static volatile int razorWireKnown = -1;

    /** Tags reloaded: the razor-wire answer is worked out again on the next ask. */
    public static void forgetRazorWireTag() {
        razorWireKnown = -1;
    }

    /** Rejects an otherwise-walkable node if the entity's body would intersect human razor wire. */
    private static @Nullable TerrainType avoidRazorWire(
        LevelReader level,
        BlockPos pos,
        XenomorphPathConfig pathConfig,
        @Nullable TerrainType classified
    ) {
        if (classified == null) {
            return null;
        }

        // No razor wire registered (no avp_human), so the volume scan can never hit.
        if (!hasAnyRazorWire()) {
            return classified;
        }

        if (
            hasBlockInPathVolume(
                level,
                pos,
                pathConfig.entityWidth(),
                pathConfig.entityHeight(),
                AlienBlockTags.HUMAN_RAZOR_WIRE
            )
        ) {
            return null;
        }

        return classified;
    }

    private static boolean hasBlockInPathVolume(
        LevelReader level,
        BlockPos origin,
        int width,
        int height,
        TagKey<Block> blockTag
    ) {
        var radius = Math.max(0, (width - 1) / 2);
        var cursor = new BlockPos.MutableBlockPos();

        for (var x = origin.getX() - radius; x <= origin.getX() + radius; x++) {
            for (var y = origin.getY(); y < origin.getY() + height; y++) {
                for (var z = origin.getZ() - radius; z <= origin.getZ() + radius; z++) {
                    if (level.getBlockState(cursor.set(x, y, z)).is(blockTag)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    /**
     * A xenomorph never digs through its own hive's walls; inside its own hive a blocked xeno must go round or take a
     * duct. "Own" means the same lineage: a same-strain rival's walls, and resin outside every claim, stay breakable.
     * Raid and frenzy breakouts use their own rules.
     */
    private PathBlockBreakingConfig ownHiveSafeBreakingConfig(XenomorphPathConfig pathConfig) {
        return new PathBlockBreakingConfig(
            PATH_BLOCK_BREAKING_CONFIG.enabled(),
            bodyBreakLimit(pathConfig),
            PATH_BLOCK_BREAKING_CONFIG.maxHardness(),
            PATH_BLOCK_BREAKING_CONFIG.flatCostPerBlock(),
            PATH_BLOCK_BREAKING_CONFIG.costPerHardness(),
            PATH_BLOCK_BREAKING_CONFIG.damagePerTick(),
            (level, pos, state) -> canPathBreakBlock(level, pos, state) && !isOwnHiveResin(pos, state)
        );
    }

    /**
     * Per-step dig limit sized to the body: width squared times (height + 1), so a drone gets 3, a praetorian 5 and a
     * crusher 12. Capped at {@link #MAX_BLOCKS_PER_STEP} so the royals can't bulldoze tunnels. The usual break rules
     * still decide each block.
     */
    private static int bodyBreakLimit(XenomorphPathConfig pathConfig) {
        var columns = Math.max(1, pathConfig.entityWidth());
        return Math.min(MAX_BLOCKS_PER_STEP, columns * columns * (Math.max(1, pathConfig.entityHeight()) + 1));
    }

    private static final int MAX_BLOCKS_PER_STEP = 12;

    /**
     * How far each caste leaps across a gap, standing / running, in blocks: runners 6/9, drone and warrior (and the
     * predalien) 4/7, heavy castes 3/5. The boiler never leaps. Named, not defaulted: unlisted castes, juveniles
     * included, get no leap.
     */
    private PathLeapConfig leapConfig() {
        if (
            this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.runner.Runner
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.prowler.Prowler
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.burster.Burster
        ) {
            return PathLeapConfig.of(6, 9);
        }

        if (
            this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.warrior.Warrior
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.Spitter
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.predalien.Predalien
        ) {
            return PathLeapConfig.of(4, 7);
        }

        if (
            this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian.Praetorian
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.Crusher
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger.Harbinger
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.Carrier
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.Ravager
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.razor_claw.RazorClaw
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.chrysalis.Chrysalis
        ) {
            return PathLeapConfig.of(3, 5);
        }

        return PathLeapConfig.DISABLED;
    }

    // ---------------------------------------------------------------- wall and ceiling climbing

    // Defined here, not inside Sync.define: vanilla warns on every start when synced data is defined from another
    // class.
    private static final SurfaceClimbState.Sync CLIMB_SYNC = new SurfaceClimbState.Sync(
        net.minecraft.network.syncher.SynchedEntityData.defineId(Xenomorph.class, net.minecraft.network.syncher.EntityDataSerializers.BYTE),
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Xenomorph.class,
            net.minecraft.network.syncher.EntityDataSerializers.VECTOR3
        ),
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Xenomorph.class,
            net.minecraft.network.syncher.EntityDataSerializers.VECTOR3
        ),
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            Xenomorph.class,
            net.minecraft.network.syncher.EntityDataSerializers.FLOAT
        ),
        net.minecraft.network.syncher.SynchedEntityData.defineId(Xenomorph.class, net.minecraft.network.syncher.EntityDataSerializers.BYTE),
        net.minecraft.network.syncher.SynchedEntityData.defineId(Xenomorph.class, net.minecraft.network.syncher.EntityDataSerializers.FLOAT)
    );

    /**
     * BLib's climbing state for this xenomorph. BLib moves, holds and releases the body; this class decides when
     * climbing is allowed ({@link #updateSurfaceClimbPermission}) and how each caste climbs ({@link #surfaceConfig}).
     */
    private final SurfaceClimbState climbState = new SurfaceClimbState(this, CLIMB_SYNC);

    private @Nullable PathSurfaceConfig surfaceConfig;

    /** Whether this xenomorph is outside its own hive and heading back into it; refreshed once a second. */
    private boolean climbingHome;

    private int climbingHomeCheckedAt = Integer.MIN_VALUE;

    private static final int CLIMBING_HOME_REFRESH_TICKS = 20;

    private static final int CLIMB_PERMISSION_INTERVAL_TICKS = 4;

    private static final int CLIMB_PERMISSION_HOLD_TICKS = 40;

    /** {@link #blib$canClimbSurfacesNow()} as of the last permission check; read by the wall jump every tick. */
    private boolean surfaceClimbCapableNow;

    private int climbReasonSeenAt = Integer.MIN_VALUE / 2;

    /** Client only: whether the climb animation saw this xenomorph attached last tick. */
    public boolean climbAnimationWasAttached;

    /** Client only: let go of a wall and not yet touched down. */
    public boolean climbAnimationDropping;

    /** Client only: game time until which the touchdown clip (land or crawl.rise) after a climb owns the body. */
    public long climbAnimationHoldUntil = Long.MIN_VALUE;

    @Override
    protected void defineSynchedData(net.minecraft.network.syncher.SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        CLIMB_SYNC.defineDefaults(builder);
    }

    @Override
    public SurfaceClimbState blib$getSurfaceClimbState() {
        return climbState;
    }

    /**
     * How each caste climbs. Drones, runners, razor claws, warriors, spitters, prowlers, predaliens and bursters climb
     * at full speed and may cross ceilings; praetorians, crushers, ravagers, carriers and chrysalises hold walls only,
     * slower; the queen, empress and harbinger walls only, slower still. Boilers and juveniles don't climb. Path cost
     * per block is 1.5 / speed factor; all let go from up to 15 blocks. Castes over two blocks tall that cross ceilings
     * tell BLib their real lying-flat thickness.
     */
    public final PathSurfaceConfig surfaceConfig() {
        if (surfaceConfig == null) {
            var factor = surfaceClimbSpeedFactor();

            if (factor <= 0.0) {
                surfaceConfig = PathSurfaceConfig.DISABLED;
            } else if (climbsCeilings()) {
                var ceilings = PathSurfaceConfig.wallsAndCeilings((float) (1.5 / factor), SURFACE_LET_GO_DROP);
                // Lying flat a body is CRAWL_HEIGHT_SCALE of its height. BLib assumes one block; a thicker body says
                // so.
                var flat = getType().getDimensions().height() * CRAWL_HEIGHT_SCALE;
                surfaceConfig = flat > config.pathConfig().crawlHeight() ? ceilings.withFlatHeight(flat) : ceilings;
            } else {
                surfaceConfig = PathSurfaceConfig.wallsOnly((float) (1.5 / factor), SURFACE_LET_GO_DROP);
            }
        }

        return surfaceConfig;
    }

    private static final int SURFACE_LET_GO_DROP = 15;

    /**
     * {@return whether this caste may hang from ceilings} Also read by the ceiling ambush. The predalien is the only
     * praetorian-sized caste on the list; see {@link #surfaceConfig}.
     */
    public boolean climbsCeilings() {
        return this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone
            || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.runner.Runner
            || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.razor_claw.RazorClaw
            || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.warrior.Warrior
            || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.Spitter
            || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.prowler.Prowler
            || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.predalien.Predalien
            || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.burster.Burster;
    }

    /** {@return the climb speed as a fraction of walking speed; 0 for a caste that never climbs} */
    private double surfaceClimbSpeedFactor() {
        if (climbsCeilings()) {
            return 1.0;
        }

        if (
            this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian.Praetorian
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.Crusher
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.Ravager
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.carrier.Carrier
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.chrysalis.Chrysalis
        ) {
            return 0.7;
        }

        if (
            this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress
                || this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger.Harbinger
        ) {
            return 0.5;
        }

        return 0.0;
    }

    /**
     * With nothing moving it along, a xenomorph holds a wall only while it has a reason (ceiling ambush, a swing, a
     * close target): up to 30 seconds then, otherwise three seconds.
     */
    @Override
    public int blib$surfaceHoldLimitTicks() {
        var target = getTarget();
        // A route being planned, or a target it still chases, is a reason to hold on: climbs were dropping while
        // re-planning.
        var routeComing = pathNavigator.getState().isPathPending()
            || hiveIntruderPathNavigator.getState().isPathPending();
        var reason = ceilingAmbush.isActive()
            || !attackType.get().isNone()
            || routeComing
            || (target != null && target.isAlive() && distanceToSqr(target) <= HOLD_REASON_RANGE * HOLD_REASON_RANGE)
            || (target != null && target.isAlive() && surfaceClimbCapableNow);

        return reason ? 600 : 60;
    }

    private static final double HOLD_REASON_RANGE = 4.0;

    /**
     * Large castes pass straight through fences and fence gates (BLib's ThinBarrierPasser) and are planned to match:
     * those taller than {@value #STEPS_OVER_FENCES_HEIGHT} blocks or wider than one. Walls are not included, since
     * marine base walls are built from wall blocks. Drone-sized castes still climb and vault.
     */
    @Override
    public boolean blib$passesThinBarriers() {
        var body = getType().getDimensions();

        // Only where ThinBarrierPasser is live; if BLib's mixins did not apply, plan like any other mob.
        return (body.height() > STEPS_OVER_FENCES_HEIGHT || body.width() > 1.0F)
            && com.blib.api.common.pathfinding.v1.movement.ThinBarrierPasser.live();
    }

    private static final float STEPS_OVER_FENCES_HEIGHT = 2.9F;

    /** Off a wall into a crawl-height opening: start crawling before the box grows back. */
    @Override
    public void blib$onSurfaceLetGo(boolean intoCrawlSpace) {
        if (intoCrawlSpace) {
            crawlingManager.startCrawlForOpening();
        }
    }

    @Override
    public double blib$getSurfaceClimbSpeedFactor() {
        return Math.max(0.05, surfaceClimbSpeedFactor());
    }

    /**
     * Whether this xenomorph may climb right now. BLib asks every tick while it is on a wall, and a false answer makes
     * it let go: the {@code xenoWallClimbing} game rule switched off, a cocoon, hibernation, a queen's dig (which owns
     * her gravity), legs lost to dismemberment, or no AI.
     */
    @Override
    public boolean blib$canClimbSurfacesNow() {
        return surfaceConfig().enabled()
            && level().getGameRules().getBoolean(com.alien.common.registry.init.AlienGameRules.XENO_WALL_CLIMBING)
            && !isNoAi()
            && cocoonState.get() == CocoonState.NONE
            && !Boolean.TRUE.equals(isHibernating.get())
            && !Boolean.TRUE.equals(isDiggingSynced.get())
            && !crawlingManager.isLegForcedCrawl()
            && !isSurfaceClimbBlocked();
    }

    /**
     * {@return true when this caste's own state forbids climbing right now} - for a caste whose state owns its gravity
     * or position (the queen hanging from her chains). Checked every tick while climbing.
     */
    protected boolean isSurfaceClimbBlocked() {
        return false;
    }

    /**
     * {@return whether the body is prone: squeeze-crawling, or flat on a wall or ceiling} Attacks and limb hitbox poses
     * ask this; the crawl's own state (shorter hitbox, speed, transitions) asks {@code
     * getCrawlingManager().isCrawling()}.
     */
    public boolean isProne() {
        return crawlingManager.isCrawling() || climbState.isAttached();
    }

    /**
     * {@return whether a prone body is moving} - along the floor for a crawl, in any direction for a climb (straight up
     * a wall is not horizontal movement, but it is still the crawl gait). Picks the limb hitbox pose: crawl vs idle.
     */
    public boolean isProneMoving() {
        if (climbState.isAttached()) {
            return getDeltaMovement().lengthSqr() > 4.0E-4;
        }

        return isMovingHorizontally.get() && onGround();
    }

    /** {@return whether this xenomorph may climb right now, as of the last permission check} Server side. */
    public boolean isSurfaceClimbCapableNow() {
        return surfaceClimbCapableNow;
    }

    /** The ceiling ambush: some crowded attackers in a corridor take the ceiling. Server side. */
    private final com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.CeilingAmbush ceilingAmbush =
        new com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.CeilingAmbush(this);

    /** {@return this xenomorph's ceiling ambush state} */
    public com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.CeilingAmbush getCeilingAmbush() {
        return ceilingAmbush;
    }

    /**
     * {@return whether a melee swing at this target can land} Ordinary reach is body width plus one, centre to centre,
     * with line of sight. From a ceiling it strikes down: within that reach across and at most {@value #OVERHEAD_REACH}
     * blocks from the bottom of its body to the top of the prey.
     *
     * @param target the target
     */
    public boolean canMeleeReach(LivingEntity target) {
        // Holding a wall narrows the box to the climbing width; reach still uses the real body width.
        var bodyWidth = climbState.isAttached()
            ? Math.max(getBbWidth(), getType().getDimensions().width() * getScale())
            : getBbWidth();
        var attackRange = bodyWidth + 1.0;

        if (!getSensing().hasLineOfSight(target)) {
            return false;
        }

        if (distanceTo(target) <= attackRange) {
            return true;
        }

        if (!climbState.isAttached() || !climbState.isOnCeiling()) {
            return false;
        }

        var dx = target.getX() - getX();
        var dz = target.getZ() - getZ();
        var gap = getBoundingBox().minY - target.getBoundingBox().maxY;

        return dx * dx + dz * dz <= attackRange * attackRange && gap >= -0.5 && gap <= OVERHEAD_REACH;
    }

    private static final double OVERHEAD_REACH = 1.5;

    /**
     * {@return whether this attack, not a crawl attack by type, is drawn with a crawl clip when prone} Read by
     * AttackType.canUse: on a wall or ceiling only crawl attacks and these may be used. False here; castes whose
     * animators swap in crawl clips override it.
     *
     * @param attack the attack
     */
    public boolean isAttackDrawnProne(AttackType attack) {
        return false;
    }

    /** {@return whether this xenomorph is holding a wall or ceiling right now} Synced; safe on either side. */
    public boolean isClimbingSurface() {
        return climbState.isAttached();
    }

    /**
     * Climbing is allowed only when it leads somewhere: a chase (a live target or hive intruder), or climbing back into
     * its own hive after falling out. BLib then plans a climb only when walking can't reach the target, or only by a
     * long way round. The hive check runs once a second.
     */
    private void updateSurfaceClimbPermission() {
        // Every 4 ticks, staggered by id; every tick while on a wall, where a change has to land at once.
        if (!isClimbingSurface() && (tickCount + getId()) % CLIMB_PERMISSION_INTERVAL_TICKS != 0) {
            return;
        }

        surfaceClimbCapableNow = blib$canClimbSurfacesNow();

        // Still on a wall keeps it allowed, so it climbs down properly instead of planning a walking route from
        // mid-air.
        var reason = surfaceClimbCapableNow && (hasLiveChaseTarget() || isClimbingHome() || isClimbingSurface());

        if (reason) {
            climbReasonSeenAt = tickCount;
        }

        // Hysteresis: on at once, off only after two seconds without a reason (at once if climbing becomes impossible),
        // so a flickering target doesn't trigger a fresh search each flip.
        var allowed = surfaceClimbCapableNow
            && (reason || tickCount - climbReasonSeenAt < CLIMB_PERMISSION_HOLD_TICKS);

        pathNavigator.setSurfaceClimbAllowed(allowed);
        hiveIntruderPathNavigator.setSurfaceClimbAllowed(allowed);

        // /blib debug climbing: tag this mob's searches while a watcher is near and log why climbing turned on or off.
        if (com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.isEnabled()) {
            var tag = com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.tagIfWatched(this);
            pathNavigator.setClimbDebugTag(tag, getId());
            hiveIntruderPathNavigator.setClimbDebugTag(tag, getId());

            if (tag != null && allowed != climbAllowedLogged) {
                com.blib.api.common.pathfinding.v1.movement.SurfaceClimbDebug.write(
                    tag,
                    getId(),
                    allowed
                        ? "climbing ALLOWED (" + (hasLiveChaseTarget()
                            ? "chasing a target"
                            : isClimbingSurface()
                                ? "already on a wall"
                                : isClimbingHome() ? "climbing back into its hive" : "reason held over") + ")"
                        : "climbing OFF (" + climbOffReason() + ")"
                );
            }
        } else if (climbAllowedLogged != allowed) {
            pathNavigator.setClimbDebugTag(null, getId());
            hiveIntruderPathNavigator.setClimbDebugTag(null, getId());
        }

        climbAllowedLogged = allowed;
    }

    /** The last climb permission the climb log reported. */
    private boolean climbAllowedLogged;

    /** {@return why climbing is off right now, for the climb log} The first condition that fails. */
    private String climbOffReason() {
        if (!surfaceConfig().enabled()) {
            return "this caste cannot climb";
        }
        if (!level().getGameRules().getBoolean(com.alien.common.registry.init.AlienGameRules.XENO_WALL_CLIMBING)) {
            return "game rule xenoWallClimbing is false";
        }
        if (isNoAi()) {
            return "no AI";
        }
        if (cocoonState.get() != CocoonState.NONE) {
            return "cocooned";
        }
        if (Boolean.TRUE.equals(isHibernating.get())) {
            return "hibernating";
        }
        if (Boolean.TRUE.equals(isDiggingSynced.get())) {
            return "digging";
        }
        if (crawlingManager.isLegForcedCrawl()) {
            return "legs lost - forced to crawl";
        }
        if (isSurfaceClimbBlocked()) {
            return "caste state blocks it (suspended, captive or digging royal)";
        }
        return "no reason to climb - not chasing anything, not climbing home";
    }

    private boolean hasLiveChaseTarget() {
        var target = getTarget();

        return (target != null && target.isAlive()) || getHiveIntruderTargetOrNull() != null;
    }

    /**
     * {@return whether this hive member is outside its own hive's claim and its route leads back into it} - the xeno
     * that fell out of the hive, or into a pit beside it, and has to climb back in.
     */
    private boolean isClimbingHome() {
        if (climbingHomeCheckedAt != Integer.MIN_VALUE && tickCount - climbingHomeCheckedAt < CLIMBING_HOME_REFRESH_TICKS) {
            return climbingHome;
        }

        climbingHomeCheckedAt = tickCount;
        climbingHome = false;

        var own = ownLineageId();
        var target = pathNavigator.getState().getTargetPos();

        if (own == null || target == null) {
            return false;
        }

        var registry = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE;
        var here = registry.getByChunk(level().dimension(), new net.minecraft.world.level.ChunkPos(blockPosition()));

        if (here != null && own.equals(here.lineageFactionId())) {
            return false; // inside its own hive: the hive's own ducts and vents are the way round
        }

        var there = registry.getByChunk(level().dimension(), new net.minecraft.world.level.ChunkPos(target));
        climbingHome = there != null && own.equals(there.lineageFactionId());

        return climbingHome;
    }

    /** Resin standing inside a claim of this xenomorph's own lineage. O(1) per call: one chunk lookup. */
    private boolean isOwnHiveResin(BlockPos pos, BlockState state) {
        if (!state.is(AlienBlockTags.RESIN)) {
            return false;
        }
        var own = ownLineageId();
        if (own == null) {
            return false;
        }
        var location = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.getByChunk(
            level().dimension(),
            new net.minecraft.world.level.ChunkPos(pos)
        );
        return location != null && own.equals(location.lineageFactionId());
    }

    /**
     * The lineage this xenomorph belongs to, or null if none. Looked up from hive membership and cached for
     * {@link #OWN_LINEAGE_REFRESH_TICKS} - the dig policy is consulted per path node, so it must not walk the registry.
     */
    private net.minecraft.resources.@org.jetbrains.annotations.Nullable ResourceLocation ownLineageId() {
        if (ownLineageCheckedAt == Integer.MIN_VALUE || tickCount - ownLineageCheckedAt >= OWN_LINEAGE_REFRESH_TICKS) {
            ownLineageCheckedAt = tickCount;
            ownLineageId = null;
            for (var location : com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.all()) {
                var members = location.knownMembersByType().get(getType());
                if (members != null && members.contains(getUUID())) {
                    ownLineageId = location.lineageFactionId();
                    break;
                }
            }
        }
        return ownLineageId;
    }

    private net.minecraft.resources.@org.jetbrains.annotations.Nullable ResourceLocation ownLineageId;

    private int ownLineageCheckedAt = Integer.MIN_VALUE;

    private static final int OWN_LINEAGE_REFRESH_TICKS = 100;

    private static boolean canPathBreakBlock(LevelReader level, BlockPos pos, BlockState state) {
        if (
            !(level instanceof Level world)
                || !world.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
        ) {
            return false;
        }

        return !state.hasBlockEntity()
            && state.getDestroySpeed(level, pos) >= 0.0f
            && !state.is(AlienBlockTags.XENOMORPH_IMMUNE);
    }

    private SearchConfig createHiveIntruderSearchConfig() {
        var searchConfig = SearchConfig.fromFollowRange(HIVE_INTRUDER_PATH_SEARCH_RANGE);

        return new SearchConfig(
            searchConfig.maxSearchNodes(),
            searchConfig.heuristicWeight(),
            HIVE_INTRUDER_MAX_PATH_LENGTH,
            0.5f
        );
    }

    @Override
    public final PathNavigator getPathNavigator() {
        return getHiveIntruderTargetOrNull() != null ? hiveIntruderPathNavigator : pathNavigator;
    }

    /**
     * Not shoved off a wall by its own pack: like vanilla's ladder exemption, a body on a wall or ceiling, or mid-hop
     * over the top, can't be pushed.
     */
    @Override
    public boolean isPushable() {
        if (climbState != null && (climbState.isAttached() || climbState.isCrestHopping())) {
            return false;
        }

        return super.isPushable();
    }

    public final boolean hasActiveBLibPath() {
        return isPathActive(pathNavigator) || isPathActive(hiveIntruderPathNavigator);
    }

    private static boolean isPathActive(PathNavigator navigator) {
        var state = navigator.getState();
        return state.isPathPending() || state.isNavigating();
    }

    @Override
    public @Nullable EntityType<? extends Alien> getTypeForVariant(AlienVariant alienVariant) {
        return config.variantResolver().apply(alienVariant);
    }

    /**
     * Exposes the protected regen to {@code IncapacitatableRoyal}, so the incapacitation bar heals at the same rate.
     */
    public float healthRegenPerSecondForRecovery() {
        return getHealthRegenPerSecond();
    }

    @Override
    protected float getHealthRegenPerSecond() {
        return config.healthRegenPerSecond();
    }

    /**
     * Attack speed: 1.0 is normal, 2.5 means attacks take 1/2.5 of their authored ticks. Animators set clip speed from
     * the synced duration, so the swing stays in step with the damage tick. Applies where the executor honours it; see
     * {@link AttackExecutor#totalDurationInTicks(Xenomorph, AttackType)}.
     */
    public float attackSpeedMultiplier() {
        return 1.0F;
    }

    /** Applies {@link #attackSpeedMultiplier()} to an authored tick count, never dropping below a single tick. */
    public int scaleAttackDuration(int authoredTicks) {
        var multiplier = attackSpeedMultiplier();

        if (multiplier <= 1.0F) {
            return authoredTicks;
        }

        return Math.max(1, Math.round(authoredTicks / multiplier));
    }

    @Override
    public boolean isPushedByFluid() {
        return config.isPushedByFluid();
    }

    public void runAttackAnimations() {
        var attackConfig = config.attackConfig();

        if (attackConfig == null || !attackConfig.hasRegulars()) {
            return;
        }

        var attack = attackConfig.selectRegular(random, cooldownTracker, this);

        if (attack == null) {
            return;
        }

        startAttack(attack, getTarget());
    }

    public boolean isAttacking() {
        return !attackType.get().isNone();
    }

    public boolean isExecutingTriggeredAttack() {
        var attackConfig = config.attackConfig();
        return activeAttack != null && attackConfig != null && attackConfig.triggered().contains(activeAttack);
    }

    public boolean canUseAttack(AttackType attack) {
        return !attack.isNone() && attack.canUse(this);
    }

    protected void resetAttackType() {
        attackType.set(AttackType.NONE);
    }

    public void startAttack(AttackType attack, @Nullable LivingEntity target) {
        if (!canUseAttack(attack)) {
            return;
        }

        if (activeAttack != null) {
            completeActiveAttack();
        }

        var executor = attack.executorFactory().get();
        var totalTicks = executor.totalDurationInTicks(this, attack);

        activeAttack = attack;
        activeExecutor = executor;

        playAttackSound(attack);
        cooldownTracker.start(attack);

        attackType.set(attack);
        beginAttack(totalTicks);

        executor.onStart(this, attack, target);
    }

    private void completeActiveAttack() {
        if (activeExecutor != null && activeAttack != null) {
            activeExecutor.onComplete(this, activeAttack);
        }

        activeAttack = null;
        activeExecutor = null;
        resetAttackType();
        attackDurationInTicks.set(0);
    }

    private void playAttackSound(AttackType attack) {
        if (attack.sound() == null) {
            return;
        }

        playSound(
            attack.sound().get(),
            getSoundVolume(),
            (random.nextFloat() - random.nextFloat()) * 0.2F + 1.0F
        );
    }

    public AttackCooldownTracker getCooldownTracker() {
        return cooldownTracker;
    }

    public XenomorphConfig getConfig() {
        return config;
    }

    @SuppressWarnings("unchecked")
    protected <T extends Xenomorph> Graph<T> getActiveGOAPGraph(Graph<T> defaultGraph) {
        if (cocoonManager.shouldRunCocoonAction()) {
            return (Graph<T>) CocoonGOAP.GRAPH;
        }

        // A counting gauntlet or a lit nuke nearby: drop everything and tear it apart.
        return com.alien.common.gameplay.entity.living.alien.xenomorph.ai.threat.ThreatResponse.choose(this, defaultGraph);
    }

    public void beginAttack(int durationInTicks) {
        attackDurationInTicks.set(durationInTicks);
        attackId.set(attackId.get() + 1);
        attackStartedAtGameTime.set((int) level().getGameTime());
    }

    /**
     * Changes the visible/synced attack type without a new executor, for swapping animations mid-attack (e.g. windup to
     * active cleave).
     */
    public void transitionAttack(AttackType newAttackType, int newDurationInTicks) {
        attackType.set(newAttackType);
        beginAttack(newDurationInTicks);
    }

    // ---- Crawl retreat ----------------------------------------------------------------------------------------------
    // A crawling xeno that lost both arms escapes to the hive instead of fighting: to a nearby vent (absorbed by
    // BroodBankTask) or away until its chunk unloads (HiveIdentityReserveUnloadHandler). It bites only in self-defence.

    /** An enemy inside this range keeps or justifies a target while retreating. */
    private static final double RETREAT_DEFENSE_RANGE_SQUARED = 6.0 * 6.0;

    /** How long a hit keeps its attacker as a valid defensive target. */
    private static final int RETREAT_RETALIATION_TICKS = 100;

    /** A vent within this range counts as "close by" and is walked to; beyond it, the xeno flees toward unload. */
    private static final double RETREAT_VENT_RANGE_SQUARED = 64.0 * 64.0;

    /** Whether the current reserve-return mark was set by the retreat rule. Transient: re-derived after load. */
    private boolean crawlRetreatMarked;

    private long lastRetreatSteerTick;

    /** How often the retreat rule re-asks whether this xeno is caged; the containment check is too costly per tick. */
    private static final long RETREAT_CONTAINED_RECHECK_TICKS = 100L;

    /** The last containment answer for the retreat rule, and the game time to ask again. Transient. */
    private boolean retreatContained;

    private long retreatContainedNextCheck;

    private boolean isContainedForRetreat() {
        if (!(level() instanceof net.minecraft.server.level.ServerLevel containmentLevel)) {
            return false;
        }
        var gameTime = containmentLevel.getGameTime();
        // Also re-ask if the clock went backwards (a /time set), so the cached answer can't stick.
        if (
            gameTime >= retreatContainedNextCheck || retreatContainedNextCheck - gameTime > RETREAT_CONTAINED_RECHECK_TICKS
        ) {
            retreatContainedNextCheck = gameTime + RETREAT_CONTAINED_RECHECK_TICKS;
            retreatContained = com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(
                containmentLevel,
                this
            );
        }
        return retreatContained;
    }

    private void tickCrawlRetreat() {
        var retreating = getCrawlingManager().isCrawling()
            && !XenomorphAttackLimbRequirement.ANY_ARM.isSatisfiedBy(this)
            && !getType().is(AlienEntityTypeTags.QUEENS)
            && convoyMembership() == null
            && !hasCustomName()
            // A player's growth-suppressed or caged specimen is never sent off to be banked.
            && !isPoisoned()
            && !isContainedForRetreat();

        com.alien.common.gameplay.hive.location.HiveLocation location = null;
        if (retreating) {
            location = com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver.reserveReturnLocation(this);
            // A hiveless stray has nowhere to crawl back to and nothing to rejoin - it keeps fighting instead.
            retreating = location != null && location.isAlive();
        }

        if (!retreating) {
            if (crawlRetreatMarked) {
                crawlRetreatMarked = false;
                clearReserveReturnMark();
            }
            return;
        }

        if (!crawlRetreatMarked) {
            crawlRetreatMarked = true;
            markForReserveReturn(level().getGameTime());
        }

        // Defensive-only targeting: keep a target only if it hit us recently or is within bite range. The crawl bite
        // still fires against it; otherwise the target is dropped and it runs.
        var target = getTarget();
        if (target != null) {
            var recentlyHitByTarget = getLastHurtByMob() == target
                && tickCount - getLastHurtByMobTimestamp() <= RETREAT_RETALIATION_TICKS;
            if (!recentlyHitByTarget && distanceToSqr(target) > RETREAT_DEFENSE_RANGE_SQUARED) {
                setTarget(null);
                target = null;
            }
        }
        if (target != null) {
            return; // defend where it stands; escape resumes the moment the threat lapses
        }

        // Escape steering, re-issued once a second so idle wandering can't undo it: walk to a nearby vent, or else away
        // from the nearest player, which is where chunks unload.
        var gameTime = level().getGameTime();
        if (gameTime - lastRetreatSteerTick < 20L) {
            return;
        }
        lastRetreatSteerTick = gameTime;

        var vent = com.alien.common.gameplay.hive.economy.BroodBankTask.nearestVent(location, blockPosition());
        if (vent != null && vent.distSqr(blockPosition()) <= RETREAT_VENT_RANGE_SQUARED) {
            getNavigation().moveTo(vent.getX() + 0.5, vent.getY(), vent.getZ() + 0.5, 1.0);
            return;
        }

        // Creative and spectator players are not something to run from.
        var nearestPlayer = level().getNearestPlayer(
            this,
            128.0
        );
        if (com.alien.common.util.AlienPredicates.isIgnoredByHive(nearestPlayer)) {
            nearestPlayer = null;
        }
        if (nearestPlayer != null) {
            var away = net.minecraft.world.entity.ai.util.DefaultRandomPos.getPosAway(
                this,
                16,
                7,
                nearestPlayer.position()
            );
            if (away != null) {
                getNavigation().moveTo(away.x, away.y, away.z, 1.0);
            }
        }
        // No player within 128 blocks: stand still and let the chunk unload around it.
    }

    @Override
    public void tick() {
        super.tick();

        // Profiler laps; free while no session runs.
        var perfLap = com.blib.api.common.perf.v1.BLibPerf.start();

        if (!level().isClientSide) {
            applyLostLimbMaxHealthPenalty();
            breakIntersectingCobwebs();
            escapeHumanRazorWire();
            breakFrenziedRaidObstructions();
            breakRaidContainmentTargets();
            shoulderThroughObstructions();
            updateSurfaceClimbPermission();
            ceilingAmbush.tick();
            jumpShortWallTowardTarget();
            // A xeno outside every hive claim that is stranded on a ledge or wedged in a block is moved the few blocks
            // it could not manage. Hive members inside a claim are handled by the hive's own sweep.
            com.alien.common.gameplay.hive.economy.StrandedMemberRecovery.tickWild(this);
        }

        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.obstacles", perfLap);
        crawlingManager.tick();
        cocoonManager.maintainLockedState();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.crawl+cocoon", perfLap);

        growthManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.growthManager", perfLap);
        resinManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.resinManager", perfLap);
        xenomorphData.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.data", perfLap);

        // Animation diagnostic: inert unless this exact entity is being watched.

        if (!level().isClientSide) {

            com.alien.common.gameplay.hive.diag.AnimationDiag.record(this);

        }

        // A dig gait can outlive the site that set it - see clearStaleDigGait.
        if (!level().isClientSide && tickCount % 40 == 0) {
            com.alien.common.gameplay.hive.structure.carve.CarveWorkers.clearStaleDigGait(this);
        }

        updateDimensionsBasedOnWaterState();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.diag+dims", perfLap);

        if (!level().isClientSide) {
            cooldownTracker.tick();
            clearExpiredHiveIntruderTarget();
            tickCrawlRetreat();
            isolatedRoyalAscension.tick();
        }

        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.cooldowns+ascension", perfLap);

        if (!level().isClientSide && isLunging.get() && onGround()) {
            isLunging.set(false);
        }

        // canContinue, not canUseAttack: a posture flip mid-swing must not cut the running attack short.
        if (!level().isClientSide && activeAttack != null && (activeAttack.isNone() || !activeAttack.canContinue(this))) {
            completeActiveAttack();
        }

        if (!level().isClientSide && activeAttack != null && activeExecutor != null) {
            var stillActive = activeExecutor.onTick(this, activeAttack);

            if (!stillActive) {
                completeActiveAttack();
            }
        }

        if (!level().isClientSide) {
            var target = getTarget();

            if (target != null && !AlienPredicates.canContinueTargeting(this, target)) {
                setTarget(null);
            }

            perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.attack+targetCheck", perfLap);

            if (this instanceof GOAPUser<?>) {
                tryAlertNearbyXenomorphs();
            }

            com.blib.api.common.perf.v1.BLibPerf.lap(this, "xeno.alertNearby", perfLap);
        }
    }

    private void applyLostLimbMaxHealthPenalty() {
        var attributeInstance = getAttribute(Attributes.MAX_HEALTH);

        if (attributeInstance == null) {
            return;
        }

        var detachedLimbs = countDetachedLimbs();

        // Nothing lost and nothing applied: leave the attribute map alone.
        if (detachedLimbs == lastAppliedDetachedLimbs) {
            return;
        }

        lastAppliedDetachedLimbs = detachedLimbs;
        attributeInstance.removeModifier(LOST_LIMB_MAX_HEALTH_MODIFIER);

        if (detachedLimbs <= 0) {
            return;
        }

        attributeInstance.addTransientModifier(
            new AttributeModifier(
                LOST_LIMB_MAX_HEALTH_MODIFIER,
                -detachedLimbs * MAX_HEALTH_REDUCTION_PER_LOST_LIMB,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
            )
        );

        if (getHealth() > getMaxHealth()) {
            setHealth(getMaxHealth());
        }
    }

    private int countDetachedLimbs() {
        if (!(this instanceof Dismemberable dismemberable)) {
            return 0;
        }

        var manager = dismemberable.getDismembermentManager();

        if (manager == null || !manager.hasAnyDetached()) {
            return 0;
        }

        var count = 0;

        for (var definition : LimbDefinitionRegistry.getDefinitions(getType())) {
            if (manager.isDetached(definition)) {
                count++;
            }
        }

        return count;
    }

    private void breakIntersectingCobwebs() {
        // Throttled: the hitbox scan is expensive and almost never finds a cobweb, and a web slows a mob far longer
        // than the interval.
        if (tickCount % COBWEB_SWEEP_INTERVAL_TICKS != 0) {
            return;
        }

        // Webs never slow a xeno (makeStuckInBlock skips them), so with mobGriefing off they are left alone.
        if (!level().getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return;
        }

        var level = level();
        var boundingBox = getBoundingBox();
        var minX = Mth.floor(boundingBox.minX);
        var minY = Mth.floor(boundingBox.minY);
        var minZ = Mth.floor(boundingBox.minZ);
        var maxX = Mth.floor(boundingBox.maxX);
        var maxY = Mth.floor(boundingBox.maxY);
        var maxZ = Mth.floor(boundingBox.maxZ);

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    var pos = new BlockPos(x, y, z);

                    if (level.getBlockState(pos).is(Blocks.COBWEB)) {
                        level.destroyBlock(pos, false, this);
                    }
                }
            }
        }
    }

    private static final int RAZOR_WIRE_SCAN_INTERVAL_TICKS = 4;

    /** Whether the last razor-wire scan found wire in the hitbox. */
    private boolean inRazorWire;

    private void escapeHumanRazorWire() {
        // Skip the per-tick bounding-box scan when nothing is in the razor-wire tag, as the path classifier does.
        if (!hasAnyRazorWire()) {
            return;
        }

        // Scanned every 4th tick (staggered by id) while clear of wire, every tick once caught in it so the push-out
        // stays smooth. The hitbox scan is costly for the big castes.
        if (!inRazorWire && (tickCount + getId()) % RAZOR_WIRE_SCAN_INTERVAL_TICKS != 0) {
            return;
        }

        var center = averageIntersectingBlockCenter(AlienBlockTags.HUMAN_RAZOR_WIRE);
        inRazorWire = center != null;

        if (center == null) {
            return;
        }

        getNavigation().stop();
        pathNavigator.stop();
        hiveIntruderPathNavigator.stop();

        var away = position().subtract(center.x, getY(), center.z);

        if (away.horizontalDistanceSqr() < 1.0E-4D) {
            away = Vec3.directionFromRotation(0.0F, getYRot());
        }

        var push = away.normalize().scale(0.18D);
        setDeltaMovement(getDeltaMovement().add(push.x, 0.0D, push.z));
    }

    private void breakFrenziedRaidObstructions() {
        if (tickCount % FRENZIED_RAID_BREAKOUT_INTERVAL_TICKS != 0) {
            return;
        }

        if (!level().getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return;
        }

        if (!hasEffect(AlienMobEffects.getFrenzyHolder())) {
            return;
        }

        var pos = firstIntersectingFrenzyBreakoutBlock();
        if (pos == null) {
            pos = firstLineOfSightFrenzyBreakoutBlock();
        }
        if (pos == null) {
            return;
        }

        getNavigation().stop();
        pathNavigator.stop();
        hiveIntruderPathNavigator.stop();
        damageRaidBreakoutBlock(pos);
    }

    private @Nullable BlockPos firstIntersectingFrenzyBreakoutBlock() {
        var level = level();
        var boundingBox = getBoundingBox().inflate(0.08D);
        var minX = Mth.floor(boundingBox.minX);
        var minY = Mth.floor(boundingBox.minY);
        var minZ = Mth.floor(boundingBox.minZ);
        var maxX = Mth.floor(boundingBox.maxX);
        var maxY = Mth.floor(boundingBox.maxY);
        var maxZ = Mth.floor(boundingBox.maxZ);

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    var pos = new BlockPos(x, y, z);
                    if (canFrenziedRaidBreakoutBlock(level.getBlockState(pos), pos)) {
                        return pos;
                    }
                }
            }
        }

        return null;
    }

    private @Nullable BlockPos firstLineOfSightFrenzyBreakoutBlock() {
        var target = getTarget();
        if (target == null || !target.isAlive() || getSensing().hasLineOfSight(target)) {
            return null;
        }

        var clipContext = new ClipContext(
            getEyePosition(),
            target.getEyePosition(),
            ClipContext.Block.COLLIDER,
            ClipContext.Fluid.NONE,
            this
        );
        var hit = level().clip(clipContext);
        if (hit.getType() == HitResult.Type.MISS) {
            return null;
        }

        var pos = hit.getBlockPos();
        return canFrenziedRaidBreakoutBlock(level().getBlockState(pos), pos) ? pos : null;
    }

    /** The hardness ceiling an ordinary dig respects. */
    private static final float SHOULDER_BREAK_DESTROY_TIME_LIMIT = 6.0F;

    /** Break progress per pass while walking. */
    private static final float SHOULDER_BREAK_BASE_SPEED = 50.0F;

    /** Running breaks blocks at four times the walking rate. */
    private static final float SHOULDER_BREAK_RUN_MULTIPLIER = 4.0F;

    /** How far above its own walk pace a caste counts as running. */
    private static final double SHOULDER_BREAK_RUN_FACTOR = 1.15;

    /** Below this the caste fits through the openings that trap the big ones, so it has no business smashing them. */
    private static final float SHOULDER_BREAK_MIN_HEIGHT = 3.0F;

    // #########################
    // ## SHORT-WALL JUMPING ##
    // #########################

    /**
     * The tallest wall a drone or warrior hops. This is a jump impulse, not {@code maxUpStep}: the crusher charge and
     * chrysalis roll draw their terrain-vs-wall lines from the 1.5 step height, so it must not change.
     */
    private static final int WALL_JUMP_MAX_HEIGHT = 3;

    /**
     * Upward impulse, tuned to clear {@link #WALL_JUMP_MAX_HEIGHT} with a little margin. Apex height goes with the
     * square of the impulse; vanilla's 0.42 clears about 1.25 blocks.
     */
    private static final double WALL_JUMP_IMPULSE = 0.72;

    /** A nudge forward so they clear the lip and land ON the wall instead of sliding back down its face. */
    private static final double WALL_JUMP_FORWARD_BOOST = 0.28;

    /** Half a second between wall-jump checks. */
    private static final int WALL_JUMP_INTERVAL_TICKS = 10;

    /** Half a second between shoulder-break scans. */
    private static final int SHOULDER_BREAK_INTERVAL_TICKS = 10;

    /** Roughly 0.05 blocks a tick - enough to tell walking from standing still and being shoved. */
    private static final double SHOULDER_BREAK_MIN_SPEED_SQUARED = 0.0025;

    /** A little past the hitbox, so it clears the way ahead rather than only what it is already inside. */
    private static final double SHOULDER_BREAK_REACH = 0.25;

    /**
     * Hops a short wall between this xenomorph and its target. A reaction to being stopped, not planned pathing. Only
     * for castes too short to shoulder through walls, and only with a target, so an idle hive doesn't hop about.
     */
    private void jumpShortWallTowardTarget() {
        if (tickCount % WALL_JUMP_INTERVAL_TICKS != 0 || !onGround() || Boolean.TRUE.equals(isCrawling.get())) {
            return;
        }

        var target = getTarget();
        if (target == null || !target.isAlive()) {
            return;
        }

        // Only a fallback when the caste can't climb right now: a climber goes up the wall on a planned route instead.
        if (surfaceClimbCapableNow) {
            return;
        }

        // Only castes that cannot shoulder through. Anything tall enough to break a wall should break it.
        if (getBbHeight() >= SHOULDER_BREAK_MIN_HEIGHT) {
            return;
        }

        // Actually stopped this tick (horizontalCollision), not merely near something.
        if (!horizontalCollision) {
            return;
        }

        var toTarget = new Vec3(target.getX() - getX(), 0.0, target.getZ() - getZ());
        if (toTarget.lengthSqr() < 1.0E-4) {
            return;
        }

        var forward = toTarget.normalize();
        var ahead = BlockPos.containing(getX() + forward.x, getY(), getZ() + forward.z);
        var feetY = ahead.getY();

        // Walk the column ahead: find the top of the obstruction, and refuse if it is taller than we can clear.
        var topOffset = 0;
        for (var offset = 0; offset <= WALL_JUMP_MAX_HEIGHT; offset++) {
            if (!level().getBlockState(ahead.above(offset)).getCollisionShape(level(), ahead.above(offset)).isEmpty()) {
                topOffset = offset + 1;
            }
        }

        // Nothing there, or too tall to clear.
        if (topOffset == 0 || topOffset > WALL_JUMP_MAX_HEIGHT) {
            return;
        }

        // Somewhere to land: the space above the wall must be clear enough to stand in.
        for (var clearance = 0; clearance < Math.max(1, Mth.ceil(getBbHeight())); clearance++) {
            var landing = ahead.above(topOffset + clearance);
            if (!level().getBlockState(landing).getCollisionShape(level(), landing).isEmpty()) {
                return;
            }
        }

        var motion = getDeltaMovement();
        setDeltaMovement(
            motion.x + forward.x * WALL_JUMP_FORWARD_BOOST,
            WALL_JUMP_IMPULSE,
            motion.z + forward.z * WALL_JUMP_FORWARD_BOOST
        );
        hasImpulse = true;
    }

    /**
     * Large castes (at least {@code SHOULDER_BREAK_MIN_HEIGHT} tall) break blocks against the top half of their hitbox
     * as they move, so low openings and stray blocks give way while the legs still stop them at a solid wall.
     * Progressive through the normal break-progress manager, four times faster when running, only while moving and with
     * mobGriefing on. Breaks only what an ordinary dig could.
     */
    private void shoulderThroughObstructions() {
        if (getBbHeight() < SHOULDER_BREAK_MIN_HEIGHT || tickCount % SHOULDER_BREAK_INTERVAL_TICKS != 0) {
            return;
        }

        if (!level().getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return;
        }

        var motion = getDeltaMovement();
        var speedSquared = motion.x * motion.x + motion.z * motion.z;
        if (speedSquared < SHOULDER_BREAK_MIN_SPEED_SQUARED) {
            return;
        }

        // Walking breaks at normal speed, running at 4x. Running is judged against the caste's own walk speed.
        var walkSpeed = getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        var running = Math.sqrt(speedSquared) > walkSpeed * SHOULDER_BREAK_RUN_FACTOR;
        var breakSpeed = SHOULDER_BREAK_BASE_SPEED * (running ? SHOULDER_BREAK_RUN_MULTIPLIER : 1.0F);

        var box = getBoundingBox();
        var shoulders = new net.minecraft.world.phys.AABB(
            box.minX,
            box.minY + box.getYsize() * 0.5,
            box.minZ,
            box.maxX,
            box.maxY,
            box.maxZ
        ).inflate(SHOULDER_BREAK_REACH, 0.0, SHOULDER_BREAK_REACH);

        for (
            var pos : BlockPos.betweenClosed(
                net.minecraft.core.BlockPos.containing(shoulders.minX, shoulders.minY, shoulders.minZ),
                net.minecraft.core.BlockPos.containing(shoulders.maxX, shoulders.maxY, shoulders.maxZ)
            )
        ) {
            if (canShoulderAside(pos)) {
                com.blib.api.common.block.v1.BlockBreakProgressManager.damage(level(), pos, breakSpeed);
            }
        }
    }

    /**
     * The same test an ordinary dig applies: no block entities, nothing unbreakable, nothing tagged immune, nothing
     * harder than the dig limit.
     */
    private boolean canShoulderAside(BlockPos pos) {
        var state = level().getBlockState(pos);

        return !state.isAir()
            && !state.hasBlockEntity()
            && state.getDestroySpeed(level(), pos) != -1.0F
            && state.getBlock().defaultDestroyTime() < SHOULDER_BREAK_DESTROY_TIME_LIMIT
            && !state.is(AlienBlockTags.XENOMORPH_IMMUNE)
            // Not resin: the hive keeps its own corridors clear, and breaking it would only be rebuilt.
            && !state.is(AlienBlockTags.RESIN);
    }

    private boolean canFrenziedRaidBreakoutBlock(BlockState state, BlockPos pos) {
        if (state.isAir() || state.hasBlockEntity()) {
            return false;
        }
        if (state.getDestroySpeed(level(), pos) < 0.0F) {
            return false;
        }

        return state.is(AlienBlockTags.XENOMORPH_FRENZY_BREAKABLE);
    }

    private void breakRaidContainmentTargets() {
        if (tickCount % RAID_CONTAINMENT_BREAKOUT_INTERVAL_TICKS != 0) {
            return;
        }
        if (!level().getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return;
        }
        if (!hasEffect(AlienMobEffects.getFrenzyHolder()) || !ConvoyMemberTracker.isRaidMember(this)) {
            return;
        }
        if (this instanceof Queen) {
            return;
        }

        if (tryBreakOutNearbyQueen()) {
            clearRaidEggTarget();
            return;
        }
        if (!tryBreakOutNearbyEgg()) {
            clearRaidEggTarget();
        }
    }

    private boolean tryBreakOutNearbyQueen() {
        var bounds = getBoundingBox().inflate(RAID_CONTAINMENT_TARGET_RADIUS_BLOCKS);
        var queens = level().getEntitiesOfClass(
            Queen.class,
            bounds,
            queen -> queen != this
                && queen.isAlive()
                && !queen.isRemoved()
                && com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isCaptive(queen)
                && queen.getVariant() == getVariant()
        );

        Queen nearest = null;
        var nearestDistance = Double.MAX_VALUE;
        for (var queen : queens) {
            var distance = distanceToSqr(queen);
            if (distance < nearestDistance) {
                nearest = queen;
                nearestDistance = distance;
            }
        }
        if (nearest == null) {
            return false;
        }

        var anchor = nearest.getBindManager()
            .anchors()
            .stream()
            .filter(pos -> level().getBlockEntity(pos) instanceof AnchorBlockEntity)
            .min((first, second) -> Double.compare(distanceToSqr(first.getCenter()), distanceToSqr(second.getCenter())))
            .orElse(null);
        if (anchor != null) {
            return workOnAnchor(anchor);
        }

        var containment = firstTargetedContainmentBlockAround(nearest);
        if (containment != null) {
            breakOrMoveToContainment(containment);
            return true;
        }
        // If she still wears the inhibitor and this raider has reached her, it comes off.
        if (nearest.isInhibited() && com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.canReach(this, nearest)) {
            getNavigation().stop();
            com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.tearOffInhibitor(this, nearest);
            return true;
        }
        moveToward(nearest.position());
        return true;
    }

    private boolean workOnAnchor(BlockPos anchorPos) {
        if (distanceToSqr(anchorPos.getCenter()) > RAID_CONTAINMENT_BREAK_RANGE_BLOCKS * RAID_CONTAINMENT_BREAK_RANGE_BLOCKS) {
            moveToward(anchorPos.getCenter());
            return true;
        }

        // A rescue raider strikes the chain, never the anchor, so the anchor stays usable. Once a second, the same
        // cadence and roll as a kin rescuer (this runs every 10 ticks, so every other call).
        if (level().getBlockEntity(anchorPos) instanceof AnchorBlockEntity anchor && anchor.hasChain()) {
            getNavigation().stop();
            if (tickCount % 20 == 0) {
                com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.strikeChain(
                    this,
                    anchorPos,
                    com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.RESCUE_CHAIN_BREAK_CHANCE
                );
            }
            return true;
        }
        return false;
    }

    private boolean tryBreakOutNearbyEgg() {
        clearExpiredRaidEggFailures();

        var bounds = getBoundingBox().inflate(RAID_CONTAINMENT_TARGET_RADIUS_BLOCKS);
        var eggs = level().getEntitiesOfClass(
            Ovomorph.class,
            bounds,
            egg -> egg.isAlive()
                && !egg.isRemoved()
                && egg.getVariant() == getVariant()
                && !egg.getHatchManager().isHatching()
                && !egg.getHatchManager().isHatched()
                && ConvoyMemberTracker.isNearActiveRaidContext(egg, RAID_CONTAINMENT_TARGET_RADIUS_BLOCKS)
                && !isRaidEggFailureCoolingDown(egg.getUUID())
        );

        // Nearest first, with at most RAID_EGG_PATH_PROBES path searches per pass; the first egg that qualifies is the
        // nearest anyway.
        var sorted = new java.util.ArrayList<>(eggs);
        sorted.sort(java.util.Comparator.comparingDouble(this::distanceToSqr));
        Ovomorph nearest = null;
        var nearestDistance = Double.MAX_VALUE;
        var probes = 0;
        for (var egg : sorted) {
            if (probes >= RAID_EGG_PATH_PROBES) {
                break;
            }
            probes++;
            if (!canAttemptRaidEgg(egg)) {
                continue;
            }
            nearest = egg;
            nearestDistance = distanceToSqr(egg);
            break;
        }
        if (nearest == null) {
            return false;
        }

        updateRaidEggProgress(nearest, nearestDistance);
        if (shouldAbandonRaidEgg(nearest, nearestDistance)) {
            failRaidEggTarget(nearest.getUUID());
            return false;
        }

        var containment = firstTargetedContainmentBlockAround(nearest);
        if (containment != null) {
            breakOrMoveToContainment(containment);
            return true;
        }

        if (distanceToSqr(nearest) <= RAID_CONTAINMENT_BREAK_RANGE_BLOCKS * RAID_CONTAINMENT_BREAK_RANGE_BLOCKS) {
            nearest.tryHatch();
            clearRaidEggTarget();
        } else {
            moveToward(nearest.position());
        }
        return true;
    }

    private boolean canAttemptRaidEgg(Ovomorph egg) {
        if (raidEggHigherPriorityTargetCount(egg) >= RAID_EGG_MAX_ATTACKERS) {
            return false;
        }
        if (firstTargetedContainmentBlockAround(egg) != null) {
            return true;
        }

        var path = getNavigation().createPath(egg, 0);
        return path != null && path.canReach();
    }

    private boolean isCurrentRaidEggTarget(Ovomorph egg) {
        return raidEggTargetId != null && raidEggTargetId.equals(egg.getUUID());
    }

    private int raidEggHigherPriorityTargetCount(Ovomorph egg) {
        var bounds = egg.getBoundingBox().inflate(RAID_CONTAINMENT_TARGET_RADIUS_BLOCKS);
        var count = 0;

        for (
            var xenomorph : level().getEntitiesOfClass(
                Xenomorph.class,
                bounds,
                xenomorph -> xenomorph != this
                    && xenomorph.isAlive()
                    && !xenomorph.isRemoved()
                    && xenomorph.hasEffect(AlienMobEffects.getFrenzyHolder())
                    && ConvoyMemberTracker.isRaidMember(xenomorph)
            )
        ) {
            if (xenomorph.isCurrentRaidEggTarget(egg) && xenomorph.getUUID().compareTo(getUUID()) < 0) {
                count++;
            }
        }

        return count;
    }

    private void updateRaidEggProgress(Ovomorph egg, double distanceSqr) {
        if (!isCurrentRaidEggTarget(egg)) {
            raidEggTargetId = egg.getUUID();
            raidEggTargetStartedAtTick = tickCount;
            raidEggNoProgressTicks = 0;
            raidEggLastDistanceSqr = distanceSqr;
            return;
        }

        if (distanceSqr + RAID_EGG_PROGRESS_EPSILON_SQR < raidEggLastDistanceSqr) {
            raidEggNoProgressTicks = 0;
            raidEggLastDistanceSqr = distanceSqr;
            return;
        }

        raidEggNoProgressTicks += RAID_CONTAINMENT_BREAKOUT_INTERVAL_TICKS;
    }

    private boolean shouldAbandonRaidEgg(Ovomorph egg, double distanceSqr) {
        if (firstTargetedContainmentBlockAround(egg) != null) {
            return false;
        }
        if (tickCount - raidEggTargetStartedAtTick > RAID_EGG_MAX_ATTEMPT_TICKS) {
            return true;
        }
        if (raidEggNoProgressTicks > RAID_EGG_NO_PROGRESS_TICKS) {
            return true;
        }
        if (distanceSqr <= RAID_CONTAINMENT_BREAK_RANGE_BLOCKS * RAID_CONTAINMENT_BREAK_RANGE_BLOCKS) {
            return false;
        }
        // The no-progress timer already catches a raider that can't close in; the path re-check only runs now and then.
        if (tickCount % RAID_EGG_ABANDON_RECHECK_TICKS != 0) {
            return false;
        }

        var path = getNavigation().createPath(egg, 0);
        return path == null || !path.canReach();
    }

    private boolean isRaidEggFailureCoolingDown(UUID eggId) {
        var expiresAtTick = failedRaidEggTargets.get(eggId);
        if (expiresAtTick == null) {
            return false;
        }
        if (expiresAtTick <= tickCount) {
            failedRaidEggTargets.remove(eggId);
            return false;
        }
        return true;
    }

    private void failRaidEggTarget(UUID eggId) {
        failedRaidEggTargets.put(eggId, tickCount + RAID_EGG_FAILED_COOLDOWN_TICKS);
        clearRaidEggTarget();
        getNavigation().stop();
    }

    private void clearRaidEggTarget() {
        raidEggTargetId = null;
        raidEggTargetStartedAtTick = 0;
        raidEggNoProgressTicks = 0;
        raidEggLastDistanceSqr = Double.MAX_VALUE;
    }

    private void clearExpiredRaidEggFailures() {
        failedRaidEggTargets.entrySet().removeIf(entry -> entry.getValue() <= tickCount);
    }

    private @Nullable BlockPos firstTargetedContainmentBlockAround(Entity target) {
        var base = target.blockPosition();
        var orderedDirections = new Direction[] {
            Direction.NORTH,
            Direction.SOUTH,
            Direction.WEST,
            Direction.EAST,
            Direction.UP,
            Direction.DOWN
        };

        for (var direction : orderedDirections) {
            var pos = base.relative(direction);
            if (canBreakTargetedContainmentBlock(pos)) {
                return pos;
            }
        }

        var above = base.above(2);
        if (canBreakTargetedContainmentBlock(above)) {
            return above;
        }
        return null;
    }

    private boolean canBreakTargetedContainmentBlock(BlockPos pos) {
        var state = level().getBlockState(pos);
        if (state.isAir() || state.hasBlockEntity()) {
            return false;
        }
        if (state.getDestroySpeed(level(), pos) < 0.0F || state.is(AlienBlockTags.XENOMORPH_IMMUNE)) {
            return false;
        }
        return state.is(AlienBlockTags.XENOMORPH_FRENZY_BREAKABLE)
            || state.isSuffocating(level(), pos)
            || !state.getCollisionShape(level(), pos).isEmpty();
    }

    private void breakOrMoveToContainment(BlockPos pos) {
        if (distanceToSqr(pos.getCenter()) > RAID_CONTAINMENT_BREAK_RANGE_BLOCKS * RAID_CONTAINMENT_BREAK_RANGE_BLOCKS) {
            moveToward(pos.getCenter());
            return;
        }

        getNavigation().stop();
        pathNavigator.stop();
        hiveIntruderPathNavigator.stop();
        damageRaidBreakoutBlock(pos);
    }

    private BlockBreakProgressManager.Result damageRaidBreakoutBlock(BlockPos pos) {
        var state = level().getBlockState(pos);
        if (!canDamageRaidBreakoutBlock(state, pos)) {
            return BlockBreakProgressManager.Result.NOT_DAMAGED;
        }
        return BlockBreakProgressManager.damage(level(), pos, RAID_BREAKOUT_BLOCK_DAMAGE_PER_ATTEMPT);
    }

    private boolean canDamageRaidBreakoutBlock(BlockState state, BlockPos pos) {
        if (level().getBlockEntity(pos) instanceof AnchorBlockEntity) {
            return state.getDestroySpeed(level(), pos) >= 0.0F && !state.is(AlienBlockTags.XENOMORPH_IMMUNE);
        }
        return canBreakTargetedContainmentBlock(pos) || canFrenziedRaidBreakoutBlock(state, pos);
    }

    private void moveToward(Vec3 pos) {
        getNavigation().moveTo(pos.x, pos.y, pos.z, RAID_CONTAINMENT_NAVIGATION_SPEED);
    }

    private @Nullable Vec3 averageIntersectingBlockCenter(TagKey<Block> blockTag) {
        var level = level();
        var boundingBox = getBoundingBox();
        var minX = Mth.floor(boundingBox.minX);
        var minY = Mth.floor(boundingBox.minY);
        var minZ = Mth.floor(boundingBox.minZ);
        var maxX = Mth.floor(boundingBox.maxX);
        var maxY = Mth.floor(boundingBox.maxY);
        var maxZ = Mth.floor(boundingBox.maxZ);
        var totalX = 0.0D;
        var totalY = 0.0D;
        var totalZ = 0.0D;
        var count = 0;
        var pos = new BlockPos.MutableBlockPos();

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    pos.set(x, y, z);

                    if (level.getBlockState(pos).is(blockTag)) {
                        totalX += x + 0.5D;
                        totalY += y + 0.5D;
                        totalZ += z + 0.5D;
                        count++;
                    }
                }
            }
        }

        if (count <= 0) {
            return null;
        }

        return new Vec3(totalX / count, totalY / count, totalZ / count);
    }

    private void updateDimensionsBasedOnWaterState() {
        if (wasUnderwaterLastTick != isUnderWater()) {
            refreshDimensions();
        }

        this.wasUnderwaterLastTick = isUnderWater();
    }

    /**
     * Propulsion per tick in water. Change it together with {@link #SWIM_DRAG}: terminal speed is about a*d/(1-d).
     */
    private static final float SWIM_ACCELERATION = 0.025F;

    /** Water drag. */
    private static final double SWIM_DRAG = 0.9;

    @Override
    public void travel(@NotNull Vec3 vec3) {
        if (cocoonManager.isLocked()) {
            setDeltaMovement(Vec3.ZERO);
            return;
        }

        // isInWater(), not isUnderWater() (eyes submerged), so a xeno swimming at the surface uses this too. With drag
        // 0.9, SWIM_ACCELERATION 0.025 gives ~0.225 blocks/tick, a little faster than walking. WaterMoveControl steers;
        // this only propels. Nether strains treat lava the same way.
        if (isControlledByLocalInstance() && (isInWater() || (isNetherAfflicted() && isInLava()))) {
            moveRelative(SWIM_ACCELERATION, vec3);
            move(MoverType.SELF, getDeltaMovement());
            setDeltaMovement(getDeltaMovement().scale(SWIM_DRAG));
        } else {
            super.travel(vec3);
        }
    }

    @Override
    public void makeStuckInBlock(@NotNull BlockState blockState, @NotNull Vec3 movementMultiplier) {
        if (blockState.is(Blocks.COBWEB) || blockState.is(AlienBlockTags.HUMAN_RAZOR_WIRE)) {
            return;
        }

        super.makeStuckInBlock(blockState, movementMultiplier);
    }

    @Override
    public boolean startRiding(@NotNull Entity entity, boolean force) {
        if (entity instanceof Boat || entity instanceof Minecart) {
            return false;
        }

        return super.startRiding(entity, force);
    }

    @Override
    public @NotNull EntityDimensions getDefaultDimensions(@NotNull Pose pose) {
        // Holding a wall or ceiling, use Alien's climbing box (narrow on a wall, flat under a ceiling) so the body fits
        // the routes BLib planned. climbState is null while the entity is still being constructed.
        if (climbState != null && climbState.isAttached()) {
            return super.getDefaultDimensions(pose);
        }

        var defaultDimensions = getType().getDimensions();
        var shouldBeSmall = crawlingManager.isCrawling() || isUnderWater();
        return defaultDimensions.scale(1, shouldBeSmall ? UNDERWATER_HEIGHT_SCALE : 1);
    }

    @Override
    public void updateDynamicGameEventListener(@NotNull BiConsumer<DynamicGameEventListener<?>, ServerLevel> biConsumer) {
        super.updateDynamicGameEventListener(biConsumer);
        resinManager.updateDynamicGameEventListener(biConsumer);
    }

    @Override
    public boolean canDisableShield() {
        return true;
    }

    @Override
    public float getWalkTargetValue(@NotNull BlockPos blockPos, @NotNull LevelReader levelReader) {
        return 0.0F;
    }

    @Override
    public boolean updateFluidHeightAndDoFluidPushing(@NotNull TagKey<Fluid> tagKey, double d) {
        var modifier = d;

        if (Objects.equals(tagKey, FluidTags.WATER)) {
            modifier = 0;
        }

        if (isNetherAfflicted() && Objects.equals(tagKey, FluidTags.LAVA)) {
            modifier = 0;
        }

        return super.updateFluidHeightAndDoFluidPushing(tagKey, modifier);
    }

    @Override
    public void setTarget(@Nullable LivingEntity livingEntity) {
        if (cocoonManager.isLocked() && livingEntity != null) {
            return;
        }

        // Cameron is never a target, so he does not even get hissed at (CameronsFolly).
        if (com.alien.common.gameplay.entity.living.alien.ovipositor.CameronsFolly.isCameron(livingEntity)) {
            return;
        }

        if (livingEntity != null && !livingEntity.equals(getTarget()) && ambientSoundTime > getAmbientSoundInterval()) {
            playSound(
                AlienSoundEvents.ENTITY_XENOMORPH_HISS.get(),
                getSoundVolume(),
                (random.nextFloat() - random.nextFloat()) * 0.2F + 1.0F
            );
        }

        super.setTarget(livingEntity);
    }

    public void setHiveIntruderTarget(LivingEntity livingEntity) {
        if (cocoonManager.isLocked()) {
            return;
        }

        var activeTarget = getHiveIntruderTargetOrNull();

        if (activeTarget != livingEntity) {
            hiveIntruderPathNavigator.stop();
        }

        hiveIntruderTarget = livingEntity;
        hiveIntruderTargetExpiresAtTick = tickCount + HIVE_INTRUDER_TARGET_MEMORY_TICKS;
        setTarget(livingEntity);
    }

    public @Nullable LivingEntity getHiveIntruderTargetOrNull() {
        if (hiveIntruderTarget == null || tickCount > hiveIntruderTargetExpiresAtTick) {
            return null;
        }

        if (hiveIntruderTarget.isRemoved() || !AlienPredicates.canContinueTargeting(this, hiveIntruderTarget)) {
            return null;
        }

        return hiveIntruderTarget;
    }

    private void clearExpiredHiveIntruderTarget() {
        if (hiveIntruderTarget != null && getHiveIntruderTargetOrNull() == null) {
            var expiredTarget = hiveIntruderTarget;

            hiveIntruderTarget = null;
            hiveIntruderTargetExpiresAtTick = 0;
            hiveIntruderPathNavigator.stop();

            if (expiredTarget == getTarget() && !AlienPredicates.canContinueTargeting(this, expiredTarget)) {
                setTarget(null);
            }
        }
    }

    /**
     * The tick this xenomorph last rallied its kin. Rallying rescans nearby xenos with raycasts, so it runs at most
     * every {@link #RALLY_INTERVAL_TICKS} ticks; hits in between stay pending for the next rally.
     */
    private int lastRallyTick = Integer.MIN_VALUE / 2;

    private static final int RALLY_INTERVAL_TICKS = 10;

    private void tryAlertNearbyXenomorphs() {
        var attacker = getLastHurtByMob();
        // The real last hit: the grudge leash re-stamps vanilla's timestamp every tick, which would rally every 10
        // ticks.
        var hurtTimestamp = getLastHitByMobTimestamp();

        if (attacker == null || hurtTimestamp == xenomorphData.getLastAlertedHurtTimestamp()) {
            return;
        }

        if (tickCount - lastRallyTick < RALLY_INTERVAL_TICKS) {
            return;
        }

        lastRallyTick = tickCount;
        xenomorphData.setLastAlertedHurtTimestamp(hurtTimestamp);

        var nearbyXenomorphs = entitySenseCache.getByTag(AlienEntityTypeTags.XENOMORPHS);

        for (var entity : nearbyXenomorphs) {
            if (
                entity instanceof Xenomorph xenomorph
                    && xenomorph != this
                    // Only rally own-strain xenomorphs: strains are always hostile to one another.
                    && java.util.Objects.equals(xenomorph.getVariant(), getVariant())
                    && xenomorph.getTarget() == null
                    && AlienPredicates.canAcquireTarget(xenomorph, attacker)
            ) {
                xenomorph.setTarget(attacker);
            }
        }
    }

    @Override
    public boolean canAttack(@NotNull LivingEntity target) {
        return !cocoonManager.isLocked() && super.canAttack(target) && AlienPredicates.canContinueTargeting(this, target);
    }

    /**
     * Eggs are not pushed: an ovomorph stays on the cell it was placed on. The queen shuffling while laying would
     * otherwise push eggs inside her hitbox, where no hauler can reach them.
     */
    @Override
    protected void doPush(Entity entity) {
        if (
            !entity.getType().is(AlienEntityTypeTags.FACEHUGGERS)
                && !entity.getType().is(AlienEntityTypeTags.CHESTBURSTERS)
                && !entity.getType().is(AlienEntityTypeTags.ADOLESCENTS)
                && !entity.getType().is(AlienEntityTypeTags.OVOMORPHS)
        ) {
            super.doPush(entity);
        }
    }

    @Override
    public int getAmbientSoundInterval() {
        return 6 * 20;
    }

    @Override
    protected @Nullable SoundEvent getAmbientSound() {
        return getTarget() != null ? AlienSoundEvents.ENTITY_XENOMORPH_HISS.get() : AlienSoundEvents.ENTITY_XENOMORPH_IDLE.get();
    }

    @Override
    protected @NotNull SoundEvent getDeathSound() {
        return AlienSoundEvents.ENTITY_XENOMORPH_DEATH.get();
    }

    @Override
    protected @NotNull SoundEvent getHurtSound(@NotNull DamageSource damageSource) {
        return AlienSoundEvents.ENTITY_XENOMORPH_HURT.get();
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);
        crawlingManager.load(compoundTag);
        cocoonManager.load(compoundTag);
        growthManager.load(compoundTag);
        resinManager.load(compoundTag);
        xenomorphData.load(compoundTag);
        cooldownTracker.load(compoundTag);
        isolatedRoyalAscension.load(compoundTag);
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);
        crawlingManager.save(compoundTag);
        cocoonManager.save(compoundTag);
        growthManager.save(compoundTag);
        resinManager.save(compoundTag);
        xenomorphData.save(compoundTag);
        cooldownTracker.save(compoundTag);
        isolatedRoyalAscension.save(compoundTag);
    }

    public GrowthManager getGrowthManager() {
        return growthManager;
    }

    public CocoonManager getCocoonManager() {
        return cocoonManager;
    }

    @Override
    public ResinManager getResinManager() {
        return resinManager;
    }

    public XenomorphData getXenomorphData() {
        return xenomorphData;
    }

    @Override
    public EntitySenseCache getEntitySenseCache() {
        return entitySenseCache;
    }

    public com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.XenomorphTargetSensors.TargetScan getTargetScan() {
        return targetScan;
    }

    public void setTargetScan(
        com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.XenomorphTargetSensors.TargetScan targetScan
    ) {
        this.targetScan = targetScan;
    }

    public CrawlingManager getCrawlingManager() {
        return crawlingManager;
    }

    /**
     * Times this royal has been refused for being on the surface, so a world with no cover can't make her wander
     * forever (see {@code SpreadZoneCheck}). Not persisted: a reload just makes her search a little longer.
     */
    private int surfaceFoundingAttempts;

    public int getSurfaceFoundingAttempts() {
        return surfaceFoundingAttempts;
    }

    public void recordSurfaceFoundingRefusal() {
        surfaceFoundingAttempts++;
    }

    /** Cleared once she actually founds, so a later relocation starts its own count. */
    public void clearSurfaceFoundingAttempts() {
        surfaceFoundingAttempts = 0;
    }
}
