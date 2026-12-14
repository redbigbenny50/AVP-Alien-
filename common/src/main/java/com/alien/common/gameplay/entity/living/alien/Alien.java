package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.xenomorph.RoyalCandidateProgress;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone;
import com.alien.common.gameplay.entity.living.alien.xenomorph.runner.Runner;
import com.alien.common.gameplay.hive.bootstrap.RoyalBootstrapLeakRecorder;
import com.alien.common.gameplay.hive.convoy.ConvoyId;
import com.alien.common.gameplay.hive.convoy.ConvoyMemberTracker;
import com.alien.common.gameplay.hive.convoy.ConvoyMembership;
import com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil;
import com.alien.common.gameplay.level.saveddata.StrainLeakData;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.tag.AlienDamageTypesTags;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.registry.tag.AlienMobEffectTags;
import com.alien.common.util.AcidBleedUtil;
import com.alien.common.util.AlienIrradiationUtil;
import com.alien.common.util.AlienPredicates;
import com.alien.common.util.AlienTransitionUtil;
import com.alien.compatibility.avp_human.AVPHuman;
import com.alien.compatibility.avp_human.GeneManagerProxy;
import com.alien.compatibility.avp_predator.AVPPredator;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.data_sync.v1.model.DataUser;
import com.blib.api.common.dismemberment.v1.Dismemberable;
import com.blib.api.common.dismemberment.v1.LimbCategories;
import com.blib.api.common.dismemberment.v1.LimbDefinitionRegistry;
import com.blib.api.common.dismemberment.v1.LimbDismemberer;
import com.blib.api.common.entity.v1.MovementAnalyzer;
import com.blib.mod.common.registry.init.BLibDataSyncKeys;
import com.human.common.gameplay.gene.Genes;
import com.human.common.registry.key.HumanBiomeKeys;
import com.just.core.functional.option.Option;
import com.predator.common.registry.init.PredatorEntityTypes;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.SpawnGroupData;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.entity.vehicle.Minecart;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.pathfinder.PathType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Predicate;

public abstract class Alien extends Monster implements DataUser {

    /** Chance, per fallout roll (every 60 ticks), that an alien standing in the nuked biome is irradiated. */
    private static final int IRRADIATION_CHANCE_PERCENT = 10;

    private static final String NBT_HOST_TYPE = "hostType";

    private static final String NBT_CONVOY_MEMBERSHIP = "HiveConvoyMembership";

    private static final String NBT_RAID_MEMBERSHIP = "HiveRaidMembership";

    private static final String NBT_LEGACY_CONVOY_MEMBERSHIP = "Hive2ConvoyMembership";

    private static final String NBT_LEGACY_RAID_MEMBERSHIP = "Hive2RaidMembership";

    // Idle pathing uses 0.5x speed and pursuit uses 1.1x; 0.8x splits the two for animation.
    private static final double RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER = 0.8D;

    /**
     * Run-clip threshold for castes whose walk and run clips are paced to real speed (XenomorphPlantedLimbs.pace):
     * drone, warrior, runner, prowler, burster, spitter, boiler, praetorian. Lower than the default so feet don't slide
     * on the walk clip at travel speed. Animation only; changes no movement speed.
     */
    protected static final double PACED_RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER = 0.45D;

    /**
     * Run-gait hysteresis: enter at the full threshold, drop back only below this fraction of it, so speed jitter near
     * the threshold doesn't keep restarting the gait clips.
     */
    private static final double RUN_ANIMATION_EXIT_THRESHOLD_FACTOR = 0.7D;

    public final DataAccessor<Boolean> hasTarget;

    public final DataAccessor<Boolean> isPoisoned;

    public final DataAccessor<Boolean> isWithered;

    /** See {@link #getRescueChannelProgress()}. */
    public final DataAccessor<Float> rescueChannelProgress;

    /** Born of an irradiated host - see {@code AlienDataSyncKeys.ALIEN_IS_BOILER_DESTINED}. */
    public final DataAccessor<Boolean> isBoilerDestined;

    /** The host blood it was born covered in, and how long it has left. See setBirthBlood. */
    public final DataAccessor<Integer> birthBlood;

    public final DataAccessor<Integer> birthBloodTicks;

    /** Birth blood dries and fades over two minutes. */
    public static final int BIRTH_BLOOD_TICKS = 2 * 60 * 20;

    /** Asleep in a resonator's field. See Resonance. */
    public final DataAccessor<Boolean> resonanceAsleep;

    /**
     * When the current unbroken resonator exposure began, and the last pulse that reached it (game time; not saved).
     */
    private long resonanceExposureStart;

    private long resonanceLastPulse;

    /** Client: 0..SLEEP_TILT_TICKS, how far it has rolled onto its side. */
    private int resonanceTiltTicks;

    public static final int SLEEP_TILT_TICKS = 20;

    private static final String NBT_RESONANCE_SLEPT = "ResonanceSlept";

    public final DataAccessor<Float> moltAlpha;

    public final DataAccessor<Boolean> isMovingHorizontally;

    /**
     * How long the movement flag is held after the last tick that covered ground, so one-tick stalls don't flip the
     * walk/idle animation. Animation only, apart from steadying the spitter's posture choice.
     */
    private static final int MOVEMENT_ANIMATION_GRACE_TICKS = 4;

    private int ticksSinceHorizontalMovement = MOVEMENT_ANIMATION_GRACE_TICKS;

    /** The nether-affliction state the pathfinding maluses were last applied for. Null until first applied. */
    private Boolean appliedNetherAfflictionMalus;

    public final DataAccessor<Boolean> isMovingQuickly;

    protected final HiveManager hiveManager;

    protected final MovementAnalyzer movementAnalyzer;

    private final MoltingManager moltingManager;

    private Option<EntityType<?>> hostTypeOption;

    private @Nullable ConvoyMembership convoyMembership;

    private @Nullable com.alien.common.gameplay.hive.party.PartyMembership partyMembership;

    private int lastHurtTimeInTicks;

    /**
     * Game time this alien was told to walk to a vent and fold into its hive's reserves (0 = not marked). Not saved: if
     * lost, the alien just carries on as a member. Set by CarveWorkers.disband; consumed by BroodBankTask.
     */
    private long reserveReturnMarkedAtTick;

    private boolean hasAnimationMovementSample;

    private double lastAnimationMovementSampleX;

    private double lastAnimationMovementSampleZ;

    protected Alien(EntityType<? extends Alien> entityType, Level level) {
        super(entityType, level);

        this.hasTarget = new DataAccessor<>(this, BLibDataSyncKeys.ENTITY_HAS_TARGET.get());
        this.isPoisoned = new DataAccessor<>(this, AlienDataSyncKeys.ALIEN_IS_POISONED.get());
        this.isWithered = new DataAccessor<>(this, AlienDataSyncKeys.ALIEN_IS_WITHERED.get());
        this.rescueChannelProgress = new DataAccessor<>(this, AlienDataSyncKeys.RESCUE_CHANNEL_PROGRESS.get());
        this.isBoilerDestined = new DataAccessor<>(this, AlienDataSyncKeys.ALIEN_IS_BOILER_DESTINED.get());
        this.resonanceAsleep = new DataAccessor<>(this, AlienDataSyncKeys.ALIEN_RESONANCE_ASLEEP.get());
        this.birthBlood = new DataAccessor<>(this, AlienDataSyncKeys.ALIEN_BIRTH_BLOOD.get());
        this.birthBloodTicks = new DataAccessor<>(this, AlienDataSyncKeys.ALIEN_BIRTH_BLOOD_TICKS.get());
        this.moltAlpha = new DataAccessor<>(this, AlienDataSyncKeys.ALIEN_MOLT_ALPHA.get());
        this.isMovingHorizontally = new DataAccessor<>(this, BLibDataSyncKeys.ENTITY_IS_MOVING_HORIZONTALLY.get());
        this.isMovingQuickly = new DataAccessor<>(this, AlienDataSyncKeys.ALIEN_IS_MOVING_QUICKLY.get());

        this.hiveManager = new HiveManager(this);
        this.movementAnalyzer = new MovementAnalyzer(this);
        this.moltingManager = new MoltingManager(this);

        this.hostTypeOption = Option.ofNullable(getDefaultHostType(entityType));
        this.lastHurtTimeInTicks = 0;

        // Records when it ran, so a held alien (no AI this tick) can level its own head; see tick().
        this.lookControl = new AlienLookControl(this);
    }

    public abstract @Nullable EntityType<? extends Alien> getTypeForVariant(AlienVariant alienVariant);

    protected abstract float getHealthRegenPerSecond();

    /**
     * Height multiplier of the flat climbing box, used while lying under a ceiling. A crawl on the ground does not use
     * it: Xenomorph.getDefaultDimensions scales a ground crawl by UNDERWATER_HEIGHT_SCALE instead.
     */
    public static final float CRAWL_HEIGHT_SCALE = 0.5F;

    // getDefaultDimensions, not getDimensions: LivingEntity makes getDimensions final and calls through to this.
    /** Widest a body is while climbing; BLib plans climbing cells with the same width. */
    private static final float CLIMB_WIDTH = (float) com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator.CLIMB_BODY_WIDTH;

    @Override
    protected @NotNull EntityDimensions getDefaultDimensions(@NotNull Pose pose) {
        var dimensions = super.getDefaultDimensions(pose);

        // Climbing box: under a ceiling (or slipping off a wall into a low opening) the body lies flat at crawl height.
        // On a wall it narrows to BLib's climb width so it fits the route BLib planned. BLib sets the flag and only
        // stands the body back up where the standing box fits.
        if (
            this instanceof com.blib.api.common.pathfinding.v1.movement.PathSurfaceClimber climber
                && climber.blib$getSurfaceClimbState() != null
                && climber.blib$getSurfaceClimbState().isAttached()
        ) {
            // Narrow only when BLib's plan does: a xenomorph whose path body fits one block. Large ones (queens,
            // empresses) keep their width; other climbers use their own size. getConfig() is null during construction.
            var pathFitsOneBlock = this instanceof Xenomorph xenomorph && xenomorph.getConfig() != null
                ? xenomorph.getConfig()
                    .pathConfig()
                    .entityWidth() <= com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator.SLIM_CLIMB_MAX_WIDTH
                : dimensions.width() <= com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator.SLIM_CLIMB_MAX_WIDTH;
            var widthScale = pathFitsOneBlock && dimensions.width() > CLIMB_WIDTH ? CLIMB_WIDTH / dimensions.width() : 1.0F;

            if (climber.blib$getSurfaceClimbState().isFlat()) {
                return dimensions.scale(widthScale, CRAWL_HEIGHT_SCALE);
            }

            return dimensions.scale(widthScale, 1.0F);
        }

        // Ground crawling is sized by Xenomorph.getDefaultDimensions, the only crawler.
        return dimensions;
    }

    public float maxUpStep() {
        return 1.5F;
    }

    @Override
    public void push(Entity entity) {
        if (entity instanceof Alien) {
            super.push(entity);
        }
    }

    private EntityType<? extends Entity> getDefaultHostType(EntityType<? extends Alien> entityType) {
        if (
            entityType.is(AlienEntityTypeTags.RUNNERS)
                || entityType.is(AlienEntityTypeTags.PROWLERS)
                || entityType.is(AlienEntityTypeTags.CRUSHERS)
        ) {
            return EntityType.PIG;
        } else if (entityType.is(AlienEntityTypeTags.SPITTERS)) {
            return EntityType.LLAMA;
        }

        if (AVPPredator.MOD.isLoaded()) {
            if (entityType.is(AlienEntityTypeTags.PREDALIENS)) {
                return PredatorEntityTypes.YAUTJA.get();
            }
        }

        return EntityType.VILLAGER;
    }

    protected boolean canBleedAcid() {
        return true;
    }

    /**
     * The progress bar shown while this xenomorph tries to revive a downed royal. Driven by
     * {@code QueenIncapacitationManager}; drawn by the entity renderer.
     */
    public float getRescueChannelProgress() {
        return rescueChannelProgress.get();
    }

    public void setRescueChannelProgress(float value) {
        if (Math.abs(rescueChannelProgress.get() - value) > 0.001F) {
            rescueChannelProgress.set(value);
        }
    }

    protected boolean canHeal() {
        // A downed royal doesn't heal: being down clears her target and AI, which would otherwise start passive regen.
        if (
            this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal royal
                && royal.isIncapacitated()
        ) {
            return false;
        }

        var requiredTicksAfterHurtToHeal = 10 * 20;
        return this.getTarget() == null && tickCount > getLastHitByMobTimestamp() + requiredTicksAfterHurtToHeal;
    }

    @Override
    public void setTarget(@Nullable LivingEntity livingEntity) {
        // Kin mercy, enforced here rather than only in the sensors: convoy dispatch, territory aggro and
        // CryForHelpListener all call setTarget directly, so a chained queen could otherwise be clawed by her own kin.
        if (
            livingEntity != null
                && (AlienPredicates.isHelplessKinQueen(this, livingEntity)
                    || AlienPredicates.isHelplessQueenStrikingKin(this, livingEntity)
                    // Her own lineage never targets her, helpless or not; other lineages' queens are fair game.
                    || AlienPredicates.isOwnLineageQueen(this, livingEntity)
                    // Cameron: no strain targets him, by any route (CameronsFolly).
                    || com.alien.common.gameplay.entity.living.alien.ovipositor.CameronsFolly.isCameron(livingEntity))
        ) {
            return;
        }

        // Creative and spectator players are never targets. Enforced here because the hive hands out targets through
        // several direct setTarget paths, matching what the other hive systems already skip.
        if (livingEntity instanceof Player player && (player.isCreative() || player.isSpectator())) {
            return;
        }

        super.setTarget(livingEntity);
        // The location boss bar adds in-range players itself (HiveLocationBossBar.updateTrackingPlayers).
    }

    /** This alien's strain rules (damage taken, arrival); see StrainTraits. */
    public com.alien.common.model.alien.variant.StrainTraits strainTraits() {
        return com.alien.common.data.AlienVariantTypes.getFor(getVariant()).traits();
    }

    public AlienVariant getVariant() {
        // One map lookup: an entity's type never changes, and the strain table knows every caste of every strain.
        var tabled = com.alien.common.data.StrainCastes.variantOf(getType());

        if (tabled != null) {
            return tabled;
        }

        // Any alien type the table does not list still answers through its own type checks.
        if (isAberrant()) {
            return AlienVariant.ABERRANT;
        } else if (isIrradiated()) {
            return AlienVariant.IRRADIATED;
        } else if (isNetherAfflicted()) {
            return AlienVariant.NETHER;
        }

        return AlienVariant.NORMAL;
    }

    public boolean isAberrant() {
        return Objects.equals(getType(), getTypeForVariant(AlienVariant.ABERRANT));
    }

    public boolean isIrradiated() {
        return Objects.equals(getType(), getTypeForVariant(AlienVariant.IRRADIATED));
    }

    public boolean isNetherAfflicted() {
        return Objects.equals(getType(), getTypeForVariant(AlienVariant.NETHER));
    }

    private void applyMalusBasedOnVariant() {
        // Only when the answer changes: this runs every tick, and rewriting the maluses each time was wasted work.
        // Nullable so the first call (including after a reload) always applies.
        var afflicted = isNetherAfflicted();

        if (appliedNetherAfflictionMalus != null && appliedNetherAfflictionMalus == afflicted) {
            return;
        }

        appliedNetherAfflictionMalus = afflicted;

        // Never route onto pointed dripstone (vanilla's DAMAGE_CAUTIOUS), for every variant. A negative malus removes
        // the node entirely. This only covers routing; climbing or falling onto a tip can still happen.
        setPathfindingMalus(PathType.DAMAGE_CAUTIOUS, -1.0F);

        if (afflicted) {
            setPathfindingMalus(PathType.LAVA, 0.0F);
            setPathfindingMalus(PathType.DANGER_FIRE, 0.0F);
            setPathfindingMalus(PathType.DAMAGE_FIRE, 0.0F);
        } else {
            // Hard-avoid lava and fire for non-nether aliens. A negative malus makes a node impassable; a positive one
            // only prices it, and the pathfinder will still pay it.
            setPathfindingMalus(PathType.LAVA, -1.0F);
            setPathfindingMalus(PathType.DAMAGE_FIRE, -1.0F);
            // DANGER_FIRE is the halo next to lava or fire, not the hazard. Keep it priced but passable, or a single
            // lava block can wall off a corridor.
            setPathfindingMalus(PathType.DANGER_FIRE, 16.0F);
        }
    }

    public boolean isPoisoned() {
        return isPoisoned.get();
    }

    /** Withered mark; see {@code AlienDataSyncKeys.ALIEN_IS_WITHERED}. Carried across growth stages via NBT. */
    public boolean isWithered() {
        return isWithered.get();
    }

    public void setWithered(boolean withered) {
        this.isWithered.set(withered);
    }

    /**
     * Boiler destiny (born of an irradiated host). Read by {@code GrowthManager.canBecomeBoiler} at the adolescent to
     * adult step; carried through every growth step until then.
     */
    // Birth blood: the host's blood a newborn is covered in, fading over time, in the guns' splatter colours.

    /**
     * Coats this newborn in its host's blood (call once, at the burst). Colours match avp_human's gun blood splatter,
     * resolved by name and tag so neither avp_human nor avp_predator is needed.
     */
    public void setBirthBlood(net.minecraft.world.entity.LivingEntity host) {
        birthBlood.set(birthBloodColour(host));
        birthBloodTicks.set(BIRTH_BLOOD_TICKS);
    }

    /** 0..1 - how much of the birth blood is still on it (1 fresh, 0 gone). */
    public float birthBloodLeft(float partialTick) {
        var ticks = birthBloodTicks.get();
        return ticks <= 0 ? 0.0F : Math.min(1.0F, (ticks - partialTick) / BIRTH_BLOOD_TICKS);
    }

    public int birthBloodColour() {
        return birthBlood.get();
    }

    private static final String[] BLOOD_TAGS = { "yautja", "engineer", "black_goo", "synthetic" };

    /** 0xAARRGGBB; A = 0xFF for glowing blood. */
    public static int birthBloodColour(net.minecraft.world.entity.LivingEntity host) {
        var type = host.getType();

        for (var name : BLOOD_TAGS) {
            var tag = net.minecraft.tags.TagKey.create(
                net.minecraft.core.registries.Registries.ENTITY_TYPE,
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "blood/" + name)
            );

            if (type.is(tag)) {
                return bloodOf(name);
            }
        }

        var key = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(type);
        var path = key.getPath();

        if (key.getNamespace().equals("avp_predator") && path.contains("yautja")) {
            return bloodOf("yautja");
        }

        if (path.contains("engineer")) {
            return bloodOf("engineer");
        }

        if (path.contains("android") || path.contains("synthetic") || path.contains("robot")) {
            return bloodOf("synthetic");
        }

        return bloodOf("red");
    }

    /** The guns' splatter colours (GunKillBloodEffect.colorFor). */
    private static int bloodOf(String kind) {
        return switch (kind) {
            case "yautja" -> 0xFF60FF40; // glowing green, never darkened
            case "engineer" -> 0x017F93A8; // blue-grey
            case "black_goo" -> 0x0126262B; // dark charcoal
            case "synthetic" -> 0x01F2F2EA; // milky white
            default -> 0x01EB0405; // red
        };
    }

    // Resonator sleep (see Resonance).

    public boolean isResonanceAsleep() {
        return resonanceAsleep.get();
    }

    /** One pulse reached it: count the unbroken exposure, and after 15 seconds of it, sleep. */
    public void exposeToResonance(long now) {
        if (!com.alien.common.gameplay.resonance.Resonance.isFresh(now, resonanceLastPulse)) {
            resonanceExposureStart = now;
        }

        resonanceLastPulse = now;

        if (!isResonanceAsleep() && now - resonanceExposureStart >= com.alien.common.gameplay.resonance.Resonance.SLEEP_AFTER_TICKS) {
            resonanceAsleep.set(true);
            // BLib's GOAP agent only stops for noAi, so isImmobile alone would leave a sleeper planning and walking.
            // Safe: only an alien that wasn't already noAi can be exposed, and the flag is cleared on waking and on
            // load.
            setNoAi(true);
            setTarget(null);
            getNavigation().stop();
            setAggressive(false);
        }
    }

    /**
     * Vanilla levels a mob's head pitch at the start of every look control tick, but the look control only ticks while
     * the AI runs. An alien held with no AI (asleep, netted, shackled, stunned, captive or noAi) kept the last pitch it
     * was given, often by an attack aimed at a target above it, and looked up for good. When the look control did not
     * run this tick, the pitch eases back to level here instead (HeldHeadLeveling; a frozen-solid alien keeps its
     * pose).
     */
    private void levelHeadWhileAiHeld() {
        if (getXRot() == 0.0F || !(lookControl instanceof AlienLookControl look) || look.ranAt(level().getGameTime())) {
            return;
        }

        com.alien.common.util.HeldHeadLeveling.levelHead(this);
    }

    /** No longer affected (it became immune): forget the exposure and wake. */
    public void clearResonance() {
        resonanceExposureStart = 0L;
        resonanceLastPulse = 0L;

        if (isResonanceAsleep()) {
            resonanceAsleep.set(false);
            setNoAi(false);
        }
    }

    /** Woken by an attack: fights at once, and the 15 seconds start again. Still slowed by the field. */
    private void wakeFromResonanceByAttack() {
        if (isResonanceAsleep()) {
            resonanceAsleep.set(false);
            setNoAi(false);
            resonanceExposureStart = level().getGameTime();
        }
    }

    /** Client: 0 upright .. 1 lying on its side, interpolated. */
    public float resonanceTilt(float partialTick) {
        var direction = isResonanceAsleep() ? 1 : -1;
        var ticks = Math.max(0.0F, Math.min(SLEEP_TILT_TICKS, resonanceTiltTicks + direction * partialTick));
        return ticks / SLEEP_TILT_TICKS;
    }

    /** A sleeping alien runs no AI (vanilla skips serverAiStep for an immobile mob). */
    @Override
    protected boolean isImmobile() {
        return super.isImmobile() || isResonanceAsleep();
    }

    public boolean isBoilerDestined() {
        return isBoilerDestined.get();
    }

    public void setBoilerDestined(boolean boilerDestined) {
        this.isBoilerDestined.set(boilerDestined);
    }

    public void setPoisoned(boolean isPoisoned) {
        this.isPoisoned.set(isPoisoned);
    }

    public boolean isRoyal() {
        return getType().is(AlienEntityTypeTags.ROYAL_ALIENS);
    }

    protected boolean canEntityRideAlien(@NotNull Entity passenger) {
        return false;
    }

    @Override
    protected final boolean canAddPassenger(@NotNull Entity passenger) {
        return getPassengers().size() < getMaxPassengerCount() && canEntityRideAlien(passenger);
    }

    protected int getMaxPassengerCount() {
        return 1;
    }

    protected boolean canAlienRideVehicle(@NotNull Entity vehicle) {
        return !(vehicle instanceof Boat) && !(vehicle instanceof Minecart);
    }

    @Override
    protected final boolean canRide(@NotNull Entity vehicle) {
        return super.canRide(vehicle) && canAlienRideVehicle(vehicle);
    }

    @Override
    public @Nullable SpawnGroupData finalizeSpawn(
        @NotNull ServerLevelAccessor level,
        @NotNull DifficultyInstance difficulty,
        @NotNull MobSpawnType spawnType,
        @Nullable SpawnGroupData spawnGroupData
    ) {
        // Structure pieces (royal altar eggs, the mobile lab egg) are placed during chunk generation on a worldgen
        // thread, where the shared faction and hive state must not be touched. That copy of the entity is only saved
        // into the new chunk; the real one joins its variant faction through the entity-load listener on the server
        // thread.
        if (spawnType == MobSpawnType.STRUCTURE || !level.getLevel().getServer().isSameThread()) {
            return super.finalizeSpawn(level, difficulty, spawnType, spawnGroupData);
        }

        // Join the variant faction once per fresh spawn. Idempotent; see HiveManager.ensureVariantFactionMembership.
        hiveManager.ensureVariantFactionMembership();

        // /summon gives a full-size alien. Spawn eggs and the mod's own MOB_SUMMONED spawns (crews, convoys,
        // reinforcements) still grow normally.
        if (spawnType == MobSpawnType.COMMAND) {
            moltingManager.matureImmediately();
        }

        // Spawned inside a location that holds it in reserve: decrement the reserves and copy the leader's genes. A
        // free
        // spawn (a penalty raid) belongs to no hive, so it skips all of this.
        var locationAtPos = ReserveSpawnUtil.isFreeSpawn()
            ? null
            : HiveLocationRegistry.INSTANCE.getByChunk(
                level.getLevel().dimension(),
                new net.minecraft.world.level.ChunkPos(blockPosition())
            );
        // A member another hive paid for (a party landing in a rival's claim) is none of this hive's business.
        if (locationAtPos != null && ReserveSpawnUtil.isForeignToPayer(locationAtPos)) {
            locationAtPos = null;
        }
        if (locationAtPos != null && locationAtPos.isAlive()) {
            if (locationAtPos.localReserves().getCount(getType()) > 0) {
                if (locationAtPos.localReserves().trySpawn(getType())) {
                    ReserveSpawnUtil.markSpawnedFromReserves(this);
                }
            }

            var leaderId = locationAtPos.leadership().getLeaderIdOrNull();
            // A bank draw takes the seated royal's genes from the bank path, once; skip the leader copy for it.
            if (leaderId != null && !ReserveSpawnUtil.isSeatedRoyalGenesPending()) {
                var leaderEntity = level.getLevel().getEntity(leaderId);
                if (leaderEntity instanceof Alien leaderAlien) {
                    var leaderGeneContainer = GeneManagerProxy.getOrCreate(leaderAlien);
                    var selfGeneContainer = GeneManagerProxy.getOrCreate(this);
                    leaderGeneContainer.transfer(selfGeneContainer, true);
                }
            }

            // A xenomorph spawning in a claimed chunk joins its lineage and location faction. Transitions don't go
            // through finalizeSpawn; FactionMembershipTransfer carries membership for them.
            if (getType().is(AlienEntityTypeTags.XENOMORPHS)) {
                LocationMembership.join(locationAtPos, this);
            }
        }

        return super.finalizeSpawn(level, difficulty, spawnType, spawnGroupData);
    }

    /**
     * Nothing lives without its head: kills every headless alien (xenomorph, ovomorph, facehugger). GENERIC_KILL
     * bypasses invulnerability, so a curled chrysalis still dies. The isDeadOrDying guard stops boiler and burster
     * being killed twice, since they detach all limbs in their own death explosion.
     */
    private void dieIfHeadless() {
        if (isDeadOrDying() || !(this instanceof Dismemberable dismemberable)) {
            return;
        }

        var manager = dismemberable.getDismembermentManager();

        // Cheap exit: most aliens have never lost anything, and this runs every tick.
        if (manager == null || !manager.hasAnyDetached()) {
            return;
        }

        if (isHeadDetached()) {
            hurt(damageSources().genericKill(), com.alien.common.util.LethalDamage.AMOUNT);
        }
    }

    /**
     * Whether this alien has lost its head. Shared with {@code QueenIncapacitationManager}, which must not down a
     * beheaded queen, so both agree on what "beheaded" means.
     */
    public boolean isHeadDetached() {
        if (!(this instanceof Dismemberable dismemberable)) {
            return false;
        }
        var manager = dismemberable.getDismembermentManager();
        if (manager == null || !manager.hasAnyDetached()) {
            return false;
        }
        // Check detached ids directly: limb definitions are datapack-driven and some castes (the praetorian's Java set)
        // have no head-category limb. The queen's beheading guard relies on this answer.
        for (var limbId : manager.getDetachedLimbIds()) {
            if (limbId.getPath().endsWith("_head")) {
                return true;
            }
        }

        // Second route for castes that do register a head-category definition (boiler, burster).
        for (var definition : LimbDefinitionRegistry.getDefinitions(getType())) {
            if (definition.category().equals(LimbCategories.HEAD) && manager.isDetached(definition)) {
                return true;
            }
        }
        return false;
    }

    private void tickFertilityGene() {
        if (
            !(this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen)
                && !(this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress)
        ) {
            return;
        }

        // Fertility speeds the lay cooldown up; the Sterile defect slows it to half speed.
        var fertility = com.alien.compatibility.avp_human.AlienGeneEffects.fertility(this);
        if (com.alien.compatibility.avp_human.AlienGeneEffects.sterile(this)) {
            fertility -= 0.5;
        }

        if (fertility == 0) {
            return;
        }

        if (this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen) {
            queen.getQueenData().tickFertility(20.0 * fertility);
        } else if (this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress) {
            empress.getEmpressData().tickFertility(20.0 * fertility);
        }
    }

    @Override
    public void tick() {
        if (!level().isClientSide && ConvoyMemberTracker.discardStaleLoadedMember(this)) {
            discard();
            return;
        }

        // Stillness is sampled while loaded, so a xeno kept in a player's cell has a record before its chunk unloads.
        // Sampled only when asked, the first ask was at the unload, which always read "not contained" and banked it.
        if (!level().isClientSide && (tickCount + getId()) % CONTAINMENT_SAMPLE_TICKS == 0) {
            com.alien.common.gameplay.hive.containment.ContainmentDetector.sample(this, level().getGameTime());
        }

        super.tick();

        // Resonator sleep: wakes once no pulse has reached it for about 2 seconds. Client: the roll onto or off its
        // side.
        if (level().isClientSide) {
            resonanceTiltTicks = isResonanceAsleep()
                ? Math.min(SLEEP_TILT_TICKS, resonanceTiltTicks + 1)
                : Math.max(0, resonanceTiltTicks - 1);
        } else {
            levelHeadWhileAiHeld();

            if (
                isResonanceAsleep() && tickCount % 10 == 0
                    && !com.alien.common.gameplay.resonance.Resonance.isFresh(level().getGameTime(), resonanceLastPulse)
            ) {
                clearResonance();
            }

            if (this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xeno) {
                com.alien.common.gameplay.resonance.Resonance.frenzyTick(xeno);
            }

            // Birth blood dries: counted down once a second (one sync a second while any is left, none after).
            if (tickCount % 20 == 0 && birthBloodTicks.get() > 0) {
                birthBloodTicks.set(Math.max(0, birthBloodTicks.get() - 20));
            }

            // Fertility gene (avp_human): a queen's or empress's lay cooldown gets 20 x the gene's value in extra
            // ticks, checked once a second.
            if (tickCount % 20 == 0) {
                tickFertilityGene();
            }
        }

        // Profiler laps (/blib perf); free while no session runs.
        var perfLap = com.blib.api.common.perf.v1.BLibPerf.start();

        if (!level().isClientSide) {
            // Before the AI: refresh the grudge while the attacker is alive and close, so the alien doesn't turn away
            // from something still hitting it.
            AlienRetaliation.refreshGrudge(this);

            // Before the headless check: a burst kills it, and the rest of the tick copes with a dead alien as it
            // does with any other death.
            irradiatedFireRolled = IrradiatedFireBurst.tick(this, irradiatedFireRolled);

            dieIfHeadless();
        }

        // Withered mark: black squid ink drifting upward plus a grey wisp, so it reads as dark smoke.
        if (level().isClientSide && isWithered() && random.nextInt(2) == 0) {
            level()
                .addParticle(
                    net.minecraft.core.particles.ParticleTypes.SQUID_INK,
                    getRandomX(0.6),
                    getRandomY(),
                    getRandomZ(0.6),
                    0,
                    0.03,
                    0
                );
            level()
                .addParticle(
                    net.minecraft.core.particles.ParticleTypes.SMOKE,
                    getRandomX(0.6),
                    getRandomY(),
                    getRandomZ(0.6),
                    0,
                    0.02,
                    0
                );
        }

        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "alien.grudge+headless", perfLap);

        if (!level().isClientSide) {
            movementAnalyzer.tick();
        }

        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "alien.movementAnalyzer", perfLap);
        hiveManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "alien.hiveManager", perfLap);
        moltingManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "alien.moltingManager", perfLap);
        if (!level().isClientSide) {
            // Capture and delivery are a GOAP action (HostActions); only the stun timer ticks here.
            com.alien.common.gameplay.hive.party.HostGrabImmunity.tickStun(this);
        }

        if (!level().isClientSide) {
            hasTarget.set(getTarget() != null);
            // Debounced: isMovingHorizontally() is an exact-zero test, so a stalled tick flips it and the animator
            // restarts walk/idle at frame 0. Worst on slow, wide castes like the crusher.
            if (movementAnalyzer.isMovingHorizontally()) {
                ticksSinceHorizontalMovement = 0;
            } else if (ticksSinceHorizontalMovement < MOVEMENT_ANIMATION_GRACE_TICKS) {
                ticksSinceHorizontalMovement++;
            }

            isMovingHorizontally.set(ticksSinceHorizontalMovement < MOVEMENT_ANIMATION_GRACE_TICKS);
            isMovingQuickly.set(updateMovingQuicklyForAnimation());

            if (getVehicle() != null && !canRide(getVehicle())) {
                stopRiding();
            }

            if (!getPassengers().isEmpty()) {
                var passengersToRemove = getPassengers().stream()
                    .filter(Predicate.not(this::canEntityRideAlien))
                    .toList();

                passengersToRemove.forEach(Entity::stopRiding);
            }

            perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "alien.flags+riding", perfLap);
            healPassively();
            applyMalusBasedOnVariant();
            applyDynamicAttributes();
            becomeIrradiated();
            com.blib.api.common.perf.v1.BLibPerf.lap(this, "alien.upkeep", perfLap);
        }
    }

    /**
     * {@return how fast this alien must go, as a share of its movement speed attribute, for its run clip to play
     * instead of its walk clip} Paced castes return {@link #PACED_RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER}.
     */
    protected double runAnimationSpeedThresholdMultiplier() {
        return RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER;
    }

    private boolean updateMovingQuicklyForAnimation() {
        var currentX = getX();
        var currentZ = getZ();

        if (!hasAnimationMovementSample) {
            hasAnimationMovementSample = true;
            lastAnimationMovementSampleX = currentX;
            lastAnimationMovementSampleZ = currentZ;
            return false;
        }

        var deltaX = currentX - lastAnimationMovementSampleX;
        var deltaZ = currentZ - lastAnimationMovementSampleZ;

        lastAnimationMovementSampleX = currentX;
        lastAnimationMovementSampleZ = currentZ;

        var speedThreshold = Math.max(
            0.01D,
            getAttributeValue(Attributes.MOVEMENT_SPEED) * runAnimationSpeedThresholdMultiplier()
        );

        // Hysteresis: a moving alien must slow well below the entry threshold before dropping back to a walk.
        var travelledSquared = deltaX * deltaX + deltaZ * deltaZ;
        var enterSquared = speedThreshold * speedThreshold;
        if (isMovingQuickly.get()) {
            var exitFactorSquared = RUN_ANIMATION_EXIT_THRESHOLD_FACTOR * RUN_ANIMATION_EXIT_THRESHOLD_FACTOR;
            return travelledSquared >= enterSquared * exitFactorSquared;
        }
        return travelledSquared >= enterSquared;
    }

    /**
     * Rolls the fallout biome's chance to irradiate this alien, through {@link AlienIrradiationUtil#irradiate}'s strain
     * rule (an aberrant dies rather than converting).
     */
    private void becomeIrradiated() {
        if (!AVPHuman.MOD.isLoaded()) {
            return;
        }

        if (tickCount % 60 != 0) {
            return;
        }

        if (!level().getBiome(blockPosition()).is(HumanBiomeKeys.NUKED_BIOME)) {
            return;
        }

        if (!isAlive()) {
            return;
        }

        if (getRandom().nextIntBetweenInclusive(1, 100) <= IRRADIATION_CHANCE_PERCENT) {
            AlienIrradiationUtil.irradiate(this);
        }
    }

    @Override
    public void thunderHit(@NotNull ServerLevel level, @NotNull LightningBolt lightning) {
        var aberrantType = getTypeForVariant(AlienVariant.ABERRANT);

        if (aberrantType != null && !Objects.equals(getType(), aberrantType)) {
            AlienTransitionUtil.transitionIntoVariant(this, AlienVariant.ABERRANT);
            return;
        }

        super.thunderHit(level, lightning);
    }

    private void healPassively() {
        if (tickCount % 20 != 0)
            return;
        if (getHealth() >= getMaxHealth())
            return;
        if (!isAlive())
            return;

        if (canHeal()) {
            var healthBefore = getHealth();
            heal(getHealthRegenPerSecond());
            var healed = getHealth() - healthBefore;
            if (healed > 0.0F && this instanceof Dismemberable dismemberable) {
                dismemberable.getDismembermentManager().healLimbDamage(healed);
            }
        }
    }

    @Override
    public boolean isInvulnerableTo(DamageSource damageSource) {
        // Radiation never hurts aliens except the aberrant strain. Variant-dependent, so it can't live in the tag.
        if (damageSource.is(AlienDamageTypesTags.RADIATION) && !strainTraits().radiationVulnerable()) {
            return true;
        }
        // Strain hazard immunities (cryo, extreme cold, rocket flames, suffocation, acid rain). avp_human's freeze
        // checks this method too, so it also stops the freeze.
        if (StrainHazardImmunity.isImmune(getVariant(), damageSource)) {
            return true;
        }

        return damageSource.is(AlienDamageTypesTags.DOES_NOT_HURT_ALIENS) || super.isInvulnerableTo(damageSource);
    }

    @Override
    public boolean killedEntity(@NotNull ServerLevel level, @NotNull LivingEntity entity) {
        var killedEntity = super.killedEntity(level, entity);

        if (
            // Grow the hive when: the kill succeeded...
            killedEntity
                // ...this alien type can reproduce...
                && AlienVariantTypes.getFor(getVariant()).canReproduce()
                // ...and the victim was not an alien (hive wars shouldn't mean endless growth).
                && !entity.getType().is(AlienEntityTypeTags.ALIENS)
        ) {
            // Add a bonus drone or runner (by host type) to the reserves of the location this alien stands in. Feral
            // aliens outside any claim add nothing.
            var location = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunkPosition());
            if (location != null && location.isAlive()) {
                var wasRunnerHostKilled = entity.getType().is(AlienEntityTypeTags.RUNNER_HOSTS);

                // The gene is extra on top of the one every kill earns, as avp_human's embryo code reads it: on its own
                // it is 0 for nearly every xeno, and kills stopped growing the hive whenever avp_human was installed.
                var bonusCount = switch (getGeneManager()) {
                    case GeneManagerProxy.EMPTY ignored -> 1;
                    case GeneManagerProxy.Wrapper geneManagerProxy -> 1 + (int) geneManagerProxy.geneManager()
                        .getGeneContainer()
                        .getActiveGeneMap()
                        .getValue(Genes.BONUS_EMBRYO_COUNT);
                };

                var alienEntityType = wasRunnerHostKilled
                    ? Runner.getType(getVariant())
                    : Drone.getType(getVariant());

                location.localReserves().tryAdd((EntityType<?>) alienEntityType, bonusCount);
            }
        }

        if (killedEntity && this instanceof Xenomorph xenomorph) {
            RoyalCandidateProgress.onKilledEntity(xenomorph, level, entity);
        }

        return killedEntity;
    }

    /** Floor chance per limb for an explosion to tear it off, even on grazing hits. */
    private static final float EXPLOSION_LIMB_BASE_CHANCE = 0.10F;

    /** Bonus chance per limb, scaled by the share of max health the explosion took (capped at 1x). */
    private static final float EXPLOSION_LIMB_DAMAGE_BONUS = 0.40F;

    /** Floor chance per leg for a fall to break it off, on any drop that still does damage. */
    private static final float FALL_LEG_BASE_CHANCE = 0.05F;

    /** Bonus chance per leg, scaled by the share of max health the fall took (capped at 1x). */
    private static final float FALL_LEG_DAMAGE_BONUS = 0.30F;

    /** Bonus chance per leg, scaled by how low the alien's health is after the fall (capped at 1x). */
    private static final float FALL_LEG_LOW_HEALTH_BONUS = 0.30F;

    /** Nether xenos take double damage from cold. */
    public static final float NETHER_COLD_DAMAGE_MULTIPLIER = 2.0F;

    /** Every strain but the nether one takes double damage from fire. */
    public static final float FIRE_DAMAGE_MULTIPLIER = 2.0F;

    /** Aberrants take double radiation damage. */
    public static final float ABERRANT_RADIATION_DAMAGE_MULTIPLIER = 2.0F;

    /** The irradiated fire burst's one roll per fire (IrradiatedFireBurst). Not saved: a reload allows another roll. */
    private boolean irradiatedFireRolled;

    @Override
    public boolean hurt(@NotNull DamageSource damageSource, float damage) {
        // A host that attacks a royal loses the hive's mercy. Here for the harbinger; the queen and empress also mark
        // it in their own hurt, which can return before reaching this. Marking twice is harmless.
        HostMercy.onRoyalStruck(this, damageSource);

        // Attacked: wake up and fight, still slowed by the field.
        if (!level().isClientSide && damageSource.getEntity() != null) {
            wakeFromResonanceByAttack();
        }

        // Chitin vs third-party gunfire (TACZ, Point Blank), applied before anything reads the amount. A multiplier
        // because some of their damage types bypass armour. No-op (1x) without either mod. See GunDamageParity.
        damage *= com.alien.compatibility.guns.GunDamageParity.damageMultiplier(this, damageSource, damage);

        // Nether-strain aliens take double damage from any cold (vanilla freezing, cryo fluids, freeze grenades,
        // extreme cold), matched by the is_freezing, cryo_fuel and extreme_cold tags.
        // The multipliers are the strain's own (StrainTraits in AlienVariantTypes).
        var traits = strainTraits();

        if (
            damageSource.is(DamageTypeTags.IS_FREEZING)
                || damageSource.is(AlienDamageTypesTags.CRYO_FUEL)
                || damageSource.is(AlienDamageTypesTags.EXTREME_COLD)
        ) {
            damage *= traits.coldDamageMultiplier();
        }

        // Every strain but the nether one takes double fire damage (vanilla's is_fire tag).
        if (damageSource.is(DamageTypeTags.IS_FIRE)) {
            damage *= traits.fireDamageMultiplier();
        }

        // Aberrants take double radiation damage; no other strain takes any (see isInvulnerableTo).
        var aberrantRadiation = traits.radiationVulnerable() && damageSource.is(AlienDamageTypesTags.RADIATION);

        // A lethal dose (fallout, irradiation potion, warhead sickness) just kills, with no burst, so a nuke doesn't
        // scatter hundreds of limbs. The burst is only for an aberrant weakened to a tenth.
        var lethalDose = damage >= com.alien.common.util.LethalDamage.AMOUNT;

        if (aberrantRadiation) {
            damage *= traits.radiationDamageMultiplier();
        }

        var healthBefore = getHealth();
        var isHurt = super.hurt(damageSource, damage);

        // Rescue: hurting a xenomorph carrying a captured host makes it drop the host and be stunned. Only a blow that
        // lands and comes from someone: walls, falls, fire and refused damage are not a rescuer. Not when the captive
        // hits it (they can hit their carrier); their way out is HostStruggle.
        if (isHurt && !level().isClientSide) {
            var attacker = damageSource.getEntity();
            var directAttacker = damageSource.getDirectEntity();
            if (attacker != null || directAttacker != null) {
                var captive = com.alien.common.gameplay.hive.party.HostCaptureTask.carriedHost(this);
                if (captive != null && attacker != captive && directAttacker != captive) {
                    com.alien.common.gameplay.hive.party.HostGrabImmunity.breakCapture(this, captive);
                }
            }
        }

        // An aberrant left alive at or under a tenth of its health by radiation bursts (limbs off, no blocks broken).
        // Never on a lethal dose, and rate-limited per world by IrradiatedFireBurst.allowBurst. Never on a royal this
        // blow has just put down either: the burst ends in kill(), which would finish her instead of leaving her down.
        if (
            isHurt
                && aberrantRadiation
                && !lethalDose
                && isAlive()
                && !(this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal royal
                    && royal.isIncapacitated())
                && !level().isClientSide
                && getHealth() <= getMaxHealth() * IrradiatedFireBurst.HEALTH_FRACTION
                && IrradiatedFireBurst.allowBurst(level())
        ) {
            IrradiatedFireBurst.burst(this);
            return true;
        }

        if (isHurt) {
            this.lastHurtTimeInTicks = tickCount;

            var alienVariantType = AlienVariantTypes.getFor(this);

            if (
                isNetherAfflicted()
                    && !damageSource.is(DamageTypeTags.AVOIDS_GUARDIAN_THORNS)
                    && damageSource.getDirectEntity() instanceof LivingEntity livingEntity
            ) {
                livingEntity.igniteForSeconds(4);
            }

            if (damageSource.getEntity() != null) {
                // Cry for help so nearby vents may summon help.
                gameEvent(alienVariantType.cryForHelpEvent());
            }

            // Creative and spectator attackers stamp nothing: this hook starts the attack campaign that leads to raids.
            if (
                getType().is(AlienEntityTypeTags.XENOMORPHS)
                    && damageSource.getEntity() instanceof ServerPlayer player
                    && !AlienPredicates.isIgnoredByHive(player)
            ) {
                recordAttackByPlayer(player);
            }

            // Siege clock: a hive member in its own claim, hurt by a player or a living attacker outside its lineage.
            // This only timestamps the hit; PopulationPressureDecayTask handles the duration.
            if (
                !level().isClientSide
                    && getType().is(AlienEntityTypeTags.XENOMORPHS)
                    && damageSource.getEntity() instanceof LivingEntity attackerEntity
            ) {
                recordSiegeDamage(attackerEntity);

                // Cry for help: nearby kin adopt the same attacker through the retaliation grudge. See
                // AlienRetaliation.
                AlienRetaliation.shareGrudge(this, attackerEntity);
            }

            if (canBleedAcid() && damageSource != damageSources().genericKill()) {
                var randomPos = AcidBleedUtil.computeRandomPosFromBoundingBox(this);
                AcidBleedUtil.spawnAcid(this, damage, randomPos);
            }

            if (!level().isClientSide && damageSource.is(DamageTypeTags.IS_EXPLOSION)) {
                var damageDealt = Math.max(0F, healthBefore - getHealth());

                if (damageDealt > 0F) {
                    rollExplosionDismemberment(damageDealt);
                }
            }

            if (!level().isClientSide && damageSource.is(DamageTypeTags.IS_FALL)) {
                var damageDealt = Math.max(0F, healthBefore - getHealth());

                if (damageDealt > 0F) {
                    rollFallLegDismemberment(damageDealt);
                }
            }
        }

        return isHurt;
    }

    /**
     * Rolls each limb for explosion dismemberment, scaled by the share of max health the explosion took. Heads only if
     * the explosion killed it; legs only for xenomorphs that can crawl afterwards; arms and tails always.
     */
    private void rollExplosionDismemberment(float damageDealt) {
        if (!(this instanceof Dismemberable dismemberable)) {
            return;
        }

        var manager = dismemberable.getDismembermentManager();

        if (manager == null) {
            return;
        }

        var definitions = LimbDefinitionRegistry.getDefinitions(getType());

        if (definitions.isEmpty()) {
            return;
        }

        var maxHealth = getMaxHealth();
        var damageRatio = maxHealth > 0F ? Mth.clamp(damageDealt / maxHealth, 0F, 1F) : 0F;
        var perLimbChance = Mth.clamp(
            EXPLOSION_LIMB_BASE_CHANCE + EXPLOSION_LIMB_DAMAGE_BONUS * damageRatio,
            0F,
            1F
        );

        var canLoseLegs = !(this instanceof Xenomorph xeno) || xeno.getCrawlingManager().canCrawlAfterLegLoss();
        var killedByExplosion = isDeadOrDying();

        for (var definition : definitions) {
            if (manager.isDetached(definition)) {
                continue;
            }

            var category = definition.category();

            if (category.equals(LimbCategories.HEAD) && !killedByExplosion) {
                continue;
            }

            if (!canLoseLegs && category.equals(LimbCategories.LEG)) {
                continue;
            }

            if (random.nextFloat() < perLimbChance) {
                LimbDismemberer.detach(this, definition.id(), null);
            }
        }
    }

    /**
     * Rolls each leg for fall dismemberment, only for xenomorphs that can crawl after losing a leg. Scales with the
     * share of max health the fall took and how low its health is left.
     */
    private void rollFallLegDismemberment(float damageDealt) {
        if (!(this instanceof Xenomorph xeno) || !xeno.getCrawlingManager().canCrawlAfterLegLoss()) {
            return;
        }

        if (!(this instanceof Dismemberable dismemberable)) {
            return;
        }

        var manager = dismemberable.getDismembermentManager();

        if (manager == null) {
            return;
        }

        var legDefinitions = LimbDefinitionRegistry.getDefinitionsByCategory(getType(), LimbCategories.LEG);

        if (legDefinitions.isEmpty()) {
            return;
        }

        var maxHealth = getMaxHealth();

        if (maxHealth <= 0F) {
            return;
        }

        var damageRatio = Mth.clamp(damageDealt / maxHealth, 0F, 1F);
        var lowHealthRatio = Mth.clamp(1F - getHealth() / maxHealth, 0F, 1F);
        var perLegChance = Mth.clamp(
            FALL_LEG_BASE_CHANCE
                + FALL_LEG_DAMAGE_BONUS * damageRatio
                + FALL_LEG_LOW_HEALTH_BONUS * lowHealthRatio,
            0F,
            1F
        );

        for (var definition : legDefinitions) {
            if (manager.isDetached(definition)) {
                continue;
            }

            if (random.nextFloat() < perLegChance) {
                LimbDismemberer.detach(this, definition.id(), null);
            }
        }
    }

    // Aliens never run out of air.
    @Override
    public int getAirSupply() {
        return Integer.MAX_VALUE;
    }

    @Override
    protected float getWaterSlowDown() {
        return 0.9F;
    }

    // No fall damage below a certain distance.
    @Override
    public int calculateFallDamage(float fallDistance, float damageMultiplier) {
        return fallDistance < 16 ? 0 : super.calculateFallDamage(fallDistance, damageMultiplier);
    }

    // Max fall distance for pathfinding: 15, the deepest drop that still costs nothing (no damage below 16).
    @Override
    public int getMaxFallDistance() {
        return 15;
    }

    @Override
    public boolean canBeAffected(MobEffectInstance mobEffectInstance) {
        if (mobEffectInstance.getEffect().is(AlienMobEffectTags.DOES_NOT_AFFECT_ALIENS)) {
            return false;
        }

        // Radiation effects never take hold on a non-aberrant alien; isInvulnerableTo still refuses direct radiation
        // damage.
        if (mobEffectInstance.getEffect().is(AlienMobEffectTags.RADIATION) && !strainTraits().radiationVulnerable()) {
            return false;
        }

        return super.canBeAffected(mobEffectInstance);
    }

    /** avp_human's full-suit radiation armour tag, by id, so no avp_human class is needed. */
    private static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> RADIATION_RESISTANT_ARMORS =
        net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ITEM,
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "radiation_resistant_armors")
        );

    /**
     * avp_human's tag of entities radiation never touches (undead, yautja via avp_predator). By id, so it is just empty
     * without avp_human, while other mods' entries still count.
     */
    private static final net.minecraft.tags.TagKey<net.minecraft.world.entity.EntityType<?>> RADIATION_RESISTANT_ENTITIES =
        net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ENTITY_TYPE,
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "radiation_resistant")
        );

    /**
     * avp_human's radiation effect, resolved lazily by id (soft dependency); empty without avp_human. Cached after the
     * first lookup.
     */
    private static java.util.Optional<net.minecraft.core.Holder.Reference<net.minecraft.world.effect.MobEffect>> radiationEffect;

    public static java.util.Optional<net.minecraft.core.Holder.Reference<net.minecraft.world.effect.MobEffect>> radiationEffect() {
        if (radiationEffect == null) {
            radiationEffect = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getHolder(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "radiation")
            );
        }
        return radiationEffect;
    }

    @Override
    public boolean doHurtTarget(@NotNull net.minecraft.world.entity.Entity target) {
        var hurt = super.doHurtTarget(target);

        // Withered aliens inflict wither on every hit, like wither skeletons. Aliens are immune via the effect tag.
        if (hurt && isWithered() && target instanceof net.minecraft.world.entity.LivingEntity livingTarget) {
            livingTarget.addEffect(
                new MobEffectInstance(net.minecraft.world.effect.MobEffects.WITHER, 200, 0),
                this
            );
        }

        // Irradiated strain: every hit adds to the victim's avp_human radiation exposure. Only touched with avp_human
        // installed.
        if (
            hurt
                && target instanceof net.minecraft.world.entity.LivingEntity irradiatedTarget
                && canBeIrradiatedByTouch(irradiatedTarget)
                && AlienVariantTypes.getFor(getVariant()) == AlienVariantTypes.IRRADIATED
                && com.alien.compatibility.avp_human.AVPHuman.MOD.isLoaded()
        ) {
            com.alien.compatibility.avp_human.RadiationCompat.irradiateOnHit(irradiatedTarget);
        }

        return hurt;
    }

    /**
     * Whether the irradiated touch may dose this victim; mirrors avp_human's {@code canBeIrradiated}, since this calls
     * {@code addEffect} directly. A full radiation-resistant armour set stops it, and non-aberrant aliens are immune.
     */
    private boolean canBeIrradiatedByTouch(net.minecraft.world.entity.LivingEntity victim) {
        // Aliens are radiation-immune except the aberrant strain, matching the avp_human:radiation_resistant tag.
        if (victim instanceof Alien irradiatedAlien && !irradiatedAlien.strainTraits().radiationVulnerable()) {
            return false;
        }
        if (victim.getType().is(RADIATION_RESISTANT_ENTITIES)) {
            return false;
        }
        // Already-irradiated victims are dosed again: avp_human's exposure counter is meant to accumulate.
        return !com.blib.api.common.entity.v1.BLibEntityPredicates.hasFullArmorSetMatching(
            victim,
            stack -> stack.is(RADIATION_RESISTANT_ARMORS)
        );
    }

    @Override
    public boolean dampensVibrations() {
        return true;
    }

    @Override
    public boolean fireImmune() {
        return isNetherAfflicted() || super.fireImmune();
    }

    /**
     * When something last really hurt this alien, or an ally passed on its grudge. AlienRetaliation's leash re-stamps
     * vanilla's own timestamp every tick while the attacker stays close, so that timestamp means "still holding a
     * grudge". Checks that mean "was just hit" (lunge wind-up, giving up a chase, healing, rallying) read this one. Not
     * saved: vanilla does not save the attacker either.
     */
    private int lastHitByMobTimestamp;

    /** True only while the leash re-stamps the grudge, so that refresh does not count as a fresh hit. */
    private boolean refreshingGrudge;

    @Override
    public void setLastHurtByMob(@Nullable LivingEntity livingEntity) {
        super.setLastHurtByMob(livingEntity);
        // Vanilla clears the attacker (null) when the grudge times out or the attacker dies: that is not a hit.
        if (!refreshingGrudge && livingEntity != null) {
            lastHitByMobTimestamp = tickCount;
        }
    }

    /**
     * {@return the tick something last really hurt this alien} Unlike getLastHurtByMobTimestamp, the leash never moves
     * it.
     */
    public int getLastHitByMobTimestamp() {
        return lastHitByMobTimestamp;
    }

    /** Keeps the current attacker from timing out without counting as a new hit. Used only by AlienRetaliation. */
    void refreshGrudgeStamp(LivingEntity attacker) {
        refreshingGrudge = true;
        try {
            setLastHurtByMob(attacker);
        } finally {
            refreshingGrudge = false;
        }
    }

    /**
     * Vanilla credits the last attacker until it times out after 100 ticks, but the grudge leash keeps it from ever
     * timing out while it stands close. Credit goes only to an attacker that really hit inside vanilla's own window, so
     * a queen who later dies to lava is not credited to a player who hit her minutes earlier.
     */
    @Override
    public @Nullable LivingEntity getKillCredit() {
        var credit = super.getKillCredit();
        if (credit != null && credit != lastHurtByPlayer && tickCount - lastHitByMobTimestamp > 100) {
            return null;
        }
        return credit;
    }

    @Override
    public boolean isPersistenceRequired() {
        if (super.isPersistenceRequired()) {
            return true;
        }
        // A carrier must not despawn mid-haul (its egg or captured host would drop). Held only while the load rides
        // it, so a hauler or captor goes back to normal despawn rules once it sets the load down.
        for (var passenger : getPassengers()) {
            if (passenger instanceof com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph) {
                return true;
            }
        }
        if (com.alien.common.gameplay.hive.party.HostCaptureTask.isCarryingHost(this)) {
            return true;
        }
        // Until the hive registry is rebuilt on load it can't place any member, so hold every hive xenomorph persistent
        // or vanilla despawns them all on join.
        if (!HiveLocationRegistry.INSTANCE.hasRebuilt() && getType().is(AlienEntityTypeTags.XENOMORPHS)) {
            return true;
        }
        // Persistent if standing in a hive location whose boss bar is angry (active fight), or it is that location's
        // leader.
        var location = HiveLocationRegistry.INSTANCE.getByChunk(level().dimension(), chunkPosition());
        if (location == null) {
            return false;
        }
        var bossBar = location.bossBar();
        var bossBarAngry = bossBar != null && bossBar.isAngry();
        var isLeader = location.leadership().isLeader(this);
        return bossBarAngry || isLeader;
    }

    @Override
    public boolean shouldBeSaved() {
        if (convoyMembership != null) {
            return false;
        }
        return super.shouldBeSaved();
    }

    /**
     * Aliens are never deleted on peaceful: {@code Mob.checkDespawn} would discard them even when persistent, and the
     * hive would just respawn them. PeacefulStasis stores them instead and puts them back later.
     */
    @Override
    protected boolean shouldDespawnInPeaceful() {
        return false;
    }

    @Override
    public void checkDespawn() {
        var wasAlive = isAlive() && !isRemoved();
        var returnLocation = wasAlive && getType().is(AlienEntityTypeTags.XENOMORPHS)
            ? reserveReturnLocation()
            : null;

        super.checkDespawn();

        if (wasAlive && isRemoved()) {
            onDespawned(returnLocation);
        }
    }

    private void onDespawned(@Nullable HiveLocation returnLocation) {
        // Hive-owned xenomorphs return to their location's reserves when vanilla despawns them, even outside the claim.
        // Feral ones count as strain leaks.
        if (getType().is(AlienEntityTypeTags.XENOMORPHS)) {
            if (ConvoyMemberTracker.returnDespawned(this)) {
                return;
            }
            if (returnLocation != null && returnToHiveLocation(returnLocation)) {
                return;
            }

            RoyalBootstrapLeakRecorder.recordIfEligible(this);
            onStrainLeak();
        }
    }

    private void recordSiegeDamage(LivingEntity attackerEntity) {
        // A leadership duel between empresses feeds no clocks, grudges or attrition.
        if (com.alien.common.gameplay.hive.empress.EndEmpressDuel.isDuelist(attackerEntity.getUUID())) {
            return;
        }
        // Creative and spectator hits don't start territory attrition.
        if (
            attackerEntity instanceof net.minecraft.world.entity.player.Player player
                && (player.isCreative() || player.isSpectator())
        ) {
            return;
        }
        var location = HiveMemberLocationResolver.reserveReturnLocation(this);
        if (location == null || !location.claimedChunks().contains(chunkPosition())) {
            return;
        }
        if (attackerEntity instanceof Alien attackerAlien) {
            var attackerLocation = HiveMemberLocationResolver.reserveReturnLocation(attackerAlien);
            if (
                attackerLocation != null
                    && attackerLocation.lineageFactionId() != null
                    && attackerLocation.lineageFactionId().equals(location.lineageFactionId())
            ) {
                return;
            }
        }
        location.recordCombatDamage(level().getGameTime());
    }

    /** Marks this alien to walk to a vent and fold back into reserves. See {@code reserveReturnMarkedAtTick}. */
    public void markForReserveReturn(long gameTime) {
        this.reserveReturnMarkedAtTick = Math.max(1L, gameTime);
    }

    public boolean isMarkedForReserveReturn() {
        return reserveReturnMarkedAtTick > 0L;
    }

    /**
     * Clears the reserve-return mark, e.g. when a crawl-retreating xenomorph finds room to stand and should fight
     * again. A disband-marked carve worker loses its mark too and lives on as a normal member.
     */
    public void clearReserveReturnMark() {
        this.reserveReturnMarkedAtTick = 0L;
    }

    public long reserveReturnMarkedAtTick() {
        return reserveReturnMarkedAtTick;
    }

    private @Nullable HiveLocation reserveReturnLocation() {
        var ownedLocation = HiveMemberLocationResolver.reserveReturnLocation(this);
        if (ownedLocation != null) {
            return ownedLocation;
        }

        return HiveLocationRegistry.INSTANCE.getByChunk(level().dimension(), chunkPosition());
    }

    private boolean returnToHiveLocation(HiveLocation location) {
        return location.localReserves().addReturningMember(getType(), 1);
    }

    private void onStrainLeak() {
        StrainLeakData.getOrCreate(level())
            .ifSome(strainLeakData -> {
                var alienVariant = getVariant();
                var wasAlienVariantAlreadyPresent = strainLeakData.hasVariant(alienVariant);
                var alienVariantType = AlienVariantTypes.getFor(this);

                if (!(level() instanceof ServerLevel serverLevel)) {
                    return;
                }

                var strainBasedLeakMessage = getStrainLeakMessageForVariant(alienVariant);

                if (strainBasedLeakMessage == null) {
                    return;
                }

                strainLeakData.add(alienVariant, 1);

                if (!wasAlienVariantAlreadyPresent) {
                    announceStrainArrival(serverLevel, alienVariant, strainBasedLeakMessage);
                }
            });
    }

    /** Ticks between containment stillness samples (see ContainmentDetector.sample). */
    private static final int CONTAINMENT_SAMPLE_TICKS = 100;

    @Override
    public void remove(@NotNull RemovalReason removalReason) {
        // Gone for good: its stillness record goes too. Unloads are forgotten by the remove listener in the mod class
        // (unloading calls setRemoved, never this method); the record rides in the saved NBT for the next load.
        if (!level().isClientSide && removalReason.shouldDestroy()) {
            com.alien.common.gameplay.hive.containment.ContainmentDetector.forget(getUUID());
        }

        // Removed from the world alive (e.g. Mob Capturing Tool's remove(KILLED)) counts as dead to the hive, because
        // die() never runs: the seat clears, a successor is crowned, and the grudge fires. A real death has already
        // run die() and is no longer alive here, so nothing runs twice.
        if (
            !level().isClientSide
                && removalReason == RemovalReason.KILLED
                && !isRemoved()
                && isAlive()
                && !isDeadOrDying()
        ) {
            onRemovedAliveTreatAsDeath();
        }

        // Diagnostic for queens vanishing: logs the removal reason and caller stack. Only for a queen that has ticked;
        // other mods create and discard throwaway copies of entity types at startup.
        if (
            !level().isClientSide
                && !isRemoved()
                && tickCount > 0
                && removalReason != RemovalReason.KILLED
                && getType().is(AlienEntityTypeTags.QUEENS)
        ) {
            // Not for a queen that simply died (KILLED).
            if (getTags().contains(com.alien.common.gameplay.hive.location.HiveIdentityReserveUnloadHandler.HANDED_OFF_TAG)) {
                // Handed to a founder convoy: routine, she arrives at her site as herself.
                com.alien.Alien.LOGGER.info(
                    "QUEEN-DIAG {} {} removed reason={} pos={} - handed to a founder convoy",
                    getType().builtInRegistryHolder().key().location(),
                    getUUID(),
                    removalReason,
                    blockPosition()
                );
            } else if (removalReason == RemovalReason.UNLOADED_TO_CHUNK || removalReason == RemovalReason.CHANGED_DIMENSION) {
                // Routine chunk unload: one line, no stack, so it still shows in a timeline.
                com.alien.Alien.LOGGER.info(
                    "QUEEN-DIAG {} {} removed reason={} pos={} - routine unload, should reappear on chunk load",
                    getType().builtInRegistryHolder().key().location(),
                    getUUID(),
                    removalReason,
                    blockPosition()
                );
            } else {
                com.alien.Alien.LOGGER.warn(
                    "QUEEN-DIAG {} {} REMOVED reason={} pos={} difficulty={} persistent={} phase={} - caller stack follows",
                    getType().builtInRegistryHolder().key().location(),
                    getUUID(),
                    removalReason,
                    blockPosition(),
                    level().getDifficulty(),
                    isPersistenceRequired(),
                    this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen
                        ? String.valueOf(queen.getLifecyclePhaseManager().getPhase())
                        : "n/a",
                    new Throwable("QUEEN-DIAG removal stack (not an error)")
                );
            }
        }

        super.remove(removalReason);
        // BLib's faction system cleans up membership when the entity is killed or discarded.
    }

    @Override
    public void die(@NotNull DamageSource damageSource) {
        // Free any egg destination this hauler reserved, so a dead carrier doesn't lock a nursery bed or host.
        if (!level().isClientSide) {
            com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.EggSpotClaims.releaseAll(getUUID());
        }

        // Untrack from its party now, while we know it truly died (not just unloaded).
        if (!level().isClientSide) {
            com.alien.common.gameplay.hive.party.PartyMemberDeath.onDeath(this);
        }
        // Record player kill credit against every lineage this alien belongs to. getKillCredit counts indirect kills as
        // vanilla does.
        if (getType().is(AlienEntityTypeTags.XENOMORPHS)) {
            var killer = getKillCredit();
            if (
                !ConvoyMemberTracker.isRaidMember(this)
                    && killer instanceof ServerPlayer player
                    && level() instanceof ServerLevel serverLevel
            ) {
                // Kills by players the hive ignores count for nothing: neither the lineage's raid-aggro ledger nor the
                // location's combat-respite counter (respite after combatRespiteKillThreshold kills, 40 by default).
                if (!AlienPredicates.isIgnoredByHive(player)) {
                    attributeKillToLineages(player.getUUID(), serverLevel.getGameTime());
                    recordHiveCombatKill(player);
                }
            }
            ConvoyMemberTracker.unregisterKilled(this);
            // Any royal death surrenders the founder seat on the hives she held, so founderId means "has a living
            // queen". The failed-daughter check must run before onRoyalDiedClearFounder(), or a reigning queen reads as
            // landless.
            if (
                level() instanceof ServerLevel daughterDeathLevel
                    && com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.isLandlessDaughter(this)
            ) {
                com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements
                    .announceFailed(daughterDeathLevel, this);
            }
            // Remember which hives she founded before the seat is cleared: the grudge below needs them.
            java.util.Set<com.alien.common.gameplay.hive.id.HiveLocationId> foundedAtDeath = java.util.Set.of();
            if (getType().is(AlienEntityTypeTags.QUEENS)) {
                foundedAtDeath = onRoyalDiedClearFounder();
            }
            // An empress death clears the lineage's empress slot so the next emergence ritual can fire.
            if (getType().is(AlienEntityTypeTags.EMPRESSES)) {
                // Broken Throne advancement: an exiled empress dying on her ruin. Checked before onEmpressDied, since
                // exile has already cleared the lineage's empressId and only her own flag remembers it.
                if (
                    this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress
                        && empress.isExiled()
                        && getKillCredit() instanceof net.minecraft.server.level.ServerPlayer throneBreaker
                ) {
                    com.alien.common.data.AlienAdvancements.BROKEN_THRONE.grant(throneBreaker);
                }
                onEmpressDied();
            }
            // Queen killed by a player: a revenge raid on the killer (no kill count needed, other raid gates apply),
            // and mark her location so the successor targets that player.
            if (
                getType().is(AlienEntityTypeTags.QUEENS)
                    && getKillCredit() instanceof ServerPlayer queenKiller
                    && level() instanceof ServerLevel queenLevel
            ) {
                onQueenKilled(queenKiller, queenLevel, foundedAtDeath);
            }
            // End-style hive: any royal death raises a regent praetorian at the spot, whatever the killer.
            if (
                getType().is(AlienEntityTypeTags.QUEENS)
                    && level() instanceof ServerLevel regentLevel
                    && com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(regentLevel)
            ) {
                com.alien.common.gameplay.hive.lifecycle.EndRegent.onRoyalDied(regentLevel, this);
            }
        }

        super.die(damageSource);
    }

    /**
     * During a leadership duel no xenomorph may attack either duelist except the rival empress. Vanilla checks
     * canAttack before every target, so this covers every AI route. Players aren't bound by it.
     */
    @Override
    public boolean canAttack(@NotNull LivingEntity target) {
        if (
            com.alien.common.gameplay.hive.empress.EndEmpressDuel.isDuelist(target.getUUID())
                && !com.alien.common.gameplay.hive.empress.EndEmpressDuel.isDuelist(getUUID())
        ) {
            return false;
        }
        return super.canAttack(target);
    }

    private void onQueenKilled(
        ServerPlayer killer,
        ServerLevel serverLevel,
        java.util.Set<com.alien.common.gameplay.hive.id.HiveLocationId> foundedAtDeath
    ) {
        var server = serverLevel.getServer();

        // Case A: a captured queen dies mid-recovery. Her only link back is the RescueCampaign holding her UUID: turn
        // it into a revenge raid and clear the campaign so a replacement can be crowned.
        if (convertRescueToRevengeOnDeath(server, killer)) {
            return;
        }

        // Case B: a normal founder queen killed by a player: grudge and revenge raid.
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(getUUID())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }

            // Mark the location she founded for the post-replacement grudge. Her founder seat is already cleared by
            // now, so match on the hives recorded just before that.
            for (var location : lineage.locationsById().values()) {
                if (foundedAtDeath.contains(location.id())) {
                    location.setGrudgePlayerId(killer.getUUID());
                    var lineageFaction = com.alien.Alien.MOD.factions().get(location.lineageFactionId());
                    if (lineageFaction != null && lineageFaction.data() instanceof LineageFactionData ld) {
                        ld.markDirty();
                    }
                }
            }

            com.alien.common.gameplay.hive.convoy.RaidDispatch.onQueenKilled(server, lineage, factionId, killer);
        }
    }

    /**
     * If this dying queen has an open {@link com.alien.common.gameplay.hive.party.RescueCampaign}, turns it into a
     * revenge raid from her original hive, stamps the grudge and clears the campaign. Returns true if it did.
     */
    private boolean convertRescueToRevengeOnDeath(net.minecraft.server.MinecraftServer server, ServerPlayer killer) {
        for (var factionId : new java.util.ArrayList<>(com.alien.Alien.MOD.factions().getAllIds())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            for (var location : lineage.locationsById().values()) {
                var campaign = location.rescueCampaign();
                if (campaign == null || !getUUID().equals(campaign.queenUuid())) {
                    continue;
                }

                // The revenge raid skips the kill count (other raid gates still apply); the grudge makes the
                // replacement target them too.
                location.setGrudgePlayerId(killer.getUUID());
                location.setRescueCampaign(null);
                lineage.markDirty();
                com.alien.common.gameplay.hive.convoy.RaidDispatch.onQueenKilled(server, lineage, factionId, killer);
                com.alien.Alien.LOGGER.info(
                    "Hive: recovery converted to revenge — captured queen {} killed by {}; {} rescue attempts had failed",
                    getUUID(),
                    killer.getUUID(),
                    campaign.attemptsFailed()
                );
                return true;
            }
        }
        return false;
    }

    /**
     * A third party removed this alien while it was alive: runs the hive bookkeeping {@code die} would have, but no
     * loot, limbs or advancements. The revenge raid needs kill credit or, failing that, a recent territory visitor.
     */
    private void onRemovedAliveTreatAsDeath() {
        if (!getType().is(AlienEntityTypeTags.XENOMORPHS)) {
            return;
        }

        com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.EggSpotClaims.releaseAll(getUUID());
        com.alien.common.gameplay.hive.party.PartyMemberDeath.onDeath(this);
        ConvoyMemberTracker.unregisterKilled(this);

        // A daughter pocketed en route has failed just as if killed. Above the founder-clear for the same ordering
        // reason.
        if (
            level() instanceof ServerLevel abductedDaughterLevel
                && com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.isLandlessDaughter(this)
        ) {
            com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements
                .announceFailed(abductedDaughterLevel, this);
        }

        java.util.Set<com.alien.common.gameplay.hive.id.HiveLocationId> foundedAtDeath = java.util.Set.of();
        if (getType().is(AlienEntityTypeTags.QUEENS)) {
            foundedAtDeath = onRoyalDiedClearFounder();
        }

        if (getType().is(AlienEntityTypeTags.EMPRESSES)) {
            onEmpressDied();
        }

        if (getType().is(AlienEntityTypeTags.QUEENS) && level() instanceof ServerLevel abductedLevel) {
            var abductor = getKillCredit() instanceof ServerPlayer credited
                ? credited
                : recentTerritoryVisitor(abductedLevel);

            if (abductor != null) {
                onQueenKilled(abductor, abductedLevel, foundedAtDeath);
            }
        }

        com.alien.Alien.LOGGER.info(
            "Hive: {} {} was removed from the world ALIVE (reason=KILLED) - treated as a death so the hive can move on",
            getType().builtInRegistryHolder().key().location(),
            getUUID()
        );
    }

    /**
     * Fallback blame for a royal who vanished without kill credit: the most recent player seen in the territory (from
     * {@code HiveTerritoryAggroTask.recordVisitors}), only if seen within the witness window and still online.
     */
    private @Nullable ServerPlayer recentTerritoryVisitor(ServerLevel level) {
        var location = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.getByChunk(
            level.dimension(),
            new net.minecraft.world.level.ChunkPos(blockPosition())
        );

        if (location == null) {
            return null;
        }

        var now = level.getGameTime();
        ServerPlayer best = null;
        var bestTick = Long.MIN_VALUE;

        for (var visit : location.territoryVisits().entrySet()) {
            if (now - visit.getValue() > ABDUCTION_WITNESS_WINDOW_TICKS || visit.getValue() <= bestTick) {
                continue;
            }

            if (level.getServer().getPlayerList().getPlayer(visit.getKey()) instanceof ServerPlayer witness) {
                best = witness;
                bestTick = visit.getValue();
            }
        }

        return best;
    }

    /** How recently a player must have been seen in the territory to be blamed for a royal vanishing (30 seconds). */
    private static final long ABDUCTION_WITNESS_WINDOW_TICKS = 600L;

    /**
     * Clears this royal's founder seat on every hive of every lineage she belonged to, wherever she died. Returns the
     * hives whose seat she held.
     */
    private java.util.Set<com.alien.common.gameplay.hive.id.HiveLocationId> onRoyalDiedClearFounder() {
        var founded = new java.util.HashSet<com.alien.common.gameplay.hive.id.HiveLocationId>();
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(getUUID())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            for (var location : lineage.locationsById().values()) {
                if (getUUID().equals(location.founderId())) {
                    founded.add(location.id());
                    location.setFounderId(null);
                    com.alien.Alien.LOGGER.info(
                        "Hive: royal {} died - location {} is now queenless",
                        getUUID(),
                        location.id()
                    );
                }
            }
            lineage.markDirty();
        }
        return founded;
    }

    private void onEmpressDied() {
        // Vacate her seat first, whatever lineage she still belongs to: a seat left naming a dead empress makes
        // ForcedEmpressFounding treat the rightful heir as an intruder forever. Safe: promoteNextEmpress works off the
        // pretender list and never reads the seat. The setter marks nothing and BLib only saves dirty faction data, so
        // mark the owning lineage, or an exiled empress's seat comes back after a restart.
        for (var location : com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.all()) {
            if (getUUID().equals(location.sittingEmpressId())) {
                location.setSittingEmpressId(null);
                var owner = com.alien.Alien.MOD.factions().get(location.lineageFactionId());
                if (owner != null && owner.data() instanceof LineageFactionData ownerLineage) {
                    ownerLineage.markDirty();
                }
            }
        }

        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(getUUID())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }

            if (getUUID().equals(lineage.empressId()) && lineage.promoteNextEmpress()) {
                com.alien.Alien.LOGGER.info(
                    "Hive: sovereign empress {} died - the next-oldest empress of {} inherits",
                    getUUID(),
                    factionId
                );
                continue;
            }

            // She was a rival, not the ruler: drop her from the line of succession and leave the throne alone.
            if (!getUUID().equals(lineage.empressId())) {
                lineage.removePretender(getUUID());
                continue;
            }

            if (getUUID().equals(lineage.empressId())) {
                lineage.setEmpressId(null);
                lineage.setPendingEmpressSeatId(null);

                // Killing her has to buy something: without the cooldown the next scan crowns a successor at once.
                var server = level().getServer();
                if (server != null) {
                    var cooldown = HiveLocationRegistry.INSTANCE.config().empressCrowningCooldownTicks();
                    lineage.setEmpressCooldownUntilTick(server.overworld().getGameTime() + cooldown);
                }
            }
            com.alien.Alien.LOGGER.info(
                "Hive: empress {} died — lineage {} has {} location(s); empress slot cleared",
                getUUID(),
                factionId,
                lineage.locationsById().size()
            );
        }
    }

    private void attributeKillToLineages(java.util.UUID playerId, long currentTick) {
        var aggroWindow = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.config().raidAggroWindowTicks();
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(getUUID())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            lineage.recordKillByPlayer(playerId, currentTick, aggroWindow);
        }
    }

    private void recordHiveCombatKill(ServerPlayer player) {
        var location = HiveMemberLocationResolver.reserveReturnLocation(this);
        if (location == null) {
            location = HiveLocationRegistry.INSTANCE.getByChunk(level().dimension(), chunkPosition());
        }
        if (location == null || !location.isAlive()) {
            return;
        }

        location.recordCombatKill(player.blockPosition(), HiveLocationRegistry.INSTANCE.config());
        var faction = com.alien.Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            lineage.markDirty();
        }
    }

    /**
     * Notes that {@code player} was hostile to a member of this alien's home location now. Feeds
     * {@code HiveTerritoryAggroTask}'s intrusion dwell tracking, which starts the retribution campaign.
     */
    private void recordAttackByPlayer(ServerPlayer player) {
        if (!(level() instanceof ServerLevel serverLevel)) {
            return;
        }
        var location = HiveMemberLocationResolver.reserveReturnLocation(this);
        if (location == null) {
            location = HiveLocationRegistry.INSTANCE.getByChunk(level().dimension(), chunkPosition());
        }
        if (location == null || !location.isAlive()) {
            return;
        }

        var campaign = location.attackCampaigns()
            .computeIfAbsent(
                player.getUUID(),
                $ -> new com.alien.common.gameplay.hive.party.AttackCampaign()
            );
        campaign.setLastHostileTick(serverLevel.getGameTime());
    }

    /**
     * Announces a strain's arrival to the whole world, with its sound played at each player so everyone hears it.
     * Public because irradiated is announced from {@code NukeConversion} on every conversion; the others fire once.
     */
    public static void announceStrainArrival(ServerLevel serverLevel, AlienVariant alienVariant, String message) {
        var variantType = AlienVariantTypes.getFor(alienVariant);
        var sound = strainArrivalSound(alienVariant);

        for (var player : serverLevel.players()) {
            player.sendSystemMessage(
                Component.literal(message).withStyle(variantType.chatColor(), ChatFormatting.ITALIC)
            );

            serverLevel.playSound(
                null,
                player.getX(),
                player.getY(),
                player.getZ(),
                sound,
                net.minecraft.sounds.SoundSource.HOSTILE,
                1.0F,
                1.0F
            );
        }
    }

    /** One signature sound per strain. */
    private static net.minecraft.sounds.SoundEvent strainArrivalSound(AlienVariant alienVariant) {
        return com.alien.common.data.AlienVariantTypes.getFor(alienVariant).traits().arrivalSound().get();
    }

    // TODO: Use level-specific phrasing here.
    private @Nullable String getStrainLeakMessageForVariant(AlienVariant alienVariant) {
        // Null for irradiated: it isn't a leak (it is made from an existing hive) and announces on every conversion,
        // from NukeConversion.
        return com.alien.common.data.AlienVariantTypes.getFor(alienVariant).traits().leakMessage();
    }

    /**
     * NBT key for {@link #hostBorn}. Not in {@code GrowthManager.TRANSITION_NBT_KEY_BLACKLIST}, so it carries through
     * every growth step.
     */
    private static final String NBT_HOST_BORN = "avp_host_born";

    /** True if this line began inside a host (chestburst), not out of a reserve bank. */
    private boolean hostBorn;

    public boolean isHostBorn() {
        return hostBorn;
    }

    public void setHostBorn(boolean hostBorn) {
        this.hostBorn = hostBorn;
    }

    /**
     * The stillness anchor read from this alien's save, held until it is added to the world (see
     * {@link #applyPendingContainmentAnchor}). Server only, not saved itself.
     */
    private @org.jetbrains.annotations.Nullable CompoundTag pendingContainmentAnchor;

    /** Called when the alien enters a level: its saved stillness anchor now goes into the containment map. */
    public void applyPendingContainmentAnchor() {
        if (pendingContainmentAnchor != null && !level().isClientSide) {
            com.alien.common.gameplay.hive.containment.ContainmentDetector.restore(this, pendingContainmentAnchor);
            pendingContainmentAnchor = null;
        }
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);

        // A resonator sleeper saved mid-sleep wakes on load: its noAi was the sleep's.
        if (compoundTag.getBoolean(NBT_RESONANCE_SLEPT)) {
            setNoAi(false);
        }

        hiveManager.load(compoundTag);
        moltingManager.load(compoundTag);
        this.hostBorn = compoundTag.getBoolean(NBT_HOST_BORN);
        // Server only: the client never judges containment. Held until the alien is in the world, so a save loaded only
        // to be measured (a jar check) or re-keyed (a jar release) leaves nothing in the map.
        if (!level().isClientSide) {
            this.pendingContainmentAnchor = com.alien.common.gameplay.hive.containment.ContainmentDetector.readAnchor(compoundTag);
        }

        if (compoundTag.contains(NBT_HOST_TYPE)) {
            // tryParse: a broken name must not stop the alien loading. A host type whose mod is not installed is
            // dropped.
            var resourceLocation = ResourceLocation.tryParse(compoundTag.getString(NBT_HOST_TYPE));

            if (resourceLocation != null) {
                BuiltInRegistries.ENTITY_TYPE.getOptional(resourceLocation)
                    .ifPresent(savedHostType -> this.hostTypeOption = Option.some(savedHostType));
            }
        }
        this.convoyMembership = loadConvoyMembership(compoundTag);
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);

        // Gravity turned off by a climb is not hers to keep: the climb is not saved, so she would float after a reload.
        if (!com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController.noGravityToSave(this)) {
            compoundTag.remove("NoGravity");
        }

        if (isResonanceAsleep()) {
            compoundTag.putBoolean(NBT_RESONANCE_SLEPT, true);
        }

        hiveManager.save(compoundTag);
        moltingManager.save(compoundTag);
        compoundTag.putBoolean(NBT_HOST_BORN, hostBorn);
        if (!level().isClientSide) {
            com.alien.common.gameplay.hive.containment.ContainmentDetector.save(this, compoundTag, pendingContainmentAnchor);
        }

        hostTypeOption.ifSome(hostType -> {
            var resourceLocation = BuiltInRegistries.ENTITY_TYPE.getKey(hostTypeOption.unwrap());
            compoundTag.putString(NBT_HOST_TYPE, resourceLocation.toString());
        });
        if (convoyMembership != null) {
            var convoyTag = new CompoundTag();
            convoyTag.putString("LineageFactionId", convoyMembership.lineageFactionId().toString());
            convoyTag.putUUID("ConvoyId", convoyMembership.convoyId().value());
            compoundTag.put(NBT_CONVOY_MEMBERSHIP, convoyTag);
        }
    }

    private @Nullable ConvoyMembership loadConvoyMembership(CompoundTag compoundTag) {
        if (compoundTag.contains(NBT_CONVOY_MEMBERSHIP)) {
            var convoyTag = compoundTag.getCompound(NBT_CONVOY_MEMBERSHIP);
            return loadConvoyMembershipTag(convoyTag);
        }
        if (compoundTag.contains(NBT_RAID_MEMBERSHIP)) {
            var raidTag = compoundTag.getCompound(NBT_RAID_MEMBERSHIP);
            return loadConvoyMembershipTag(raidTag);
        }
        if (compoundTag.contains(NBT_LEGACY_CONVOY_MEMBERSHIP)) {
            var convoyTag = compoundTag.getCompound(NBT_LEGACY_CONVOY_MEMBERSHIP);
            return loadConvoyMembershipTag(convoyTag);
        }
        if (compoundTag.contains(NBT_LEGACY_RAID_MEMBERSHIP)) {
            var raidTag = compoundTag.getCompound(NBT_LEGACY_RAID_MEMBERSHIP);
            return loadConvoyMembershipTag(raidTag);
        }
        return null;
    }

    private @Nullable ConvoyMembership loadConvoyMembershipTag(CompoundTag membershipTag) {
        if (!membershipTag.contains("LineageFactionId")) {
            return null;
        }
        if (membershipTag.hasUUID("ConvoyId")) {
            return new ConvoyMembership(
                ResourceLocation.parse(membershipTag.getString("LineageFactionId")),
                new ConvoyId(membershipTag.getUUID("ConvoyId"))
            );
        }
        if (membershipTag.hasUUID("RaidId")) {
            return new ConvoyMembership(
                ResourceLocation.parse(membershipTag.getString("LineageFactionId")),
                new ConvoyId(membershipTag.getUUID("RaidId"))
            );
        }
        return null;
    }

    public MoltingManager getMoltingManager() {
        return moltingManager;
    }

    public GeneManagerProxy getGeneManager() {
        return GeneManagerProxy.getOrCreate(this);
    }

    public HiveManager getHiveManager() {
        return hiveManager;
    }

    public @Nullable ConvoyMembership convoyMembership() {
        return convoyMembership;
    }

    public void setConvoyMembership(ConvoyMembership convoyMembership) {
        this.convoyMembership = convoyMembership;
    }

    public void clearConvoyMembership() {
        this.convoyMembership = null;
    }

    public @Nullable com.alien.common.gameplay.hive.party.PartyMembership partyMembership() {
        return partyMembership;
    }

    public void setPartyMembership(com.alien.common.gameplay.hive.party.PartyMembership partyMembership) {
        this.partyMembership = partyMembership;
    }

    public void clearPartyMembership() {
        this.partyMembership = null;
    }

    public Option<EntityType<?>> getHostType() {
        return hostTypeOption;
    }

    public int getLastHurtTimeInTicks() {
        return lastHurtTimeInTicks;
    }

    public MovementAnalyzer getMovementAnalyzer() {
        return movementAnalyzer;
    }

    public void setHostType(EntityType<?> hostType) {
        this.hostTypeOption = Option.some(hostType);
    }

    private static final ResourceLocation aberrantDebuff = com.alien.Alien.MOD.resources().createLocation("aberrant_debuff");

    private static final ResourceLocation predalienBuff = com.alien.Alien.MOD.resources().createLocation("predalien_buff");

    private static final ResourceLocation irradiatedBuff = com.alien.Alien.MOD.resources().createLocation("irradiated_buff");

    private static final ResourceLocation empressBuff = com.alien.Alien.MOD.resources().createLocation("empress_buff");

    /**
     * How often the empress-influence membership walk runs. Phased by entity id so a wave spawned on one tick doesn't
     * all walk on the same tick.
     */
    private static final int EMPRESS_BUFF_RECHECK_TICKS = 40;

    /**
     * Strain buffs, with current health scaled by the change in max health. A fresh spawn stays at full; a wounded
     * alien keeps the same fraction, whether the maximum went up (irradiated) or down (aberrant).
     */
    private void applyDynamicAttributes() {
        var maxHealthBefore = getMaxHealth();

        applyVariantBuffs();

        // Only true on the tick a modifier lands; applyBuff is guarded by hasModifier.
        var maxHealthAfter = getMaxHealth();
        if (maxHealthAfter != maxHealthBefore && maxHealthBefore > 0.0F) {
            setHealth(getHealth() * (maxHealthAfter / maxHealthBefore));
        }
    }

    private static final ResourceLocation netherBuff = com.alien.Alien.MOD.resources().createLocation("nether_buff");

    /**
     * Which settings the bonuses were last worked out from; rechecked only when the strain settings or mob stats
     * change.
     */
    private int bonusGeneration = Integer.MIN_VALUE;

    private void applyVariantBuffs() {
        // Server only: the percentages come from the server's config, and attributes reach the client via vanilla sync.
        if (level().isClientSide()) {
            return;
        }

        var generation = com.alien.common.config.AlienStrainConfig.generation() * 31 + com.blib.api.common.settings.v1.MobStats
            .generation();
        var refresh = generation != bonusGeneration;
        bonusGeneration = generation;

        // Predalien is a caste buff, so it stacks with any strain. Buffs add base x percentage, so they sum rather than
        // compound (predalien +50% and irradiated +20% = 1.7x). Percentages come from the strain settings.
        if (getType().is(AlienEntityTypeTags.PREDALIENS)) {
            applyBuffs(com.alien.common.config.AlienStrainConfig.predalien(), predalienBuff, refresh);
        }

        if (isAberrant()) {
            applyBuffs(com.alien.common.config.AlienStrainConfig.aberrant(), aberrantDebuff, refresh);
        } else if (isIrradiated()) {
            applyBuffs(com.alien.common.config.AlienStrainConfig.irradiated(), irradiatedBuff, refresh);
        } else if (isNetherAfflicted()) {
            // Nether has a setting too, 0 by default.
            applyBuffs(com.alien.common.config.AlienStrainConfig.nether(), netherBuff, refresh);
        }

        // Empress influence: a third axis that stacks with strain and caste, summed against base like the others. The
        // only removable buff (she dies, is exiled, or the hive leaves her lineage); health rescales either way.
        if ((tickCount + getId()) % EMPRESS_BUFF_RECHECK_TICKS == 0) {
            if (isUnderEmpressInfluence()) {
                applyBuffs(com.alien.common.config.AlienStrainConfig.empress(), empressBuff, true);
            } else {
                removeBuff(Attributes.MAX_HEALTH, empressBuff);
                removeBuff(Attributes.ATTACK_DAMAGE, empressBuff);
                removeBuff(Attributes.ARMOR, empressBuff);
                removeBuff(Attributes.ARMOR_TOUGHNESS, empressBuff);
            }
        }
    }

    private void applyBuffs(double percentage, ResourceLocation resourceLocation, boolean refresh) {
        applyBuff(Attributes.MAX_HEALTH, percentage, resourceLocation, refresh);
        applyBuff(Attributes.ATTACK_DAMAGE, percentage, resourceLocation, refresh);
        applyBuff(Attributes.ARMOR, percentage, resourceLocation, refresh);
        applyBuff(Attributes.ARMOR_TOUGHNESS, percentage, resourceLocation, refresh);
    }

    /**
     * Adds a bonus as a share of the base. With {@code refresh}, a changed percentage replaces the modifier and 0%
     * removes it.
     */
    private void applyBuff(Holder<Attribute> attribute, double percentage, ResourceLocation resourceLocation, boolean refresh) {
        var instance = getAttributes().getInstance(attribute);

        if (instance == null) {
            return;
        }

        var existing = instance.getModifier(resourceLocation);

        if (existing != null && !refresh) {
            return;
        }

        if (percentage == 0.0) {
            if (existing != null) {
                instance.removeModifier(resourceLocation);
            }

            return;
        }

        var amount = com.blib.api.common.settings.v1.MobStats.effectiveBase(this, attribute) * percentage;

        if (existing != null && Math.abs(existing.amount() - amount) < 1.0E-6) {
            return;
        }

        instance.addOrReplacePermanentModifier(new AttributeModifier(resourceLocation, amount, AttributeModifier.Operation.ADD_VALUE));
    }

    /**
     * Whether this alien belongs to a hive under empress influence, by membership rather than position, so raids keep
     * the buff beyond their border.
     */
    private boolean isUnderEmpressInfluence() {
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(getUUID())) {
            if (!com.alien.common.gameplay.hive.id.HiveLocationIds.isHiveLocationId(factionId)) {
                continue;
            }
            var location = HiveLocationRegistry.INSTANCE.get(
                com.alien.common.gameplay.hive.id.HiveLocationId.of(factionId)
            );
            if (location != null && location.isEmpressInfluenced()) {
                return true;
            }
        }
        return false;
    }

    /** The mirror of {@link #applyBuff}, for buffs that can be revoked (the empress buff). */
    private void removeBuff(Holder<Attribute> attribute, ResourceLocation resourceLocation) {
        var instance = getAttributes().getInstance(attribute);

        if (instance == null || !instance.hasModifier(resourceLocation)) {
            return;
        }

        instance.removeModifier(resourceLocation);
    }

    public static AttributeSupplier.Builder createAlienAttributes() {
        return Monster.createMonsterAttributes();
    }
}
