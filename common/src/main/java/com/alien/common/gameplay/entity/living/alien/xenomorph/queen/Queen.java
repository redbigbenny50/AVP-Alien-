package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer;
import com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.QueenGOAP;
import com.alien.common.gameplay.hive.lifecycle.QueenInhibitionService;
import com.alien.common.gameplay.level.saveddata.QueenSpawnChunkData;
import com.alien.common.gameplay.level.saveddata.StrainLeakData;
import com.alien.common.gameplay.level.saveddata.TrackedQueenRegistry;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.init.item.AlienItems;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public class Queen extends Xenomorph implements GOAPUser<Queen>, EggLayer, com.alien.common.gameplay.entity.CrawlPostureTransitionListener, QueenScreamDefense.ScreamingRoyal, com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal, com.alien.common.gameplay.entity.living.alien.xenomorph.CarvingRoyal {

    @Override
    public int crawlPostureTransitionTicks(boolean enteringCrawl) {
        return enteringCrawl ? QueenAnimationRefs.CRAWL_DROP_TICKS : QueenAnimationRefs.CRAWL_RISE_TICKS;
    }

    /** Facing cone for the bite (~120 degrees); relaxed when she has no arms, since the bite is all she has left. */
    private static final double BITE_FACING_DOT = 0.5; // ~120 degree cone in front

    /**
     * Her bite, mixed in when the target is in front of her. Every other attack needs an arm or the tail, so a queen
     * with no arms is left with the bite (and the head ram) by elimination.
     */
    public static final AttackType BITE = AttackType.builder("queen_bite")
        .requiresHead()
        .activationCondition(Queen::canBite)
        .defaultDurationInTicks(14)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /** The prone bite. Same rules; the posture gate confines it to the ground. */
    public static final AttackType CRAWL_BITE = AttackType.builder("queen_crawl_bite")
        .crawlAttack()
        .requiresHead()
        .activationCondition(Queen::canBite)
        .defaultDurationInTicks(14)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /**
     * Whether her target is in front of her, or the bite is all she has left. No target counts as yes, since the router
     * may score attacks before a target is resolved.
     */
    private static boolean canBite(Xenomorph xenomorph) {
        if (hasNoArms(xenomorph)) {
            return true;
        }

        var target = xenomorph.getTarget();

        if (target == null) {
            return true;
        }

        var toTarget = target.position().subtract(xenomorph.position());
        var flat = new Vec3(toTarget.x, 0.0, toTarget.z);

        if (flat.lengthSqr() < 1.0E-4) {
            return true; // standing on top of her: there is no "behind"
        }

        var look = xenomorph.getLookAngle();
        var facing = new Vec3(look.x, 0.0, look.z).normalize();

        return facing.dot(flat.normalize()) >= BITE_FACING_DOT;
    }

    private static boolean hasNoArms(Xenomorph xenomorph) {
        return MirroredAttackSide.isArmDetached(xenomorph, true)
            && MirroredAttackSide.isArmDetached(xenomorph, false);
    }

    public static final AttackType SWIPE_DOWN = AttackType.builder("queen_swipe_down")
        .requiresAnyArm()
        .defaultDurationInTicks(18)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType BACKHAND = AttackType.builder("queen_backhand")
        .requiresAnyArm()
        .defaultDurationInTicks(15)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /**
     * Her ground attack ({@code crawl_attack}, 0.5 s). Marked {@code crawlAttack()} so the posture gate keeps it to the
     * ground and the crawl preference makes it her only pick while crawling.
     */
    public static final AttackType CRAWL_ATTACK = AttackType.builder("queen_crawl_attack")
        .crawlAttack()
        .requiresAnyArm()
        .defaultDurationInTicks(QueenAnimationRefs.CRAWL_ATTACK_DURATION_TICKS)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /**
     * Head ram cooldown: 120 s, enforced by {@code AttackCooldownTracker} via {@code AttackType.cooldownInTicks}. The
     * ram is an AOE knockback 5x5x3 in front of her (up to 3 blocks out) that also breaks xeno-breakable blocks it
     * hits.
     */
    private static final int HEAD_RAM_COOLDOWN_TICKS = 120 * 20;

    public static final AttackType HEAD_RAM = QueenHeadRamAttack.create(
        "queen_head_ram",
        HEAD_RAM_COOLDOWN_TICKS,
        22
    );

    public static final AttackType TAIL_STRIKE = AttackType.builder("queen_tail_strike")
        .requiresTail()
        .defaultDurationInTicks(20)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    private static final XenomorphConfig CONFIG = XenomorphConfig.builder(XenomorphPathConfig.WIDE_TALL, Queen::getType)
        .attackConfig(
            XenomorphAttackConfig.builder()
                .addRegular(SWIPE_DOWN)
                .addRegular(BACKHAND)
                .addRegular(TAIL_STRIKE)
                .addRegular(HEAD_RAM)
                .addRegular(BITE)
                .addRegular(CRAWL_BITE)
                .addRegular(CRAWL_ATTACK)
                .build()
        )
        .parallelDigCount(4)
        .pushedByFluid(false)
        // A queen ducks too: standing she needs a five-block opening, crawling drops that to two. Her crawl clips are
        // wired
        // in QueenAnimationDispatcher.
        .canCrawl(true)
        .canCrawlAfterLegLoss(true)
        .build();

    /** Must match {@code QueenLifecyclePhaseManager}'s phase tag; its absence in a save marks a pre-lifecycle queen. */
    private static final String LIFECYCLE_PHASE_TAG = "lifecyclePhase";

    private static final String LEGACY_DORMANT_TAG = "legacyDormant";

    private static final String LEGACY_DORMANT_COMPAT_TAG = "LegacyDormant";

    public static AttributeSupplier.Builder createQueenAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 16.0F)
            .add(Attributes.ARMOR_TOUGHNESS, 20.0F)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 1F)
            .add(Attributes.FOLLOW_RANGE, 35F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 1f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 12.5F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.1F);
    }

    private final QueenAnimationDispatcher animationDispatcher;

    private final OvipositorManager ovipositorManager;

    private final QueenIncapacitationManager<Queen> incapacitationManager;

    private final QueenData queenData;

    private final QueenLifecyclePhaseManager lifecyclePhaseManager;

    /**
     * Synced chain count for the client (shackle reveal, chain render); the bind manager keeps it in step each tick.
     */
    public final DataAccessor<Integer> bindChainCount;

    private final QueenBindManager bindManager;

    private final QueenRescueManager rescueManager;

    /** Synced and persisted: whether the inhibitor device is attached. Drives the {@code gInhibitor} bone reveal. */
    public final DataAccessor<Boolean> hasInhibitor;

    public final DataAccessor<Boolean> tracked;

    /** The defensive scream: its cooldown, and one latch per health threshold. See QueenScreamDefense. */
    public final DataAccessor<Integer> screamCooldownTicks;

    public final DataAccessor<Boolean> screamedAtFirstThreshold;

    public final DataAccessor<Boolean> screamedAtSecondThreshold;

    /** Bumped on every scream; the animator edge-detects it so the clip plays exactly once. */
    public final DataAccessor<Integer> screamId;

    /** Synced and persisted: the involuntary, defeat-induced downed state. Drives the incapacitated animations. */
    public final DataAccessor<Boolean> incapacitated;

    /**
     * Synced, transient: true while she is carving her founding chamber. Set server-side by the carve tick; the client
     * QueenAnimator drives the stand-dig animations off its edges.
     */
    public final DataAccessor<Boolean> standDiggingSynced;

    /** Transient: true while clip-digging to her location anchor. Not saved, so a reload never stays noclip. */
    private boolean digging;

    /** Facing captured when she settles on her sack; held so she doesn't turn under the eggsack. */
    private Float containedYRotLock = null;

    /**
     * Legacy-recovery state. A queen saved before the lifecycle system existed loads without a {@code lifecyclePhase}
     * tag; {@link #wasLoadedWithoutLifecycleState()} reports that so {@code LegacyHiveRecovery} can treat her as a
     * legacy queen. She is parked {@link #isLegacyDormant() legacy-dormant} until recovery wakes her via
     * {@link #wakeFromLegacyDormantRecovery()}, which hands her back to the normal lifecycle (LOCATION phase).
     */
    private boolean legacyDormant;

    /** Transient: set at load time when the save carried no lifecycle-phase state (a pre-lifecycle-system queen). */
    private boolean loadedWithoutLifecycleState;

    public Queen(EntityType<? extends Queen> entityType, Level level) {
        super(entityType, level, CONFIG);
        this.animationDispatcher = new QueenAnimationDispatcher(this);
        this.ovipositorManager = new OvipositorManager(this);
        this.incapacitationManager = new QueenIncapacitationManager<>(this);
        this.queenData = new QueenData();
        this.lifecyclePhaseManager = new QueenLifecyclePhaseManager(this);
        this.bindChainCount = new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_BIND_CHAIN_COUNT.get());
        this.bindManager = new QueenBindManager(this);
        this.rescueManager = new QueenRescueManager(this);
        this.hasInhibitor = new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_HAS_INHIBITOR.get());
        this.tracked = new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_IS_TRACKED.get());
        this.incapacitated = new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_IS_INCAPACITATED.get());
        this.screamCooldownTicks = new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_SCREAM_COOLDOWN_TICKS.get());
        this.screamedAtFirstThreshold =
            new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_SCREAMED_AT_FIRST_THRESHOLD.get());
        this.screamedAtSecondThreshold =
            new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_SCREAMED_AT_SECOND_THRESHOLD.get());
        this.screamId = new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_SCREAM_ID.get());
        this.standDiggingSynced = new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_IS_STAND_DIGGING.get());
    }

    @Override
    public Agent.Builder<Queen> blib$applyGOAPAgentProperties(Agent.Builder<Queen> agentBuilder) {
        return QueenGOAP.applyAgentProperties(agentBuilder);
    }

    @Override
    public @Nullable Graph<Queen> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(isOnOvipositor() ? QueenGOAP.OVIPOSITOR_GRAPH : QueenGOAP.GRAPH);
    }

    private boolean isOnOvipositor() {
        return ovipositorManager != null && ovipositorManager.hasOvipositor();
    }

    /** How far from her throne she tolerates being before drifting back. Generous: duty, not a tether. */
    private static final double LEASH_RADIUS_BLOCKS = 24.0;

    private static final double LEASH_RADIUS_SQUARED = LEASH_RADIUS_BLOCKS * LEASH_RADIUS_BLOCKS;

    /** Unhurried: she is going home, not responding to anything. */
    private static final double LEASH_RETURN_SPEED = 0.8;

    /** Checked rarely; a boss ambling home does not need per-tick pathing. */
    private static final int LEASH_CHECK_INTERVAL_TICKS = 40;

    /**
     * An irradiated queen keeps to her chamber (the hive's core chunks) but isn't pinned there. She only drifts home
     * when she has nothing to fight, so a player can't plink at her while a leash drags her away; off her slab she has
     * no hive and roams.
     */
    private void tickIrradiatedChamberLeash() {
        if (level().isClientSide || tickCount % LEASH_CHECK_INTERVAL_TICKS != 0) {
            return;
        }

        if (!com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(this) || getTarget() != null) {
            return;
        }

        var location = com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver.reserveReturnLocation(this);
        if (location == null || !location.isAlive()) {
            return;
        }

        var throne = location.centerPos();
        if (blockPosition().distSqr(throne) <= LEASH_RADIUS_SQUARED) {
            return;
        }

        getNavigation().moveTo(throne.getX() + 0.5, throne.getY(), throne.getZ() + 0.5, LEASH_RETURN_SPEED);
    }

    @Override
    public DataAccessor<Integer> screamCooldownTicks() {
        return screamCooldownTicks;
    }

    @Override
    public DataAccessor<Boolean> screamedAtFirstThreshold() {
        return screamedAtFirstThreshold;
    }

    @Override
    public DataAccessor<Boolean> screamedAtSecondThreshold() {
        return screamedAtSecondThreshold;
    }

    /** Three praetorians come to her defense; the empress calls five. */
    @Override
    public int praetoriansSummoned() {
        return 3;
    }

    @Override
    public void tick() {
        super.tick();

        // Same self-heal as the empress: only the empress ritual's cocoon makes a queen invulnerable, so a queen no
        // longer
        // molting but still flagged (cocoon captured, cancelled or lost across a reload) gets it cleared.
        if (
            !level().isClientSide
                && tickCount % 20 == 0
                && isInvulnerable()
                && !getCocoonManager().shouldRunCocoonAction()
        ) {
            setInvulnerable(false);
        }

        // Profiler laps; free while no session runs.
        var perfLap = com.blib.api.common.perf.v1.BLibPerf.start();
        tickSuspension();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.suspension", perfLap);

        // She can't be dismembered while seated on her eggsack: accumulated limb damage is cleared every tick (the
        // threshold lives inside BLib's limb system, so this is the only lever). She still takes health damage
        // normally.
        // Dismemberable is implemented conditionally, so go through the interface.
        if (
            !level().isClientSide
                && isRidingOvipositor()
                && this instanceof com.blib.api.common.dismemberment.v1.Dismemberable dismemberable
        ) {
            dismemberable.getDismembermentManager().healLimbDamage(Float.MAX_VALUE);
        }

        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.seatedLimbHeal", perfLap);
        // Nothing grows inside the cocoon: the ovipositor manager runs off the entity tick, not the GOAP graph, so a
        // mid-molt royal would grow a sack that pushes her out of her own cage.
        if (!getCocoonManager().shouldRunCocoonAction()) {
            ovipositorManager.tick();
        }
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.ovipositorManager", perfLap);
        queenData.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.data", perfLap);
        lifecyclePhaseManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.lifecycle", perfLap);
        bindManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.bind", perfLap);
        rescueManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.rescue", perfLap);
        incapacitationManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.incapacitation", perfLap);

        // Run the defensive scream (QueenScreamDefense, shared with the empress). Bumping screamId is what the animator
        // watches; she calls three praetorians, the empress five (praetoriansSummoned()).
        if (!level().isClientSide && QueenScreamDefense.tick(this)) {
            screamId.set(screamId.get() + 1);
        }

        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.scream", perfLap);
        tickIrradiatedChamberLeash();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.irradiatedLeash", perfLap);

        // On her sack she holds still and holds her facing, captive or founding: idle look control would twist her
        // against
        // the eggsack, and her clutch zone is laid out from her facing. Captured once, pinned every tick.
        if (isRidingOvipositor()) {
            if (containedYRotLock == null) {
                // Capture the settled facing (yBodyRot, which the eggsack copied at creation) so body and sack match.
                containedYRotLock = yBodyRot;
            }
            setYRot(containedYRotLock);
            yBodyRot = containedYRotLock;
            yHeadRot = containedYRotLock;
        } else if (containedYRotLock != null) {
            containedYRotLock = null;
        }

        // Captivity bookkeeping: starts her release grace the tick she goes from captive to free, and clears old
        // one-chunk
        // inhibitor claims from older saves. See QueenCaptivity.
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.rotationLock", perfLap);
        com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.tick(this);
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.captivity", perfLap);
        // A convoy-delivered daughter is sited and given her queen chamber like any queen on foot.
        com.alien.common.gameplay.hive.lifecycle.DaughterHiveSiting.tick(this);
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.daughterSiting", perfLap);

        if (isTracked() && level() instanceof ServerLevel trackedLevel) {
            TrackedQueenRegistry.getOrCreate(trackedLevel).ifSome(registry -> {
                if (registry.consumePendingDestroy(getUUID())) {
                    // "Destroy tracker" was requested while she was unloaded; clear the tag now.
                    setTracked(false);
                } else if (tickCount % 40 == 0) {
                    registry.updatePosition(
                        getUUID(),
                        blockPosition(),
                        trackedLevel.dimension(),
                        trackedLevel.getGameTime()
                    );
                }
            });
        }

        com.blib.api.common.perf.v1.BLibPerf.lap(this, "queen.trackedRegistry", perfLap);
    }

    @Override
    public void startAttack(AttackType attack, @Nullable LivingEntity target) {
        int attackIdBefore = attackId.get();
        super.startAttack(attack, target);
        // A real attack just began (attackId advanced): give her chains a chance to snap (1-3 chains only).
        if (attackId.get() != attackIdBefore) {
            bindManager.onQueenAttack();
        }
    }

    @Override
    protected boolean canEntityRideAlien(@NotNull Entity passenger) {
        return Objects.equals(passenger.getType(), AlienEntityTypes.OVIPOSITOR.get());
    }

    @Override
    protected void positionRider(@NotNull Entity passenger, @NotNull MoveFunction callback) {
        if (passenger.getType() == AlienEntityTypes.OVIPOSITOR.get()) {
            var relativePos = com.blib.api.common.entity.v1.EntityUtil.getRelativePosition(this, 3, 0.01, 5.25);
            callback.accept(passenger, relativePos.x, relativePos.y, relativePos.z);
            return;
        }

        super.positionRider(passenger, callback);
    }

    @Override
    public @Nullable SpawnGroupData finalizeSpawn(
        @NotNull ServerLevelAccessor serverLevelAccessor,
        @NotNull DifficultyInstance difficulty,
        @NotNull MobSpawnType spawnType,
        @Nullable SpawnGroupData spawnGroupData
    ) {
        if (spawnType == MobSpawnType.NATURAL) {
            applyNaturalSpawnEffects();
        }

        // Player-placed marker for the hibernation rule: finalizeSpawn's auto-join makes a spawn-egged queen look like
        // a
        // dispatched daughter, but transitions never call finalizeSpawn, so spawn type tells them apart.
        if (
            spawnType == MobSpawnType.SPAWN_EGG
                || spawnType == MobSpawnType.COMMAND
                || spawnType == MobSpawnType.BUCKET
                || spawnType == MobSpawnType.DISPENSER
        ) {
            this.playerPlaced = true;
            // Arrival grace: a queen appearing in overlapping hive territory waits 5 minutes before being adopted,
            // founding or
            // digging, but only outside a hive's slab. Set before super, where the spawn auto-join asks for it.
            com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.startArrivalGrace(this);
        }

        return super.finalizeSpawn(serverLevelAccessor, difficulty, spawnType, spawnGroupData);
    }

    /** See finalizeSpawn; persisted so a relog can't turn a placed queen into a "dispatched daughter". */
    private boolean playerPlaced;

    // ---- Fishing-rod pull on a chained-sack captive (see MixinFishingHook_NoRoyalPull) ----

    /** Ticks the seated-captive travel freeze stands aside for a rod's pull. Transient. */
    private int externalPullTicks;

    /** How long one reel-in may carry her before the freeze resumes; long enough for friction to spend it. */
    private static final int EXTERNAL_PULL_WINDOW_TICKS = 10;

    public void allowExternalPull() {
        this.externalPullTicks = EXTERNAL_PULL_WINDOW_TICKS;
    }

    // ---- Daughter hive siting (see DaughterHiveSiting) ----

    /** The daughter location a founder convoy delivered her to, until it is sited. Persisted. */
    private @Nullable String pendingDaughterLocationId;

    /** Siting is settled for this queen this session (done, or not applicable). Transient. */
    private boolean daughterSitingDone;

    /** Earliest game time the next siting search may run, and how many have failed. Transient. */
    private long daughterSitingRetryAt;

    private int daughterSitingFailures;

    public long getDaughterSitingRetryAt() {
        return daughterSitingRetryAt;
    }

    public int getDaughterSitingFailures() {
        return daughterSitingFailures;
    }

    public void recordDaughterSitingFailure(long retryAt) {
        this.daughterSitingRetryAt = retryAt;
        this.daughterSitingFailures++;
    }

    public @Nullable String getPendingDaughterLocationId() {
        return pendingDaughterLocationId;
    }

    public void setPendingDaughterLocationId(@Nullable String id) {
        this.pendingDaughterLocationId = id;
        if (id != null) {
            this.daughterSitingDone = false;
        }
    }

    public boolean isDaughterSitingDone() {
        return daughterSitingDone;
    }

    public void setDaughterSitingDone(boolean value) {
        this.daughterSitingDone = value;
    }

    // ---- Captivity grace (see QueenCaptivity) ----

    /** Game tick her release/arrival grace ends, 0 for none. Persisted so a relog can't skip or restart it. */
    private long captiveGraceUntil;

    /** True for the 30 s kin-rescue grace, which applies inside a slab too; false for the 5-minute grace. Persisted. */
    private boolean captiveGraceIgnoresSlab;

    /**
     * Whether she was captive last tick: the edge that starts the grace. Persisted so a release while unloaded counts.
     */
    private boolean wasCaptive;

    /** Her kin broke a chain since she was last chained. Transient: a reload gives her the longer grace. */
    private boolean freedByKin;

    /** Old-save cleanup already ran this session. Transient: it is cheap and idempotent. */
    private boolean legacyCaptivityChecked;

    public long getCaptiveGraceUntil() {
        return captiveGraceUntil;
    }

    public boolean captiveGraceIgnoresSlab() {
        return captiveGraceIgnoresSlab;
    }

    /** Starts (or replaces) her grace: {@code ticks} from now. */
    public void startCaptiveGrace(int ticks, boolean ignoresSlab) {
        this.captiveGraceUntil = level().getGameTime() + ticks;
        this.captiveGraceIgnoresSlab = ignoresSlab;
    }

    public boolean wasCaptive() {
        return wasCaptive;
    }

    public void setWasCaptive(boolean value) {
        this.wasCaptive = value;
    }

    public void markFreedByKin() {
        this.freedByKin = true;
    }

    public void clearFreedByKin() {
        this.freedByKin = false;
    }

    /** Reads and clears the kin-rescue credit. */
    public boolean consumeFreedByKin() {
        var value = freedByKin;
        freedByKin = false;
        return value;
    }

    public boolean isLegacyCaptivityChecked() {
        return legacyCaptivityChecked;
    }

    public void setLegacyCaptivityChecked(boolean value) {
        this.legacyCaptivityChecked = value;
    }

    public boolean isPlayerPlaced() {
        return playerPlaced;
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        // Queens anchor a hive and may be tracked, so they never despawn.
        return false;
    }

    private void applyNaturalSpawnEffects() {
        var level = level();

        if (level.isClientSide) {
            return;
        }

        // No spawn announcement here: QueenLifecyclePhaseManager.beginWildImmediateFounding broadcasts the first wild
        // queen (with the scream), and later wild queens are discovered, not announced.
        spawnGuards();
        resetQueenSpawnCooldown();

        StrainLeakData.getOrCreate(level)
            .ifSome(strainLeakData -> strainLeakData.add(getVariant(), -1));
    }

    /** Escort for a freshly spawned wild queen; she has a long walk ahead and nothing else to defend her. */
    private static final int SPAWN_ESCORT_SIZE = 4;

    /** Workforce handed to a queen the moment she wakes to found. See {@link #spawnFoundingCrew()}. */
    private static final int FOUNDING_CREW_SIZE = 4;

    private void spawnGuards() {
        spawnDrones(SPAWN_ESCORT_SIZE);
    }

    /**
     * Gives a waking queen a founding crew. The natural-spawn guards have long scattered by the time she founds, and
     * spawn-egged or summoned queens never had any, but every piece after the founding core needs drone diggers.
     */
    public void spawnFoundingCrew() {
        spawnDrones(FOUNDING_CREW_SIZE);
    }

    private void spawnDrones(int count) {
        if (level().isClientSide) {
            return;
        }

        var droneType = Drone.getType(getVariant());

        for (var i = 0; i < count; i++) {
            var drone = droneType.spawn((ServerLevel) level(), blockPosition(), MobSpawnType.NATURAL);

            if (drone != null) {
                drone.setPersistenceRequired();
            }
        }
    }

    private void resetQueenSpawnCooldown() {
        QueenSpawnChunkData.getOrCreate(level())
            .ifSome(QueenSpawnChunkData::resetSpawnCooldown);
    }

    @Override
    public float maxUpStep() {
        return 2.5F;
    }

    @Override
    protected @Nullable SoundEvent getAmbientSound() {
        return AlienSoundEvents.ENTITY_QUEEN_IDLE.get();
    }

    @Override
    protected @NotNull SoundEvent getDeathSound() {
        return AlienSoundEvents.ENTITY_QUEEN_DEATH.get();
    }

    @Override
    protected @NotNull SoundEvent getHurtSound(@NotNull DamageSource damageSource) {
        return AlienSoundEvents.ENTITY_QUEEN_HURT.get();
    }

    @Override
    protected void doPush(@NotNull Entity entity) {
        if (
            !ovipositorManager.hasOvipositor()
                || !entity.getType().is(AlienEntityTypeTags.ALIENS)
        ) {
            super.doPush(entity);
        }
    }

    @Override
    public boolean isPersistenceRequired() {
        return true;
    }

    public QueenAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public OvipositorManager getOvipositorManager() {
        return ovipositorManager;
    }

    public QueenData getQueenData() {
        return queenData;
    }

    public QueenLifecyclePhaseManager getLifecyclePhaseManager() {
        return lifecyclePhaseManager;
    }

    /**
     * Called by {@link QueenLifecyclePhaseManager#load} when the save had no lifecycle-phase tag (a queen from the
     * original AVP mod or avp_alien 0.1.4 and earlier). Transient; cleared by {@link #wakeFromLegacyDormantRecovery()}.
     */
    public void markLoadedWithoutLifecycleState() {
        this.loadedWithoutLifecycleState = true;
    }

    /**
     * True if this queen was loaded from a save that predates the lifecycle system (no lifecycle-phase tag). Used by
     * {@code LegacyHiveRecovery} to find queens to migrate.
     */
    public boolean wasLoadedWithoutLifecycleState() {
        return loadedWithoutLifecycleState;
    }

    /** True while this queen is parked as a legacy-dormant queen awaiting recovery. */
    public boolean isLegacyDormant() {
        return legacyDormant;
    }

    /** Marks (or clears) this queen's legacy-dormant state. Persisted so she stays parked until woken. */
    public void setLegacyDormant(boolean dormant) {
        this.legacyDormant = dormant;
    }

    /**
     * Wakes a legacy-dormant queen: clears the dormant flag and the loaded-without-state marker, then restarts her
     * LOCATION phase. Safe on an already-awake queen.
     */
    public void wakeFromLegacyDormantRecovery() {
        this.legacyDormant = false;
        this.loadedWithoutLifecycleState = false;
        lifecyclePhaseManager.restartLocationPhase();
    }

    public QueenBindManager getBindManager() {
        return bindManager;
    }

    /**
     * Whether she is riding her ovipositor. Safe on the client: the ovipositor is her passenger, and passengers are
     * synced (unlike the server-only OvipositorManager).
     */
    public boolean isRidingOvipositor() {
        return getPassengers()
            .stream()
            .anyMatch(passenger -> Objects.equals(passenger.getType(), AlienEntityTypes.OVIPOSITOR.get()));
    }

    /**
     * Freezes horizontal movement while she rides her eggsack (captive or founding), so she doesn't drift or turn
     * against the sack anchored to her. A fishing rod may still drag a captive for a moment.
     */
    @Override
    public void travel(@NotNull Vec3 vec3) {
        // No movement at all on the sack, captive or founding.
        if (isRidingOvipositor()) {
            // A fishing rod may move a captive on her chained sack: for a few ticks the rod's velocity is left alone
            // instead of
            // being zeroed. She is only dragged, never given movement input.
            if (isInhibited() && externalPullTicks > 0) {
                externalPullTicks--;
                super.travel(Vec3.ZERO);
                return;
            }
            // Freeze horizontal drift only; keep vertical velocity so gravity still settles her.
            var v = getDeltaMovement();
            setDeltaMovement(0.0, v.y, 0.0);

            // Settled on the sack, skip the move step: she can't walk or turn, and vanilla's gravity sweep just lands
            // her where
            // she is (measurable cost per tick). Support is re-checked every tick, since onGround only refreshes in
            // move(), so
            // mining the floor still drops her. Not in fluids, and only with air at her feet.
            if (
                onGround()
                    && v.y <= 0.0
                    && v.y > -0.1
                    && !isInWater()
                    && !isInLava()
                    && level().getBlockState(blockPosition()).isAir()
                    && hasSolidSupportBelow()
            ) {
                return;
            }

            super.travel(Vec3.ZERO);
            return;
        }
        super.travel(vec3);
    }

    /** Whether the block under her centre can hold her up (re-checked while the settled travel skip is in use). */
    private boolean hasSolidSupportBelow() {
        var below = blockPosition().below();

        return level().getBlockState(below).entityCanStandOn(level(), below, this);
    }

    /**
     * A legacy queen who is killed or discarded releases her sleeping hive, which otherwise stays exempt from decay
     * forever (LocationDormancyTask rule 0) with a boss bar stuck at zero. Unloading is not removal and changes
     * nothing.
     */
    @Override
    public void remove(@NotNull net.minecraft.world.entity.Entity.RemovalReason removalReason) {
        if (!level().isClientSide && removalReason.shouldDestroy()) {
            com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.onLegacyQueenGone(this);
        }
        super.remove(removalReason);
    }

    @Override
    public void die(@NotNull DamageSource damageSource) {
        // She is leaving the world - never leave her incapacitation bar stuck on a player's screen.
        incapacitationManager.onRemoved();
        super.die(damageSource);

        if (level() instanceof ServerLevel serverLevel) {
            TrackedQueenRegistry.markLostAndAnnounce(serverLevel, getUUID(), TrackedQueenRegistry.REASON_DECEASED);
        }
    }

    @Override
    public @NotNull InteractionResult mobInteract(@NotNull Player player, @NotNull InteractionHand hand) {
        var stack = player.getItemInHand(hand);

        // Feeding her a royal jelly block: in her own hive she evolves in place, in the open she founds an empress hive
        // first. The item is only consumed if she actually accepts it.
        if (
            !isInhibited()
                && !isIncapacitated()
                && stack.is(com.alien.common.registry.init.item.block.AlienBlockItems.ROYAL_JELLY_BLOCK.get())
        ) {
            // The client answers SUCCESS immediately and predicts the swing (the guard must not require a ServerLevel,
            // or the
            // client never swings). Acceptance needs the server, so a refusal message follows a tick later, as in
            // vanilla.
            if (level().isClientSide()) {
                return InteractionResult.SUCCESS;
            }
            if (!(level() instanceof ServerLevel jellyLevel)) {
                return InteractionResult.PASS;
            }
            // In her own hive she evolves in place; in the open she founds first and then emerges. The lineage decides
            // whether
            // she ends up sovereign (addPretender).
            var evolved = com.alien.common.gameplay.hive.empress.ForcedEmpressFounding
                .evolveInPlace(jellyLevel, this);

            if (!evolved) {
                // She is sent, not founded: the emergence starts when she reaches her anchor
                // (ForcedEmpressFounding.onFounded).
                if (!com.alien.common.gameplay.hive.empress.ForcedEmpressFounding.forceFounding(jellyLevel, this)) {
                    // Say why it was refused; a bare FAIL looks like a dead click.
                    var why = com.alien.common.gameplay.hive.empress.ForcedEmpressFounding.lastRefusal();
                    player.displayClientMessage(
                        net.minecraft.network.chat.Component
                            .literal(why.isEmpty() ? "She will not take it." : "She will not take it - " + why)
                            .withStyle(net.minecraft.ChatFormatting.RED),
                        true
                    );
                    return InteractionResult.FAIL;
                }
            }

            if (!player.getAbilities().instabuild) {
                stack.shrink(1);
            }
            // sidedSuccess(false) returns CONSUME, which doesn't swing the arm; level().isClientSide() gives SUCCESS on
            // the client
            // (swing and predict) and CONSUME on the server. Also tell the player, since she takes several seconds to
            // change.
            player.displayClientMessage(
                net.minecraft.network.chat.Component
                    .literal("She swallows the jelly and begins to change...")
                    .withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE),
                true
            );
            // Server side only from here (the client returned SUCCESS above); CONSUME stops the server running it
            // twice.
            return InteractionResult.CONSUME;
        }

        // Pry the inhibitor off: sneak + right-click an inhibited queen with a sword or axe. Restores her autonomy (her
        // release
        // grace starts once nothing else holds her), drops the inhibitor and costs the tool some durability.
        if (
            isInhibited()
                && player.isShiftKeyDown()
                && (stack.getItem() instanceof SwordItem || stack.getItem() instanceof AxeItem)
        ) {
            if (level() instanceof ServerLevel serverLevel) {
                setInhibited(false);
                QueenInhibitionService.onReleased(serverLevel, this);
                spawnAtLocation(AlienItems.INHIBITOR.get());
                stack.hurtAndBreak(
                    5,
                    player,
                    hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND
                );
            }
            return InteractionResult.sidedSuccess(level().isClientSide);
        }

        return super.mobInteract(player, hand);
    }

    /** Whether the inhibitor device is attached (synced and persisted). */
    public boolean isInhibited() {
        return hasInhibitor.get();
    }

    /** Attaches or removes the inhibitor device. Server-authoritative; syncs and persists automatically. */
    public void setInhibited(boolean inhibited) {
        hasInhibitor.set(inhibited);
    }

    public boolean isTracked() {
        return tracked.get();
    }

    /** Attaches or removes the tracker tag. Server-authoritative; syncs and persists automatically. */
    public void setTracked(boolean value) {
        tracked.set(value);
    }

    /** Whether she is in the involuntary, defeat-induced incapacitated state (synced). */
    public boolean isIncapacitated() {
        return incapacitated.get();
    }

    /** Server-authoritative. Set by {@link QueenIncapacitationManager}; syncs and persists automatically. */
    public void setIncapacitated(boolean value) {
        incapacitated.set(value);
    }

    public QueenIncapacitationManager<Queen> getIncapacitationManager() {
        return incapacitationManager;
    }

    /**
     * Whether the inhibitor may be applied now. Player-placed queens ({@link #isPlayerPlaced()}) can be clamped in any
     * state; everyone else must be helpless: incapacitated, in {@link QueenLifecyclePhase#HIBERNATION}, fully chained,
     * or still growing after her molt.
     */
    public boolean canBeInhibited() {
        return isPlayerPlaced()
            || isIncapacitated()
            || lifecyclePhaseManager.getPhase() == QueenLifecyclePhase.HIBERNATION
            || bindManager.isFullyBound()
            // Still growing counts as helpless: a queen from the burst line is never player-placed and may skip
            // hibernation, so
            // the stretch until her scale tops out is her vulnerable window.
            || !getMoltingManager().hasReachedTargetScale();
    }

    /**
     * Whether she is contained enough to be a captive breeder with a chained eggsack: currently the four-chain full
     * bind.
     */
    public boolean isContained() {
        // The synced chain count mirrors the bind anchors, so this is correct on both sides (the chained-eggsack
        // renderer
        // reads it).
        return bindChainCount.get() >= QueenBindManager.FULLY_BOUND_CHAINS;
    }

    public boolean isDigging() {
        return digging;
    }

    /**
     * A chained queen hangs from her anchors: with four anchors sharing a Y above her, she floats with the top of her
     * hitbox {@link #SUSPENSION_GAP} blocks below them. The eggsack rides her, so it comes along. Reconciled every
     * tick, so breaking an anchor drops her; digging owns gravity and wins.
     */
    private void tickSuspension() {
        if (level().isClientSide || digging) {
            return;
        }

        var anchorY = bindManager.suspensionAnchorY();
        if (anchorY.isEmpty()) {
            if (suspended) {
                suspended = false;
                setNoGravity(false);
            }
            return;
        }

        // Top of her hitbox sits SUSPENSION_GAP below the anchor row; her position is her feet.
        var targetFeetY = anchorY.getAsInt() - SUSPENSION_GAP - getBbHeight();

        if (!suspended) {
            // Let go of any wall first: letting go restores her pre-grab gravity, which would undo the hang if done
            // after.
            com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController.detach(this);
            suspended = true;
            setNoGravity(true);
        }

        setDeltaMovement(getDeltaMovement().multiply(1.0, 0.0, 1.0));
        setPos(getX(), targetFeetY, getZ());
    }

    /** Gap in blocks between the anchor row and the top of her hitbox. */
    private static final int SUSPENSION_GAP = 4;

    /** Whether she is currently hanging. Derived state - see {@link #tickSuspension()} - so it is not persisted. */
    private boolean suspended;

    /**
     * Toggles the location-phase dig. While digging she clips through blocks (noPhysics) and ignores gravity on the way
     * to her anchor; noPhysics also stops suffocation and {@link #isInvulnerableTo} adds fire and lava immunity. Owned
     * by {@code QueenLifecyclePhaseManager}, which reconciles it every tick.
     */
    public void setDigging(boolean digging) {
        // Reconcile the synced flag before the early-out: `digging` is transient but isDiggingSynced persists, so after
        // a
        // reload setDigging(false) would return here and leave her animating a dig forever.
        if (isDiggingSynced.get() != digging) {
            isDiggingSynced.set(digging);
        }

        if (this.digging == digging) {
            return;
        }
        // Off any wall before the dig takes the gravity flag: letting go restores the pre-grab flag, which would drop a
        // digging queen through the ground.
        com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController.detach(this);
        this.digging = digging;
        this.noPhysics = digging;
        setNoGravity(digging);
        isDiggingSynced.set(digging);
    }

    /** A hanging or captive queen never climbs. */
    @Override
    protected boolean isSurfaceClimbBlocked() {
        return suspended
            || digging
            || com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isCaptive(this);
    }

    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        if (digging && source.is(DamageTypeTags.IS_FIRE)) {
            return true;
        }
        // A queen on her way to found digs through rock. Noclip is not saved, and the dig wind-up turns it off for a
        // while, so after a reload (or a fight mid-dig) she can sit inside rock; that must not suffocate her.
        // An irradiated queen's dig is ended where she is (QueenLifecyclePhaseManager.tick), which can be inside rock.
        if (
            source.is(net.minecraft.world.damagesource.DamageTypes.IN_WALL)
                && (lifecyclePhaseManager.getPhase() == QueenLifecyclePhase.LOCATION
                    || com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(this))
        ) {
            return true;
        }
        return super.isInvulnerableTo(source);
    }

    @Override
    public boolean hurt(DamageSource damageSource, float amount) {
        // A host that attacks a queen loses the hive's mercy. First, before anything can absorb the blow.
        com.alien.common.gameplay.entity.living.alien.HostMercy.onRoyalStruck(this, damageSource);

        // A player hit (including projectiles and creative players, not mobs) wakes a legacy-dormant queen the same way
        // the
        // wake command does.
        if (
            !level().isClientSide
                && isLegacyDormant()
                && damageSource.getEntity() instanceof net.minecraft.world.entity.player.Player
        ) {
            com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.awakenLegacyQueen(this);
        }

        // Remember whether a player did this. The disturbance bar samples health and can't tell who caused it, so
        // record it
        // at the hit: a mob wearing her down gets a fight, a player ends her hibernation. Creative and spectator don't
        // count.
        if (
            !level().isClientSide
                && damageSource.getEntity() instanceof net.minecraft.world.entity.player.Player attacker
                && !com.alien.common.util.AlienPredicates.isIgnoredByHive(attacker)
        ) {
            disturbedByPlayer = true;
        }

        // While down, damage drains the incapacitation bar instead of her health; she only dies when it's empty.
        if (!level().isClientSide && isIncapacitated()) {
            // getDirectEntity() is checked too, so a projectile counts as its shooter.
            var downedAttacker = damageSource.getEntity();
            var downedDirect = damageSource.getDirectEntity();
            // Every blow works the bar; ambient mobs simply don't target a downed royal (MixinMob_IgnoreDownedRoyal),
            // so no damage
            // filter is needed here.

            // An operator kill (/kill, the void) ends her instead of grinding the bar.
            if (damageSource.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
                setIncapacitated(false);
                setNoAi(false);
                return finishingHurt(damageSource);
            }
            // Damage she is immune to (a nether queen's fire, another hive's acid, her strain's hazards) never works
            // the bar either, attacker or not: the bar starts one point from death, so one such tick would finish her.
            if (isInvulnerableTo(damageSource)) {
                return false;
            }
            // Other damage with no attacker (fire, lava, falls, poison) is ignored while she is down: her bar starts
            // one point from death, so a single burn tick would skip the finisher and rescue window.
            if (downedAttacker == null && downedDirect == null) {
                return false;
            }
            if (incapacitationManager.onDamageWhileDown(amount)) {
                setIncapacitated(false);
                setNoAi(false);
                // The finisher must end her even if something reduced the blow (bullet armour, another mod's hook): use
                // the /kill
                // damage, which ignores armour and Resistance. The blow made the player her last attacker, so
                // player-kill loot counts.
                var finished = finishingHurt(damageSource);
                if (isAlive() && !isDeadOrDying()) {
                    // The blow above started the hurt cooldown, which would swallow an equal second blow.
                    invulnerableTime = 0;
                    finished |= finishingHurt(damageSources().genericKill());
                }
                return finished;
            }
            return true; // absorbed by the bar
        }

        // A blow that would kill her puts her down instead: decided in actuallyHurt, where the damage is final.
        var wasHurt = super.hurt(damageSource, amount);
        // Put down by this blow: nothing more to do, as before the check moved into actuallyHurt.
        if (wasHurt && !level().isClientSide && !isIncapacitated()) {
            // A hit only pulls her off duty once she is enough health down (see
            // QueenLifecyclePhaseManager.registerDisturbance).
            // Below that she still takes the damage, but the retaliation is cleared so a syringe doesn't end her
            // egg-laying.
            if (getLifecyclePhaseManager().registerDisturbance()) {
                // Roused for real: she abandons the eggsack (it can't exist off a royal) and grows a fresh one later
                // once calm.
                ovipositorManager.abandonOvipositor();
            } else if (isOnDuty()) {
                setLastHurtByMob(null);
                setTarget(null);
            }
        }
        return wasHurt;
    }

    /**
     * Whether she is doing something a light knock shouldn't interrupt: riding her eggsack, or asleep. Once up and
     * walking she retaliates normally.
     */
    private boolean isOnDuty() {
        return isRidingOvipositor() || Boolean.TRUE.equals(isHibernating.get());
    }

    @Override
    public Entity asEntity() {
        return this;
    }

    @Override
    public boolean isEggLayCooldownReady() {
        return queenData.isEggLayCooldownReady();
    }

    @Override
    public void resetEggLayCooldown() {
        queenData.resetEggLayCooldown();
    }

    @Override
    public boolean hasOvipositor() {
        return ovipositorManager.hasOvipositor();
    }

    @Override
    public Vec3 getEggLayingPosition() {
        return ovipositorManager.getEggLayingPosition();
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);
        // A pre-lifecycle save has neither the lifecycle-phase tag nor the legacy-dormant marker; detect that before
        // loading
        // the managers so LegacyHiveRecovery can migrate her. Only a tag read from disk counts: it always carries "id",
        // which a molt's copied tag never does (EntityTransitionUtil strips it); otherwise every queen made by a molt
        // in a converted world would be taken for a legacy queen and put to sleep or deleted.
        this.loadedWithoutLifecycleState =
            compoundTag.contains("id")
                && !compoundTag.contains(LIFECYCLE_PHASE_TAG)
                && !compoundTag.contains(LEGACY_DORMANT_TAG)
                && !compoundTag.contains(LEGACY_DORMANT_COMPAT_TAG);
        this.legacyDormant = compoundTag.getBoolean(LEGACY_DORMANT_TAG)
            || compoundTag.getBoolean(LEGACY_DORMANT_COMPAT_TAG);
        this.playerPlaced = compoundTag.getBoolean("PlayerPlaced");
        this.captiveGraceUntil = compoundTag.getLong("CaptiveGraceUntil");
        this.captiveGraceIgnoresSlab = compoundTag.getBoolean("CaptiveGraceIgnoresSlab");
        this.wasCaptive = compoundTag.getBoolean("WasCaptive");
        this.pendingDaughterLocationId = compoundTag.contains("PendingDaughterLocation")
            ? compoundTag.getString("PendingDaughterLocation")
            : null;
        // Older saves wrote the no-gravity flag of a dig or a hang, which are not saved themselves, so she came back
        // floating; both set it again on their next tick. Saves since then drop that flag themselves (and say so), so a
        // no-gravity set by a command or a structure is kept.
        if (!compoundTag.getBoolean(NO_GRAVITY_CLEAN_TAG)) {
            setNoGravity(false);
        }
        ovipositorManager.load(compoundTag);
        queenData.load(compoundTag);
        lifecyclePhaseManager.load(compoundTag);
        bindManager.load(compoundTag);
        rescueManager.load(compoundTag);
        bindManager.onLoaded(); // marks anchors for checking once their chunks load (see QueenBindManager.onLoaded)
        incapacitationManager.load(compoundTag);
        incapacitationManager.onLoaded(); // a downed queen must not come back with her AI switched on
    }

    /** Marks a save whose NoGravity flag is her own (a dig's or a hang's is never written), so loading can trust it. */
    private static final String NO_GRAVITY_CLEAN_TAG = "NoGravityClean";

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);
        compoundTag.putBoolean("PlayerPlaced", playerPlaced);
        compoundTag.putLong("CaptiveGraceUntil", captiveGraceUntil);
        compoundTag.putBoolean("CaptiveGraceIgnoresSlab", captiveGraceIgnoresSlab);
        compoundTag.putBoolean("WasCaptive", wasCaptive);
        if (pendingDaughterLocationId != null) {
            compoundTag.putString("PendingDaughterLocation", pendingDaughterLocationId);
        }
        compoundTag.putBoolean(LEGACY_DORMANT_TAG, legacyDormant);
        // Digging and hanging turn her gravity off and are not saved; both set it again on their next tick, so a queen
        // saved mid-dig or hanging must not come back floating.
        if (digging || suspended) {
            compoundTag.remove("NoGravity");
        }
        compoundTag.putBoolean(NO_GRAVITY_CLEAN_TAG, true);
        ovipositorManager.save(compoundTag);
        queenData.save(compoundTag);
        lifecyclePhaseManager.save(compoundTag);
        bindManager.save(compoundTag);
        rescueManager.save(compoundTag);
        incapacitationManager.save(compoundTag);
    }

    public static EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.QUEEN, alienVariant);
    }

    /**
     * Whether a player has hurt her since she last settled (see {@link #hurt}). Not persisted: it only matters for the
     * seconds between a hit and the threshold being crossed.
     */
    private boolean disturbedByPlayer;

    public boolean wasDisturbedByPlayer() {
        return disturbedByPlayer;
    }

    public void clearDisturbedByPlayer() {
        disturbedByPlayer = false;
    }

    /** Bridges the shared incapacitation manager to her ovipositor manager, a different type from the empress's. */
    @Override
    public void abandonOvipositorForIncapacitation() {
        getOvipositorManager().abandonOvipositor();
    }

    @Override
    public boolean isStandDigging() {
        return standDiggingSynced.get();
    }

    @Override
    public void setStandDigging(boolean value) {
        standDiggingSynced.set(value);
    }

    /**
     * A restrained queen doesn't carve: any chain stops her, and so does her release grace outside every hive's slab.
     */
    @Override
    public boolean canCarve() {
        return !com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.blocksFrontEnd(this);
    }

    @Override
    public void spawnFoundingCrewForCarve() {
        spawnFoundingCrew();
    }

    @Override
    public net.minecraft.world.entity.Mob asMob() {
        return this;
    }

    /** True while hurt() lands a finishing or /kill blow, so actuallyHurt lets it kill her instead of downing her. */
    private boolean finishing;

    /** Lands a lethal blow that must kill her, never down her again. */
    private boolean finishingHurt(DamageSource damageSource) {
        var wasFinishing = finishing;
        finishing = true;
        try {
            return super.hurt(damageSource, com.alien.common.util.LethalDamage.AMOUNT);
        } finally {
            finishing = wasFinishing;
        }
    }

    /**
     * A blow that would kill her puts her down instead, unless her strain can't be incapacitated or she has been downed
     * too often within the window. Decided here rather than in hurt(), because this is the damage actually dealt: after
     * Alien.hurt's strain fire/cold/radiation multipliers and gun-mod scaling, after immunities, fire resistance and
     * the hurt cooldown, and after other mods' changes. Deciding on the raw amount let a doubled fire tick kill her
     * outright.
     */
    @Override
    protected void actuallyHurt(DamageSource damageSource, float amount) {
        if (
            !finishing
                && !level().isClientSide
                && !isInvulnerableTo(damageSource)
                && wouldKill(damageSource, amount)
                && incapacitationManager.onLethalDamage()
        ) {
            return;
        }
        super.actuallyHurt(damageSource, amount);
    }

    /**
     * The hit after her armour, toughness and Resistance, as vanilla will apply it: a raw number would put her down
     * from a blow her armour cuts to a scratch.
     */
    private boolean wouldKill(DamageSource damageSource, float amount) {
        // Worked out here rather than through vanilla's absorb helpers: those wear armour and, on NeoForge, record
        // reductions in the damage container, so calling them here as well would apply both twice.
        var damage = amount;

        if (!damageSource.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR)) {
            damage = net.minecraft.world.damagesource.CombatRules.getDamageAfterAbsorb(
                this,
                damage,
                damageSource,
                (float) getArmorValue(),
                (float) getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS)
            );
        }

        var resistance = getEffect(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE);

        if (
            resistance != null
                && !damageSource.is(net.minecraft.tags.DamageTypeTags.BYPASSES_EFFECTS)
                && !damageSource.is(net.minecraft.tags.DamageTypeTags.BYPASSES_RESISTANCE)
        ) {
            damage = Math.max(damage * (25 - (resistance.getAmplifier() + 1) * 5) / 25.0F, 0.0F);
        }

        return damage >= getHealth() + getAbsorptionAmount();
    }
}
