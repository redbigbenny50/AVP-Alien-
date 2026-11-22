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

    /** Queen-only in use: true while she is hibernating (front-end Stage 3); drives the client hibernate pose. */
    public final DataAccessor<Boolean> isHibernating;

    /** Queen-only in use: true while she is clip-digging to her anchor; drives the client dig animation. */
    public final DataAccessor<Boolean> isDiggingSynced;

    public final DataAccessor<Integer> cocoonAnimationId;

    protected final CrawlingManager crawlingManager;

    private final CocoonManager cocoonManager;

    private final GrowthManager growthManager;

    private final ResinManager resinManager;

    private final XenomorphData xenomorphData;

    private final EntitySenseCache entitySenseCache;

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

        // ⭐⭐⭐ BLIB'S SWIM STEERING, WHICH NOTHING HAS EVER INSTALLED.
        //
        // ⚠⚠ WaterMoveControl HAS BEEN IN BLIB THE WHOLE TIME and XenomorphPathConfig NAMES IT IN A COMMENT - as
        // something the future aquatic caste would use. Every caste that actually exists was left on vanilla's
        // MoveControl, which does not swim, so the navigator produced perfectly good water paths that nothing could
        // execute. That is the spin, and it is why fixing individual swim ACTIONS never held.
        //
        // ⭐ IT IS AMPHIBIOUS, so this is safe on every caste: it steers by yaw and delta while isUnderWater(), and
        // calls MoveControl.tick() otherwise, which is ordinary land movement unchanged.
        // Nov 10 - config first: the swim steering needs to know whether this is a nether strain, which swims in lava.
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
                var wasRecentlyHurt = getLastHurtByMobTimestamp() > 0
                    && tickCount - getLastHurtByMobTimestamp() < 10;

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
        // AVOID means the navigator will not route through water at all — the BLib equivalent of the enderman's
        // setPathfindingMalus(PathType.WATER, -1.0F). NEUTRAL and PREFER both path as every caste always has.
        var waterConfig = pathConfig.waterAffinity() == XenomorphPathConfig.WaterAffinity.AVOID
            ? PathWaterConfig.DISABLED
            : PathWaterConfig.enabled((int) Math.ceil(pathConfig.entityHeight() * UNDERWATER_HEIGHT_SCALE));
        var evaluatorConfig = TerrainEvaluatorConfig.builder()
            .addTerrain(TerrainType.GROUND, 1.0f)
            .addTerrain(TerrainType.WATER, 1.5f)
            // Nov 10 - [stated] nether strains "should treat lava the same as water": lava is a swim fluid for them,
            // classified and planned exactly like water.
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
            // Nov 9: walls and ceilings, per caste - planned only when climbing is allowed and is the way to the
            // target.
            .withSurfaceConfig(surfaceConfig())
            // Oct 18: dig a blocked step up, so a xeno tunnels a staircase toward a target above it.
            .withStepUpBlockBreaking(true)
            // Nov 12: the large castes are planned straight across fences and fence gates (blib$passesThinBarriers).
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

    // 🚨🚨 CLASSIFY FIRST, THEN CHECK RAZOR WIRE - THE ORDER IS THE WHOLE FIX.
    //
    // ⚠⚠ THIS FROZE DEDICATED SERVERS. hasBlockInPathVolume ran FIRST and scans a 3x3xheight volume - about 27
    // getBlockState calls and 27 tag lookups - for EVERY node. BLib's TerrainCacheSection.populate fills a whole 16^3
    // SECTION (4096 nodes) per call and prePopulateArea fills several per path request, per xenomorph: over 100,000
    // block lookups per section. The watchdog killed a server with a tick over 60,000 seconds. Two crash logs, both
    // stacks identical: BlockStateBase.is -> classifyGroundWaterAvoidingHumanRazorWire -> TerrainCacheSection.populate
    //
    // ⭐ MOST NODES IN A SECTION ARE NOT WALKABLE AT ALL - solid rock, open air - and their razor-wire status is
    // irrelevant because they are already unusable. Classifying first costs a couple of lookups and prunes nearly
    // everything, so the volume scan now runs only on genuine walkable surfaces. Semantics are unchanged: a walkable
    // node containing razor wire still returns null.
    /**
     * One shared classifier per path config, rather than a fresh lambda per entity.
     * <p>
     * 🚨🚨 THE TERRAIN CACHE IS KEYED ON THE CLASSIFIER INSTANCE - see TerrainCacheRegistry.getOrCreate - so a new
     * lambda per xenomorph meant A PRIVATE TERRAIN CACHE PER XENOMORPH. Eighty-seven mobs classified the same sections
     * eighty-seven times over, each populating its own 4096-node sections and holding its own copy in memory, with zero
     * sharing between mobs that classify terrain identically.
     * </p>
     * <p>
     * ⭐ THERE ARE ONLY EIGHT PATH CONFIGS - SMALL_DOOR through HUGE - and they are shared record constants, so every
     * warrior genuinely wants the same answers. Sharing the classifier collapses the caches from one-per-entity to
     * one-per-config: a section any warrior has walked is already classified for every other warrior.
     * </p>
     * <p>
     * ⚠ THE CLASSIFIER MUST STAY PURE for this to be correct - it may read only the level and the position, never the
     * entity. It does: the only other input is pathConfig, which is the key.
     * </p>
     */
    private static final java.util.Map<XenomorphPathConfig, com.blib.api.common.pathfinding.v1.terrain.TerrainClassifier> TERRAIN_CLASSIFIERS =
        new java.util.concurrent.ConcurrentHashMap<>();

    private static com.blib.api.common.pathfinding.v1.terrain.TerrainClassifier terrainClassifierFor(
        XenomorphPathConfig pathConfig,
        boolean swimsInLava
    ) {
        // One classifier per (path config, lava) pair, so each keeps its own shared terrain cache: a nether xenomorph
        // must see lava as swimmable while every other xenomorph of the same size still sees it as impassable.
        return (swimsInLava ? LAVA_TERRAIN_CLASSIFIERS : TERRAIN_CLASSIFIERS).computeIfAbsent(
            pathConfig,
            config -> (reader, pos) -> classifyGroundWaterAvoidingHumanRazorWire(reader, pos, config, swimsInLava)
        );
    }

    private static final java.util.Map<XenomorphPathConfig, com.blib.api.common.pathfinding.v1.terrain.TerrainClassifier> LAVA_TERRAIN_CLASSIFIERS =
        new java.util.concurrent.ConcurrentHashMap<>();

    private static @Nullable TerrainType classifyGroundWaterAvoidingHumanRazorWire(
        LevelReader level,
        BlockPos pos,
        XenomorphPathConfig pathConfig,
        boolean swimsInLava
    ) {
        // !!! LEAVES ARE WALKABLE GROUND TO A XENOMORPH, AND THE ROUTER HAS TO AGREE WITH THE COLLISION.
        // BLib's classifyAsGround requires the FEET block to be non-solid, and leaves report solid - so a canopy
        // classified as impassable and the router steered around whole forests. Making leaves non-colliding without
        // this would let them walk through leaves they still refuse to path into.
        //
        // * SAFE FOR OTHER MOBS. TerrainCacheRegistry.getOrCreate keys its cache on the CLASSIFIER INSTANCE, and this
        // one is xenomorph-only, so nothing else can inherit the answer.
        //
        // ⚠ Standing ON leaves keeps working either way - that path tests the block BELOW, which is unchanged.
        var feet = level.getBlockState(pos);

        // 🚨 RESIN WEBS ARE THE HIVE'S OWN FURNITURE - WALK THROUGH THEM.
        //
        // ⚠⚠ ResinWebBlock.entityInside ALREADY lets aliens pass: it only calls makeStuckInBlock on things NOT in the
        // ALIENS tag. But the block is SOLID, so GROUND_AND_WATER classified the column as impassable and the
        // navigator refused to route through it - and because resin webs are XENOMORPH_IMMUNE she could not break
        // one either. A queen whose route crossed her own hive's webbing was walled in by it.
        //
        // ⚠ REPORTED with a log of the exact loop: "stopped digging at ... avp_alien:resin_web is undiggable", then
        // hibernate, wake, retry, forever. [stated] "resin web should let them walk through it without getting stuck
        // so weird it wasnt letting her pass it."
        //
        // ⭐ Same shape as the leaves rule directly below, and safe for the same reason: TerrainCacheRegistry keys its
        // cache on the CLASSIFIER INSTANCE, and this one is xenomorph-only, so nothing else inherits the answer.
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
     * Whether any block is registered in the razor-wire tag at all.
     * <p>
     * ⚠ Cached per tag-reload rather than per call: BuiltInRegistries tag membership only changes on a datapack reload,
     * and this is consulted on every walkable pathfinding node.
     * </p>
     */
    private static boolean hasAnyRazorWire() {
        var tags = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getTag(AlienBlockTags.HUMAN_RAZOR_WIRE);
        return tags.isPresent() && tags.get().size() > 0;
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

        // ⭐ NO RAZOR WIRE REGISTERED, NO SCAN. Without avp_human the HUMAN_RAZOR_WIRE tag is empty, so the volume
        // scan could never return true - and every server without that mod was paying for it on every walkable node.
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

        for (var x = origin.getX() - radius; x <= origin.getX() + radius; x++) {
            for (var y = origin.getY(); y < origin.getY() + height; y++) {
                for (var z = origin.getZ() - radius; z <= origin.getZ() + radius; z++) {
                    if (level.getBlockState(new BlockPos(x, y, z)).is(blockTag)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    /**
     * ⭐⭐ Oct 2 - A XENOMORPH NEVER DIGS THROUGH ITS OWN HIVE'S WALLS.
     * <p>
     * [stated] "they shouldnt dig through their own hives walls an attack on a rival should be allowed", and "they
     * should use the vents whenever possible". The shared rule below protected vents and webs but not resin, so a drone
     * whose walk was blocked inside its own hive could path straight through a wall - which breach repair then rebuilt,
     * every time. Inside its own hive a blocked xeno now has to go round, or take a duct.
     * </p>
     * <p>
     * ⚠ "Own" means the same LINEAGE, not the same strain - a same-strain rival hive in a war is still a rival, and its
     * walls stay breakable, as do any resin outside every claim. Raid and frenzy breakouts use their own rules and are
     * untouched. The check is per-entity, so each mob carries its own policy instead of the old shared static one.
     * </p>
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
     * Oct 18 - THE PER-STEP DIG LIMIT FITS THE BODY. It was a flat 2 for every caste, and BLib counts every block the
     * body overlaps, so nothing taller than a runner could dig through even a level wall, and a step UP (the body's
     * space at the higher cell plus the headroom it rises through) could never fit. Now: the body's columns times its
     * height plus the headroom row - a drone or warrior 3, a praetorian 5, a crusher 12.
     * <p>
     * ⚠ Capped at {@link #MAX_BLOCKS_PER_STEP} so the 6-tall royals (queen, empress, harbinger) still cannot bulldoze a
     * staircase or a tunnel. ⚠ This also lets tall castes tunnel through LEVEL walls they could not before - the same
     * break rules (hardness, own-hive resin, liquids) still decide every block.
     */
    private static int bodyBreakLimit(XenomorphPathConfig pathConfig) {
        var columns = Math.max(1, pathConfig.entityWidth());
        return Math.min(MAX_BLOCKS_PER_STEP, columns * columns * (Math.max(1, pathConfig.entityHeight()) + 1));
    }

    private static final int MAX_BLOCKS_PER_STEP = 12;

    /**
     * Oct 18 - HOW FAR EACH CASTE LEAPS ACROSS A GAP, for BLib's planned leap. [stated] "Runners furthest (6/9),
     * drone/warrior 4/7, heavy castes 3/5"; the predalien "can jump further than a normal praetorian" so it leaps with
     * the drones; and the boiler never leaps - "they run quickly following sound ... they would either fall or stop at
     * the edge". Standing gap / running gap, in blocks.
     * <p>
     * ⚠ NAMED, NOT DEFAULTED: juveniles (adolescents, chestbursters) are Xenomorphs too, and a new caste should not
     * leap until someone decides it does - so anything not listed gets no leap at all.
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

    // ---------------------------------------------------------------- wall and ceiling climbing (Nov 9)

    /**
     * Nov 9 - the climbing state BLib keeps for this xenomorph while it is on a wall or ceiling, and the synced data
     * behind it. BLib moves the body, holds it, lets it go and reports the landing; this class only says WHEN climbing
     * is allowed ({@link #updateSurfaceClimbPermission}) and HOW each caste climbs ({@link #surfaceConfig}).
     */
    // Nov 10 - defined HERE, by this class, not inside Sync.define: vanilla logs a warning on every start when an
    // entity's synced data is defined from another class.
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
     * Nov 9 - HOW EACH CASTE CLIMBS. [stated] drones, runners and razor claws climb at full speed and may cross
     * ceilings; warriors, spitters, prowlers, predaliens and bursters the same ("most of your choices are good");
     * praetorians, crushers, ravagers, carriers and chrysalises hold walls only, at reduced speed; the queen climbs
     * walls "slower than praetorians, and NEVER ceilings", and the empress and harbinger are "same as queen".
     * Walls-only castes crest an overhanging lip up to 2 deep with the mantle. [stated] "boilers dont climb at all",
     * and juveniles no.
     * <p>
     * ⚠ NAMED, NOT DEFAULTED, like {@link #leapConfig}: a caste added later does not climb until someone decides it
     * does. The path cost per block climbed is the inverse of the climb speed times 1.5, so a slow climber prefers a
     * reasonable walk round and a fast one does not; all let go from up to 15 blocks, the deepest drop with no fall
     * damage.
     * </p>
     * <p>
     * 🚨 Nov 13 - [stated] "Everything seems to work except for the larger caste ceiling climbing. Now this was
     * intentional however the predalien should be the only larger caste that can do it." Read from the code: no caste
     * over two blocks tall could ever get from a wall on to a ceiling (BLib planned its ceiling holds for a body one
     * block thick, and a tall body had no hold between the top of its wall and that row). That was three castes on the
     * list above: the predalien, the razor claw and the spitter. Each now tells BLib how thick it really is lying flat
     * (predalien 1.99 blocks, razor claw 1.49, spitter 1.25) and BLib plans for that. [stated, the same day, asked
     * whether the other two should stay off ceilings] "Yes add spitters and razorclaws" - all three are ceiling castes.
     * No other caste over two blocks tall is.
     * </p>
     */
    public final PathSurfaceConfig surfaceConfig() {
        if (surfaceConfig == null) {
            var factor = surfaceClimbSpeedFactor();

            if (factor <= 0.0) {
                surfaceConfig = PathSurfaceConfig.DISABLED;
            } else if (climbsCeilings()) {
                var ceilings = PathSurfaceConfig.wallsAndCeilings((float) (1.5 / factor), SURFACE_LET_GO_DROP);
                // Lying flat a body is half its height (Alien.CRAWL_HEIGHT_SCALE - the box getDefaultDimensions gives
                // it under a ceiling). BLib assumes "its crawl height", one block; a body thicker than that says so.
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
     * {@return whether this caste may hang from ceilings} Nov 9 - also read by the ceiling ambush.
     * <p>
     * Nov 13 - the list as it was ruled on Nov 9. Of the praetorian-sized castes only the predalien is on it ([stated]
     * "the predalien should be the only larger caste that can do it"); the razor claw and the spitter are on it too
     * ([stated] "Yes add spitters and razorclaws"). See {@link #surfaceConfig} for what made all three work.
     * </p>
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
     * Nov 10 - [tester] climbers would "chill in place" on a wall. With nothing moving it along a route, a xenomorph
     * holds on only while it has a reason to: a ceiling ambush, a swing in progress, or its target close enough to
     * strike. Otherwise three seconds, and it lets go and gets on with it.
     */
    @Override
    public int blib$surfaceHoldLimitTicks() {
        var target = getTarget();
        // Nov 10 - [log] climbs were planned ("CLIMB reached") and then dropped after three seconds of "nothing moving
        // it": the route was being re-planned while it hung there. A route on its way - or a target it still chases -
        // is a reason to hold on.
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
     * 🚨 Nov 12 - THE LARGE CASTES GO STRAIGHT OVER A FENCE. [stated] "Praetorians queens and the larger castes should
     * be able to just go right over the fence shouldnt they? If not then they also should be able to pass through them.
     * NO XENO SHOULD GET STUCK ON A FENCE".
     * <p>
     * Large is by the body, not by a list of names: taller than {@value #STEPS_OVER_FENCES_HEIGHT} blocks (twice a
     * fence's height and a little - a praetorian is 3.98, the royals taller) or wider than one block (a crusher is 1.8
     * and goes through rather than over, which is the other half of what was asked). For these, fences and fence gates
     * have no collision at all (BLib's ThinBarrierPasser), and their routes are planned to match - not walls: the wall
     * block is what a marine base's plastic and concrete "walls" are made of. The castes two blocks tall and one wide -
     * drone, warrior, runner and their like - still climb, vault, and pass a railing at the top of a climb.
     * </p>
     */
    @Override
    public boolean blib$passesThinBarriers() {
        var body = getType().getDimensions();

        // ThinBarrierPasser.live(): only where the game really does give these castes no collision with a fence. If
        // BLib's two mixins did not apply, a large caste is planned for, and behaves, like any other mob at a fence.
        return (body.height() > STEPS_OVER_FENCES_HEIGHT || body.width() > 1.0F)
            && com.blib.api.common.pathfinding.v1.movement.ThinBarrierPasser.live();
    }

    private static final float STEPS_OVER_FENCES_HEIGHT = 2.9F;

    /** Nov 9 - off a wall into a crawl-height opening: start crawling before the box grows back. */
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
     * {@return whether the body is prone: squeeze-crawling, or flat on a wall or ceiling} Nov 9 - [stated] attacks from
     * a wall "use crawl attack", so everything that asks "is it on all fours" for ATTACKS and limb hitbox POSES asks
     * this. The crawl's own state (its shorter hitbox, its speed penalty, its transition clips) still asks
     * {@code getCrawlingManager().isCrawling()} - a climber keeps its full upright box.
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

    /**
     * Nov 9 - the ceiling ambush: some crowded attackers in a corridor take the ceiling. Server side.
     */
    private final com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.CeilingAmbush ceilingAmbush =
        new com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.CeilingAmbush(this);

    /** {@return this xenomorph's ceiling ambush state} */
    public com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.CeilingAmbush getCeilingAmbush() {
        return ceilingAmbush;
    }

    /**
     * {@return whether a melee swing at this target can land} The ordinary reach (body width plus one, centre to
     * centre, with line of sight) - and, Nov 9, striking DOWN from a ceiling: [stated] the ceiling ambushers "strike
     * from above". From a ceiling the reach is measured to the prey's head: within the ordinary reach across, and no
     * more than {@value #OVERHEAD_REACH} blocks from the bottom of the clinging body down to the top of the prey.
     *
     * @param target the target
     */
    public boolean canMeleeReach(LivingEntity target) {
        // ⚠ Nov 11 - holding a wall narrows the collision box to the climbing width (0.6) so the body fits where its
        // route was planned; that must not shorten its arms. Reach is measured from the body's real width, as it is
        // on the ground - a drone on a wall beside its prey reached 1.6 where the same drone standing reached 1.8.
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
     * {@return whether this attack, which is not a crawl attack by type, is drawn with a crawl clip when this caste is
     * prone} Nov 13 - read by AttackType.canUse: holding a wall or ceiling, only crawl attacks and these may be used
     * ([stated] "they should never stand up to attack cooldown or not"). False here; the castes whose animators swap a
     * standing attack for a crawl clip when prone say which (razor claw, chrysalis, crusher, ravager), and the spitter
     * names its spit, which has a clip of its own for a surface.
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
     * Nov 9 - CONTROLLED: climbing is allowed only when it can be the way to something. [stated] "we also want to
     * control it so they aren't climbing on everything for no reason" - so a chase (a live target, or a hive intruder),
     * or getting back into its own hive after falling out of it ("no hive errand crawling unless they fell out of the
     * hive and need to climb back inside"). Even then BLib only plans a climb when walking cannot reach the target, or
     * reaches one above only by a long way round.
     * <p>
     * Cheap per tick: the navigator ignores a repeat of its current setting, and the hive check runs once a second.
     * </p>
     */
    private void updateSurfaceClimbPermission() {
        // ⭐ PERF - every 4 ticks, staggered by entity id so a hive's members do not all check on the same tick; every
        // tick only while actually on a wall, where a change has to land at once.
        if (!isClimbingSurface() && (tickCount + getId()) % CLIMB_PERMISSION_INTERVAL_TICKS != 0) {
            return;
        }

        surfaceClimbCapableNow = blib$canClimbSurfacesNow();

        // ⚠ STILL ON A WALL KEEPS IT ALLOWED. Without that, the moment the reason ended mid-climb - the target died, or
        // the climb home crossed into the hive's claim - the next route was planned walking-only from mid-air, and the
        // only walking route from a wall is to let go. Allowed until it is down, it climbs down properly instead.
        var reason = surfaceClimbCapableNow && (hasLiveChaseTarget() || isClimbingHome() || isClimbingSurface());

        if (reason) {
            climbReasonSeenAt = tickCount;
        }

        // ⚠ HYSTERESIS. Allowing climbing re-plans at once with the failure cooldown cleared, so a target that flickers
        // in and out of view must not flip it every few ticks - each flip would be a fresh search. It turns on the
        // moment there is a reason and off only after two seconds without one (at once if climbing becomes impossible).
        var allowed = surfaceClimbCapableNow
            && (reason || tickCount - climbReasonSeenAt < CLIMB_PERMISSION_HOLD_TICKS);

        pathNavigator.setSurfaceClimbAllowed(allowed);
        hiveIntruderPathNavigator.setSurfaceClimbAllowed(allowed);

        // Nov 10 - /blib debug climbing: tag this mob's searches while a watcher is near, and say why climbing turned
        // on or off. One static read when nobody is watching.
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

    /** Nov 10 - the last climb permission the climb log reported. */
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
     * Nov 10 - NOT SHOVED OFF A WALL BY ITS OWN PACK. Mobs push each other apart, and a xenomorph holding a wall, or
     * hopping over the top of one, is right where its packmates are climbing too - a shove there sends it back down the
     * wall or off the far side of a narrow top. Vanilla already exempts a body on a ladder ({@code onClimbable}); this
     * exempts one on a wall or ceiling, and one mid-hop over the top, the same way.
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
     * ⚠ Bridges the protected regen out to {@code IncapacitatableRoyal}, so the incapacitation bar can be paced by the
     * same rate she would heal at normally. Implemented once here rather than on each royal, since every royal is a
     * Xenomorph and none of them override the meaning.
     */
    public float healthRegenPerSecondForRecovery() {
        return getHealthRegenPerSecond();
    }

    @Override
    protected float getHealthRegenPerSecond() {
        return config.healthRegenPerSecond();
    }

    /**
     * ⭐⭐ HOW FAST THIS XENOMORPH SWINGS. 1.0 is normal; 2.5 means every attack takes 1/2.5 of its authored ticks.
     * <p>
     * ⚠ THE ANIMATION FOLLOWS FOR FREE, and that is why this works at all: every animator computes its clip speed as
     * {@code animation.length() / attackDurationInTicks}, reading the SYNCED duration. Shorten the duration and the
     * clip speeds up to fit it, in lockstep, on every caste, with no per-caste change. Scaling the clip directly
     * instead would have desynced the visible swing from the tick the damage lands on.
     * </p>
     * <p>
     * ⚠ Applies to attacks whose executor honours it - see
     * {@link AttackExecutor#totalDurationInTicks(Xenomorph, AttackType)}. Default is 1.0, so nothing changes for any
     * caste that does not override this.
     * </p>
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

    public void runDigAnimation() {
        runAttackAnimations();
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
        return cocoonManager.shouldRunCocoonAction() ? (Graph<T>) CocoonGOAP.GRAPH : defaultGraph;
    }

    public void beginAttack(int durationInTicks) {
        attackDurationInTicks.set(durationInTicks);
        attackId.set(attackId.get() + 1);
        attackStartedAtGameTime.set((int) level().getGameTime());
    }

    /**
     * Transition the visible/synced attack-type without spinning up a new executor. Used by executors that want to swap
     * animations mid-flight (e.g. windup → active cleave).
     */
    public void transitionAttack(AttackType newAttackType, int newDurationInTicks) {
        attackType.set(newAttackType);
        beginAttack(newDurationInTicks);
    }

    // ---- RULE-3 CRAWL RETREAT ------------------------------------------------------------------------------------
    // [stated] "if a xeno morph is crawling and it loses its arms and so cant do basic attacks it will try to
    // escape back to the hive. This can be trying to use a surface vent if one is close by or moving to an
    // unloaded chunk. if it can get there and unload it will rejoin the reserves. if the reserves are full it will
    // join the host born bank as a bonus." And on the bite: "when both arms are lost its merely used defensively
    // if it gets attacked or an enemy gets too close. its priority is escaping not killing a target."
    //
    // The two escape routes map onto machinery that already exists: reaching a vent inside the hive footprint is
    // BroodBankTask's marked-returner absorb (the crew-disband walk), and getting far enough away that the chunk
    // unloads is HiveIdentityReserveUnloadHandler - both now carry the reserves-full -> brood-bonus fallback. This
    // driver only supplies the missing middle: the mark, the defensive-only targeting, and the steering.

    /** Enemy inside this range keeps (or justifies) a target while retreating - "an enemy gets too close". */
    private static final double RETREAT_DEFENSE_RANGE_SQUARED = 6.0 * 6.0;

    /** How long a hit keeps its attacker as a valid defensive target - "if it gets attacked". */
    private static final int RETREAT_RETALIATION_TICKS = 100;

    /** A vent within this range counts as "close by" and is walked to; beyond it, the xeno flees toward unload. */
    private static final double RETREAT_VENT_RANGE_SQUARED = 64.0 * 64.0;

    /** Whether the CURRENT reserve-return mark was set by the retreat rule (transient - re-derived after load). */
    private boolean crawlRetreatMarked;

    private long lastRetreatSteerTick;

    private void tickCrawlRetreat() {
        var retreating = getCrawlingManager().isCrawling()
            && !XenomorphAttackLimbRequirement.ANY_ARM.isSatisfiedBy(this)
            && !getType().is(AlienEntityTypeTags.QUEENS)
            && convoyMembership() == null
            && !hasCustomName();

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

        // DEFENSIVE-ONLY TARGETING. A target is kept only while it is genuinely a threat: it hit us recently, or
        // it is within arm's - well, bite's - reach. Anything further is dropped, which is what turns the crawl
        // bite (still usable, requiresHead) into a defensive tool: the normal attack machinery fires it against
        // whatever qualifies here, and the crawl-preference selection already excludes the arm attacks the limbs
        // can no longer satisfy. With no qualifying threat the target is null and the legs do the talking.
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

        // ESCAPE STEERING, re-issued once a second so the GOAP brain's idle wandering cannot unpick it. A vent
        // close by is walked to (BroodBankTask absorbs marked returners at vents inside the footprint); otherwise
        // it moves away from the nearest player, which is exactly the direction chunks unload in - and the unload
        // handler banks it the moment they do.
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

        // Creative and spectator are not something to run from - a retreating xenomorph should behave as though
        // the chamber is empty when the only person in it cannot be touched.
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
        // No player within 128 blocks: stand still and let the chunk unload around it - that IS the escape.
    }

    @Override
    public void tick() {
        super.tick();

        // Oct 5 - profiler v3 laps; free while no session runs.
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
            // Oct 31 - a xeno outside every hive claim that is stranded on a ledge or wedged in a block is moved the
            // few
            // blocks it could not manage. Hive members inside a claim are handled by the hive's own sweep.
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

        if (!level().isClientSide && activeAttack != null && !canUseAttack(activeAttack)) {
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

        // Nothing lost and nothing applied: leave the attribute map alone entirely. Previously this removed the
        // modifier unconditionally EVERY TICK on EVERY xenomorph before checking whether it was needed - an attribute
        // mutation and a recalculation each time, for the overwhelmingly common case of an alien with all its limbs.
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
        // THROTTLED. This walked the whole hitbox volume every tick on every xenomorph - roughly 24,000 block reads
        // a second across 100 drones, 90,000 if they are queens - almost always to discover there is no cobweb.
        //
        // Only the interval, not a "am I webbed" precondition: vanilla exposes no such check (it keeps the stuck-speed
        // multiplier private and clears it every tick), and inventing one would mean tracking state that already
        // exists somewhere less reliable. A cobweb slows an entity for far longer than half a second, so checking ten
        // times less often loses nothing a player would notice and costs a tenth as much.
        if (tickCount % COBWEB_SWEEP_INTERVAL_TICKS != 0) {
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

    private void escapeHumanRazorWire() {
        // 🚨 UNTHROTTLED, ON EVERY XENOMORPH, EVERY TICK - AND averageIntersectingBlockCenter IS A TRIPLE-NESTED BLOCK
        // SCAN over the entity's bounding box. That is roughly 8-27 getBlockState calls plus a tag test each, twenty
        // times a second, per xenomorph, hunting for a block that most worlds do not contain at all.
        //
        // ⭐ The same short-circuit the pathfinding classifier uses: if nothing is registered in the tag, the scan can
        // never find anything, so do not run it. Costs one cached registry lookup instead of a volume scan.
        if (!hasAnyRazorWire()) {
            return;
        }

        var center = averageIntersectingBlockCenter(AlienBlockTags.HUMAN_RAZOR_WIRE);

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

    /** The hardness ceiling an ordinary dig respects - kept identical to {@code DigToTargetGoal.DESTROY_TIME_LIMIT}. */
    private static final float SHOULDER_BREAK_DESTROY_TIME_LIMIT = 6.0F;

    /**
     * Progress per pass while WALKING - [stated] "the walking should break them at the same rate as deliberately
     * digging". Kept identical to {@code DigToTargetGoal.BREAKING_SPEED}, so simply walking into something is already
     * as effective as setting out to dig it.
     */
    private static final float SHOULDER_BREAK_BASE_SPEED = 50.0F;

    /** [stated] "running would be 4x that value" - so a charging queen goes through walls at four times a dig. */
    private static final float SHOULDER_BREAK_RUN_MULTIPLIER = 4.0F;

    /** How far above its own walk pace a caste counts as running. */
    private static final double SHOULDER_BREAK_RUN_FACTOR = 1.15;

    /** Below this the caste fits through the openings that trap the big ones, so it has no business smashing them. */
    private static final float SHOULDER_BREAK_MIN_HEIGHT = 3.0F;

    /** Half a second. Often enough to keep moving, rare enough not to scan every tick. */
    // #########################
    // ## SHORT-WALL JUMPING ##
    // #########################

    /**
     * ⭐ THE WALL-JUMP DIAL. The tallest wall a drone or warrior will hop rather than be stopped by.
     * <p>
     * [stated] "we might want to let the drones and warriors jump up 3 block tall walls" and, on why 3 is modest,
     * [stated] "we plan to add crawling up walls and ceilings later this is just a prelude to that eventually aliens
     * could scale even a 7 block wall or more so a jump over 3 isnt too crazy."
     * </p>
     * <p>
     * ⚠ THIS IS NOT {@code maxUpStep} AND MUST NOT BECOME IT. Every alien steps 1.5, and BOTH rush attacks are pinned
     * to that figure - the Crusher's {@code MAX_TERRAIN_STEP_UP} (1.5) and the Chrysalis's {@code ROLL_WALL_HEIGHT}
     * (2.0) draw their terrain-vs-wall line from it. Raising the step to 3 would make the Crusher read a 3-block wall
     * as walkable terrain and never charge-stun, and would leave the roll's wall line BELOW its own step height. A jump
     * is a velocity impulse and touches neither.
     * </p>
     */
    private static final int WALL_JUMP_MAX_HEIGHT = 3;

    /**
     * Upward impulse, tuned to clear {@link #WALL_JUMP_MAX_HEIGHT} with a little margin.
     * <p>
     * Vanilla's 0.42 clears about 1.25 blocks, and apex height goes with the SQUARE of the impulse, so clearing ~3.5
     * needs roughly 0.42 * sqrt(3.5 / 1.25). Raise this if they clip the lip of a 3-block wall.
     * </p>
     */
    private static final double WALL_JUMP_IMPULSE = 0.72;

    /** A nudge forward so they clear the lip and land ON the wall instead of sliding back down its face. */
    private static final double WALL_JUMP_FORWARD_BOOST = 0.28;

    private static final int WALL_JUMP_INTERVAL_TICKS = 10;

    private static final int SHOULDER_BREAK_INTERVAL_TICKS = 10;

    /** Roughly 0.05 blocks a tick - enough to tell walking from standing still and being shoved. */
    private static final double SHOULDER_BREAK_MIN_SPEED_SQUARED = 0.0025;

    /** A little past the hitbox, so it clears the way ahead rather than only what it is already inside. */
    private static final double SHOULDER_BREAK_REACH = 0.25;

    /**
     * The big castes shoulder their way through low openings instead of standing in them looking foolish.
     * <h2>Why the top half only</h2> [stated] "have it so the top half of the hitbox breaks any blocks the alien is
     * normally able to break. That means that if its a wall the lower part 'legs' stops it from just plowing through it
     * and making an uneeded tunnel."
     * <p>
     * So a 3-block arch, a low doorway or a stray floating block gets smashed as a harbinger comes through, while a
     * solid wall still stops it - its legs meet the bottom half, which this never touches. A big xenomorph clears the
     * ceiling, it does not bore a corridor.
     * <h2>Who</h2> By HEIGHT, not by a list of castes, because the problem IS height. At 3.98 that is the queen,
     * empress, harbinger, praetorian, predalien and carrier - [stated] "yeah for them too" - and any tall caste added
     * later gets it for free. Ravagers, razor claws and chrysalises sit at 2.98 and fit through the gaps that trap the
     * big ones, so they are naturally below the line. The ovipositor is excluded structurally: it extends Mob, not
     * Xenomorph, and never pathfinds anyway.
     * <h2>How fast</h2> PROGRESSIVE, not instant: blocks take damage through the same break-progress manager an
     * ordinary dig uses, so a wall visibly cracks apart as something large leans into it. WALKING already matches the
     * full dig rate, and RUNNING is four times that - a harbinger in pursuit does not slow down for architecture at
     * all.
     * <h2>When</h2> [stated] "any walking running or similar animation" - not only while chasing. A queen stuck on a
     * stray block while merely walking looks just as silly. Gated on actually MOVING, so a stationary one never chews
     * at its own architecture, and on {@code mobGriefing} - [stated] "if mobgriefing is off then i think we should
     * respect their choice", which is also what every other breaking behaviour here does.
     * <h2>What it may break</h2> [stated] "this method should also apply to the blocks they can walk and break too, so
     * the behavior is the same whether they use an attack to break a block or just walk/run through it."
     * <p>
     * So this mirrors {@code DigToTargetGoal}'s rule EXACTLY - the one an ordinary dig uses - rather than either of the
     * two special sets beside it. FRENZY_BREAKABLE is a RAID power and lets them through more than they normally
     * manage; the containment rule is looser still, permitting anything with a collision shape so a captive can get out
     * of a box. Walking through a doorway should be neither. A block a xenomorph could have chewed through is a block
     * it can shoulder aside, and nothing more.
     */
    /**
     * Hops a short wall that is between this xenomorph and its target.
     * <p>
     * A REACTION, NOT PATHFINDING. Aliens use the vanilla {@code WalkNodeEvaluator}, which only ever considers a
     * one-block rise plus step height, so it will never PLAN a route over a wall however capable the mob is. Teaching
     * it to would mean a custom node evaluator in the hottest code in the game. Instead this waits until they are
     * actually stopped by something and answers it - which is the visible case anyway.
     * </p>
     * <p>
     * ⚠ DRONES AND WARRIORS ONLY, and that is the point: {@code shoulderThroughObstructions} needs a body at least
     * {@code SHOULDER_BREAK_MIN_HEIGHT} (3.0) tall, and both of these are 1.98 - so they CANNOT break a wall at all.
     * Today a waist-high ledge stops them dead. Praetorians and up already answer walls by demolishing them and are
     * deliberately left alone.
     * </p>
     * <p>
     * TARGET-GATED [stated], so an idle hive does not hop about: they only jump when something is on the other side.
     * </p>
     */
    private void jumpShortWallTowardTarget() {
        if (tickCount % WALL_JUMP_INTERVAL_TICKS != 0 || !onGround() || Boolean.TRUE.equals(isCrawling.get())) {
            return;
        }

        var target = getTarget();
        if (target == null || !target.isAlive()) {
            return;
        }

        // Nov 9 - [stated] the jump stays only as the fallback when climbing is off or the caste cannot climb: a caste
        // that climbs now goes UP the wall on a planned route instead of hopping it.
        if (surfaceClimbCapableNow) {
            return;
        }

        // Only castes that cannot shoulder through. Anything tall enough to break a wall should break it.
        if (getBbHeight() >= SHOULDER_BREAK_MIN_HEIGHT) {
            return;
        }

        // Actually stopped by something, rather than merely near it - horizontalCollision is vanilla's own report
        // that this tick's movement was clipped.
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

        // Nothing there (the collision was something else), or too tall to clear - a 4-block wall is a job for a
        // caste that can demolish it.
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

        // [stated] "walking should break it at normal speed and running breaks it at 4x speed. that way running
        // breaks the blocks faster while just walking carves it slower if at all."
        //
        // "Running" is measured against the caste's OWN walk speed rather than a flat number, so a queen and a
        // predalien each get judged by their own gait instead of one threshold suiting neither.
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
     * The SAME test an ordinary dig applies, so attacking a block and walking through it agree.
     * <p>
     * No block entities, nothing unbreakable, nothing tagged immune, and nothing harder than the dig limit - obsidian
     * at 50 and iron at 5 are both well clear of a xenomorph's ordinary reach, and stay that way whether it swings at
     * them or walks into them.
     */
    private boolean canShoulderAside(BlockPos pos) {
        var state = level().getBlockState(pos);

        return !state.isAir()
            && !state.hasBlockEntity()
            && state.getDestroySpeed(level(), pos) != -1.0F
            && state.getBlock().defaultDestroyTime() < SHOULDER_BREAK_DESTROY_TIME_LIMIT
            && !state.is(AlienBlockTags.XENOMORPH_IMMUNE)
            // RESIN IS THEIR OWN HOUSE. [stated] "exclude resin for now, since the hive clears any obstructions in
            // the hallways and chambers anyway as part of maintenance." Resin sits well under the hardness ceiling,
            // so without this a queen jogging down her own corridor would strip the ceiling off it - and the hive
            // would then rebuild exactly what she just removed.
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
        // \u2b50 Oct 3 - [stated] "they should break the inhibitor if they reach her." No chains and no cage left: if
        // she
        // still wears the inhibitor and this raider has reached her, it comes off.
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

        // \u2b50 Oct 3 - [stated] "the rescueers would be trying to break the chain not the anchors ... without it
        // actually
        // breaking the anchor so it can still be used for another attempt." A rescue raider strikes the CHAIN once a
        // second - the same cadence and roll as a kin rescuer (this method runs every 10 ticks, so every other call).
        // Striking every call doubled the chain-hit sounds for a whole raid crowding one anchor. The anchor block is
        // never damaged.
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

        // ⭐ Oct 2 - NEAREST FIRST, AND AT MOST RAID_EGG_PATH_PROBES PATH SEARCHES. Every egg in 24 blocks used to get
        // its
        // own full path search every 10 ticks, per frenzied raider - dozens of searches a second in a raid on a full
        // nursery. Sorted, the first egg that qualifies IS the nearest, so the answer is unchanged.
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
        // Oct 2: the no-progress timer above already catches a raider that cannot close in; the path re-check only
        // needs to run now and then, not on every 10-tick pass.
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

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    var pos = new BlockPos(x, y, z);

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
     * Propulsion applied per tick while in water. See the arithmetic in {@link #travel(Vec3)}.
     * <p>
     * ⚠ CHANGE THIS AND {@link #SWIM_DRAG} TOGETHER - terminal speed is a*d/(1-d), so the two only mean anything as a
     * pair. Raising acceleration alone makes them accelerate faster to the same speed.
     * </p>
     */
    private static final float SWIM_ACCELERATION = 0.025F;

    /** Water drag. Unchanged from the original 0.9; it is the acceleration that was wrong. */
    private static final double SWIM_DRAG = 0.9;

    @Override
    public void travel(@NotNull Vec3 vec3) {
        if (cocoonManager.isLocked()) {
            setDeltaMovement(Vec3.ZERO);
            return;
        }

        // 🚨🚨🚨 THIS IS THE WATER BUG, AND IT HAS BEEN HERE THE WHOLE TIME.
        //
        // ⚠⚠ TWO FAULTS IN THREE LINES, AND EVERY PREVIOUS "WATER FIX" PATCHED A SWIM *ACTION* INSTEAD.
        //
        // 1. `isUnderWater()` MEANS EYES SUBMERGED. A xenomorph swimming at the SURFACE - which is what players
        // actually see and photograph - never entered this branch at all. It fell through to super.travel, i.e.
        // vanilla's land-mob-in-water handling, which propels at 0.02 and goes nowhere.
        //
        // 2. THE PROPULSION WAS 0.01, HALF of vanilla's already-negligible figure. With the 0.9 drag below, terminal
        // speed works out at 0.09 blocks/tick - about 1.8 blocks a second, against a player's 4.3 walking. The
        // navigator steers, the body turns to follow, and almost nothing translates. That is the spin, and it is
        // also the alien "stuck on a one block ridge" at the water's edge: it could not build enough speed to
        // climb out.
        //
        // ⭐ isInWater() covers surface and submerged alike. SWIM_ACCELERATION is set from the arithmetic rather than
        // by feel: with drag d, terminal speed is roughly a*d/(1-d), so a = 0.025 gives ~0.225 blocks/tick ≈ 4.5
        // blocks/sec - a shade quicker than walking, which is what a creature built for hunting through water should
        // manage, and slow enough that it still reads as swimming.
        // ⚠ isInWater(), NOT isUnderWater(). The original tested eyes-submerged, so a xenomorph swimming at the
        // SURFACE - what players actually see - fell through to vanilla's land-mob-in-water handling and crawled.
        // WaterMoveControl above does the steering; this only has to not fight it.
        // Nov 10 - and in lava for a nether strain, which treats it exactly like water instead of sinking.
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
        // 🚨 Nov 10 - THE CLIMBING BOX WAS NEVER APPLIED TO A XENOMORPH. This override did not call Alien's, and
        // Alien's
        // is where the climbing box lives: narrow (0.6) on a wall, flat under a ceiling. So BLib planned every climbing
        // cell for a 0.6-wide body while a drone climbed with its full 0.8 - routes over lips, past slabs and onto a
        // pillar top that the real box could not follow ([tester] stuck under slabs, and drones holding 45 ticks at a
        // time one step below the top of a pillar, re-planning the same 5-step route every two seconds). Holding a wall
        // or ceiling, the box is now Alien's.
        // ⚠ Null while the entity is still being constructed (fields initialise after the superclass constructors).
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

        // Nov 7 - Cameron is never a target, so he does not even get hissed at (CameronsFolly).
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
     * Oct 7 - the tick this xenomorph last rallied its kin. /blib perf showed the rally costing runners 49 us, the
     * queen 62 us and praetorians 33 us per tick under steady gunfire: every new hit re-scanned every nearby xenomorph
     * with a line-of-sight raycast each. A rally at most every {@link #RALLY_INTERVAL_TICKS} ticks answers the same:
     * the hits in between are left pending (their timestamp not consumed), so the next rally still happens.
     */
    private int lastRallyTick = Integer.MIN_VALUE / 2;

    private static final int RALLY_INTERVAL_TICKS = 10;

    private void tryAlertNearbyXenomorphs() {
        var attacker = getLastHurtByMob();
        var hurtTimestamp = getLastHurtByMobTimestamp();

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
                    // Only rally OWN-STRAIN xenomorphs: strains are always hostile to one another, so a rival
                    // strain never answers this one's distress - if anything it is glad someone else is doing
                    // the hurting.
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
     * ⭐⭐ EGGS ARE NO LONGER SHOVED. [stated] "eggs seem to get pushed inside the queens hitbox and they cant get to
     * it."
     * <p>
     * An ovomorph is furniture, not traffic: it is placed deliberately, on a chosen cell, and nothing downstream
     * expects it to move afterwards. The QUEEN is the worst offender because she is 2.6 blocks wide and shuffles
     * constantly while laying - every nudge walks a nearby egg further under her, and once it is inside her bounding
     * box no hauler can path to it. Facehuggers, chestbursters and adolescents were already exempt for the same reason;
     * the egg was simply missed.
     * </p>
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

    public CrawlingManager getCrawlingManager() {
        return crawlingManager;
    }

    /**
     * ⭐⭐ HOW MANY TIMES THIS ROYAL HAS BEEN REFUSED FOR BEING ON THE SURFACE.
     * <p>
     * ⚠ Counted so a world with no cover anywhere cannot make her wander forever - see {@code SpreadZoneCheck}. A live
     * superflat log showed her refused, re-anchored and re-slept in a loop, drifting further from spawn every pass,
     * because there was no rock overhead ANYWHERE to find.
     * </p>
     * <p>
     * ⚠ NOT PERSISTED, deliberately. It is a within-attempt patience counter, not a fact about her - and if a reload
     * resets it she simply searches a little longer, which fails toward the ORIGINAL behaviour rather than toward a
     * surface hive somebody did not ask for.
     * </p>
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
