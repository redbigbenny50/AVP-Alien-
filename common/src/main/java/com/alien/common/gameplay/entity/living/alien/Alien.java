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

    /** Chance, per three-second fallout tick, that an alien standing in the nuked biome is irradiated. */
    private static final int IRRADIATION_CHANCE_PERCENT = 10;

    private static final String NBT_HOST_TYPE = "hostType";

    private static final String NBT_CONVOY_MEMBERSHIP = "HiveConvoyMembership";

    private static final String NBT_RAID_MEMBERSHIP = "HiveRaidMembership";

    private static final String NBT_LEGACY_CONVOY_MEMBERSHIP = "Hive2ConvoyMembership";

    private static final String NBT_LEGACY_RAID_MEMBERSHIP = "Hive2RaidMembership";

    // Idle pathing uses 0.5x speed and pursuit uses 1.1x; 0.8x splits the two for animation.
    private static final double RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER = 0.8D;

    /**
     * Dec 4 - the run threshold for a caste whose walk and run clips are played at the body's real speed
     * (XenomorphPlantedLimbs.pace): drone, warrior, runner, prowler, burster, spitter, boiler, praetorian.
     * <p>
     * [stated] players "describe the walk without the feet as a slide", and "adjust these so the animations and speed
     * match". Measured: at 0.8 a drone kept its WALK clip up to 5 blocks a second - three times the 1.66 the clip's
     * feet cover, and faster than its RUN clip's own 4.4 - so ordinary travel (4.3 blocks a second) slid along on a
     * stroll. (The note above took ground speed to rise in step with the speed a task asks for; it rises with its
     * square, so "1.0" travel never reached 0.8.) At 0.45 the run clip takes over at 2.8 blocks a second for a drone,
     * 3.4 for a praetorian: where the walk clip would have to be played about 1.7 times too fast and the run clip about
     * 0.6 times, both inside what the animator may do.
     * </p>
     * <p>
     * ⚠ ANIMATION ONLY. This picks which clip the client plays; it changes nothing about how fast anything moves.
     * </p>
     */
    protected static final double PACED_RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER = 0.45D;

    /**
     * Drop-out fraction for the run gait. The run/walk decision used a single raw threshold, so an alien travelling
     * near it flipped state several times a second - and every flip restarts the animation track into its transition,
     * so neither gait ever advanced. That is what froze the drone's legs while it was digging (start-stop carve work
     * sits right on the threshold), and it makes every alien's walk/run transition stutter. Enter the run gait at the
     * full threshold, but keep it until speed falls to this fraction of it.
     */
    private static final double RUN_ANIMATION_EXIT_THRESHOLD_FACTOR = 0.7D;

    public final DataAccessor<Boolean> hasTarget;

    public final DataAccessor<Boolean> isPoisoned;

    public final DataAccessor<Boolean> isWithered;

    /** See {@link #getRescueChannelProgress()}. */
    public final DataAccessor<Float> rescueChannelProgress;

    /** Born of an irradiated host - see {@code AlienDataSyncKeys.ALIEN_IS_BOILER_DESTINED}. */
    public final DataAccessor<Boolean> isBoilerDestined;

    /** [stated] Oct 21 - the host blood it was born covered in, and how long it has left. See setBirthBlood. */
    public final DataAccessor<Integer> birthBlood;

    public final DataAccessor<Integer> birthBloodTicks;

    /** [stated] Oct 21 - the birth blood dries and fades away over two minutes. */
    public static final int BIRTH_BLOOD_TICKS = 2 * 60 * 20;

    /** [stated] Oct 20 - asleep in a resonator's field. See Resonance. */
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
     * How long the movement flag is held after the last tick that actually covered ground.
     * <p>
     * Four ticks - a fifth of a second. The measured flip-flop was every one to two ticks, so three was cutting it
     * fine; this leaves margin without a real stop reading as late.
     * </p>
     * <p>
     * ⚠ ANIMATION ONLY. The single behavioural reader is the spitter's posture choice, which was being flipped by the
     * same stalled ticks and is steadied by this rather than harmed.
     * </p>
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

    /**
     * Dec 6 - the saved host type's name when it is not a mob right now (a marine with avp_human removed, or any other
     * mod's mob). It is saved back as it was, so one launch without that mod does not turn the alien's host into the
     * default for good. Cleared as soon as a real host type is set.
     */
    private @Nullable String unreadHostType;

    private @Nullable ConvoyMembership convoyMembership;

    private @Nullable com.alien.common.gameplay.hive.party.PartyMembership partyMembership;

    private int lastHurtTimeInTicks;

    /**
     * Game time at which this alien was told to walk to a vent and fold into its hive's reserves (0 = not marked).
     * TRANSIENT by design: if the chunk unloads or the server restarts mid-walk, the mark is simply lost and the alien
     * carries on as an ordinary member - a harmless fallback, never a leak. Set by CarveWorkers.disband; consumed by
     * BroodBankTask, which routes marked aliens to the nearest vent and returns them IDENTITY-INTACT.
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
    }

    public abstract @Nullable EntityType<? extends Alien> getTypeForVariant(AlienVariant alienVariant);

    protected abstract float getHealthRegenPerSecond();

    /**
     * ⭐⭐ A CRAWLING ALIEN IS SHORTER. [stated] "so wait while its crawling it still has a 5 tall hitbox how does that
     * make sense? the hitbox should move with the body... its about 2.6 blocks tall when its crawling."
     * <p>
     * ⚠⚠ NOTHING SHRANK THE BOX BEFORE THIS, and it caused two separate faults on every tall caste. A harbinger, queen
     * and empress are all 5.5 blocks standing, so {@code isTightSpace} put them into a permanent crawl indoors - while
     * they still occupied a 5.5-tall collision box:
     * </p>
     * <ul>
     * <li>STEPPING UP FAILED. {@code maxUpStep} of 1.5 is ample for a one-block rise, but the step only succeeds if the
     * destination can FIT the box. Under a corridor ceiling there was nowhere to go, so they wedged and needed blocks
     * broken out - [stated] "its like their getting stuck in the ground and we have to break some blocks".</li>
     * <li>THEY COULD NOT SEE. Line of sight traces from EYE HEIGHT, about 5 blocks up on a 5.5-tall body - inside the
     * ceiling of a 3-tall corridor. The harbinger was not short-sighted, it was looking out of solid rock, which is why
     * [stated] "the tester had to get close to it for it to attack them" while FOLLOW_RANGE was a normal 35 on every
     * caste.</li>
     * </ul>
     * <p>
     * ⚠ WIDTH IS DELIBERATELY UNCHANGED. A prone body is not narrower - it is the same animal lying down - and
     * shrinking the width would let a crawling alien slip through gaps its standing form cannot.
     * </p>
     * <p>
     * ⚠ GROWING BACK IS SAFE BECAUSE OF WHO DECIDES. {@code isTightSpace} measures against the caste's STANDING height
     * from its entity TYPE, not from these live dimensions - so the box shrinking can never trick it into standing up
     * somewhere it does not fit, and a leg-forced crawl never stands at all.
     * </p>
     */
    public static final float CRAWL_HEIGHT_SCALE = 0.5F;

    // ⚠ getDefaultDimensions, NOT getDimensions - LivingEntity marks getDimensions FINAL, and this is the hook it
    // calls through to. Overriding here also means the sleeping/pose handling above us keeps working.
    /** Nov 10 - the widest a body is while climbing; BLib plans climbing cells with the same width. */
    private static final float CLIMB_WIDTH = (float) com.blib.api.common.pathfinding.v1.evaluator.UnifiedTerrainEvaluator.CLIMB_BODY_WIDTH;

    @Override
    protected @NotNull EntityDimensions getDefaultDimensions(@NotNull Pose pose) {
        var dimensions = super.getDefaultDimensions(pose);

        // Nov 9 - THE SLIM CLIMBING BOX. Under a ceiling, or slipping off a wall into a low opening, a climbing body
        // lies
        // flat: crawl height, same width, exactly like the crawl below. The box then sits against the ceiling where the
        // body is drawn instead of hanging two blocks under it, and fits the gaps the body visibly fits. BLib sets the
        // flag and refreshes the box; it only stands the body back up where the standing box fits.
        // Nov 10 - ON A WALL THE BODY IS NARROW. Lesson from AzureCortex (Ovomorphosis): a climber is pressed flat to
        // the face, and BLib now plans every climbing cell with a body at most 0.6 wide - which is what gets it past
        // stair lips, sills and door frames. The live box narrows to the same width while it holds on, so it fits where
        // its route goes. Height is unchanged on a wall (the upright ruling); under a ceiling the flat box below
        // applies.
        if (
            this instanceof com.blib.api.common.pathfinding.v1.movement.PathSurfaceClimber climber
                && climber.blib$getSurfaceClimbState() != null
                && climber.blib$getSurfaceClimbState().isAttached()
        ) {
            // Narrowed exactly when BLib's plan narrows it: a xenomorph whose PATH body fits one block (its route is
            // planned with the slim width); a large one (path width 2 or more: queens, empresses) keeps its width. Any
            // other climber (the facehugger) by its own size. getConfig() is null during construction - full width
            // then.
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

        if (!(this instanceof Xenomorph xenomorph) || !xenomorph.getCrawlingManager().isCrawling()) {
            return dimensions;
        }

        // scale(width, height) - 1.0 on width keeps the footprint, so only the height comes down.
        return dimensions.scale(1.0F, CRAWL_HEIGHT_SCALE);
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
     * ⭐⭐ The visible progress of this xenomorph's attempt to revive a downed royal.
     * <p>
     * [stated] "better yet have a bar above their head when they do it that fills. so you can see them attempting."
     * Driven by {@code QueenIncapacitationManager}; drawn by the entity renderer.
     * </p>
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
        // ⭐⭐⭐ A DOWNED ROYAL DOES NOT HEAL. Reported as "incapacitated empress cant be killed - its actually just..
        // healing", and that is exactly what was happening.
        //
        // ⚠⚠ THE TWO CONDITIONS BELOW ARE BOTH SATISFIED BY BEING DOWN. goDown() sets the target to null and takes
        // her AI, so ten seconds after the last blow she starts regenerating from 1 HP - and because damage while
        // down was being absorbed by the incapacitation bar rather than her health, nothing ever interrupted it. She
        // healed faster than she could be finished, which reads as invincible because it is.
        if (
            this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal royal
                && royal.isIncapacitated()
        ) {
            return false;
        }

        var requiredTicksAfterHurtToHeal = 10 * 20;
        return this.getTarget() == null && tickCount > getLastHurtByMobTimestamp() + requiredTicksAfterHurtToHeal;
    }

    @Override
    public void setTarget(@Nullable LivingEntity livingEntity) {
        // KIN MERCY, enforced at the door rather than only in the sensors. The targeting pipeline already refuses a
        // helpless same-strain queen, but every sensor check in the world is worthless against a direct setTarget:
        // convoy dispatch, hive territory aggro and CryForHelpListener.retargetIfPossible all hand a target straight
        // to a mob, and that last one copies whatever the crier was already fighting onto a newly summoned defender.
        // A chained queen reaching a defender that way would be clawed by her own kin with nothing to stop it.
        if (
            livingEntity != null
                && (AlienPredicates.isHelplessKinQueen(this, livingEntity)
                    || AlienPredicates.isHelplessQueenStrikingKin(this, livingEntity)
                    // ⚠ Her own lineage never aims at her, helpless or not - see isOwnLineageQueen. A queen from
                    // ANOTHER lineage is untouched by this and remains fair game.
                    || AlienPredicates.isOwnLineageQueen(this, livingEntity)
                    // Nov 7 - Cameron: no strain targets him, by any route (CameronsFolly).
                    || com.alien.common.gameplay.entity.living.alien.ovipositor.CameronsFolly.isCameron(livingEntity))
        ) {
            return;
        }

        // CREATIVE AND SPECTATOR ARE NOT QUARRY. [stated] "creative players shouldnt be targeted by the
        // birthraids spectator either."
        //
        // Enforced HERE for the same reason kin mercy is: the hive hands targets out through half a dozen direct
        // setTarget paths - raid dispatch, convoy interception, territory aggro, CryForHelpListener retargeting -
        // and guarding any one of them leaves the others open. Every other hive system already skips these
        // players (HiveTerritoryAggroTask, ConvoyInterception, HiveBreachRepair, RescueCampaignTask), so this is
        // making an existing stance uniform rather than introducing a new one.
        if (livingEntity instanceof Player player && (player.isCreative() || player.isSpectator())) {
            return;
        }

        super.setTarget(livingEntity);
        // Hive: the per-location boss bar auto-adds in-range players via HiveLocationBossBar.updateTrackingPlayers
        // every 20 ticks; no manual track-on-target hook needed.
    }

    public AlienVariant getVariant() {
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
        // ⭐ ONLY WHEN THE ANSWER CHANGES. This ran every tick on every alien and rewrote up to SEVEN malus entries
        // each time, for a value that changes only when the alien becomes (or stops being) nether-afflicted - which
        // is rare and event-driven. On a populated server that was tens of thousands of pointless map writes a
        // second. Nothing else in the mod writes these maluses, so the cached answer cannot go stale behind us.
        //
        // ⚠ Nullable on purpose, so the FIRST call always applies - including after a reload.
        var afflicted = isNetherAfflicted();

        if (appliedNetherAfflictionMalus != null && appliedNetherAfflictionMalus == afflicted) {
            return;
        }

        appliedNetherAfflictionMalus = afflicted;

        // ⭐⭐⭐ NEVER ROUTE ONTO POINTED DRIPSTONE. Applies to EVERY variant, so it sits above the nether split.
        //
        // ⚠⚠ A KNOWN PROBLEM THAT WAS ONLY EVER FIXED FOR OUR OWN BLOCK. AnchorBlock overrides isPathfindable to
        // false with the comment "so mobs route around it instead of climbing onto the partial block and getting
        // stuck oscillating on top (THE WAY THEY DO ON STALAGMITES)". The stalagmites themselves were never
        // addressed - and we cannot override isPathfindable on a vanilla block, so the malus is the equivalent lever.
        //
        // ⭐ DAMAGE_CAUTIOUS is vanilla's path type for pointed dripstone. NEGATIVE means the node is never offered
        // as a neighbour at all (see the sign explanation below) - not merely expensive, which for a hazard they can
        // climb onto would be no protection.
        //
        // ⚠ THIS ONLY COVERS ROUTING. A runner that CLIMBS a wall or falls onto a tip is not pathing there, so this
        // reduces the problem rather than ending it. Worth watching whether they still perch after this.
        setPathfindingMalus(PathType.DAMAGE_CAUTIOUS, -1.0F);

        if (afflicted) {
            setPathfindingMalus(PathType.LAVA, 0.0F);
            setPathfindingMalus(PathType.DANGER_FIRE, 0.0F);
            setPathfindingMalus(PathType.DAMAGE_FIRE, 0.0F);
        } else {
            // Hard-avoid lava/fire for non-Nether aliens.
            //
            // The SIGN is the whole story here, and it is the opposite of what it looks like. In
            // WalkNodeEvaluator a path type is traversable when its malus is >= 0; a NEGATIVE malus means the node
            // is never even offered as a neighbour (-1 is exactly what vanilla stamps on a blocked node). A large
            // POSITIVE malus does not forbid anything - it just prices the tile, and the pathfinder will happily
            // pay it when the route is otherwise convenient.
            //
            // So an all-positive 16.0F did the reverse of what it intended: vanilla LAVA is already -1
            // (impassable), and overriding it to +16 turned lava into a merely expensive shortcut - which is why
            // workers walked into flowing lava at a carve site.
            // LAVA / DAMAGE_FIRE are the hazard ITSELF (the lava, the fire, the magma block): never step onto one.
            setPathfindingMalus(PathType.LAVA, -1.0F);
            setPathfindingMalus(PathType.DAMAGE_FIRE, -1.0F);
            // DANGER_FIRE is NOT the hazard - vanilla's checkNeighbourBlocks stamps it on any node with lava or
            // fire in the surrounding 3x3x3, i.e. "within one block of". Making it impassable walled off a
            // one-block halo around every lava block, which can sever a corridor outright and turn reachable
            // nursery beds into NO_PATH failures. Keep it steeply priced but PASSABLE, as vanilla does (+8),
            // so a worker will edge past a lava seam rather than treat the whole area as a wall.
            setPathfindingMalus(PathType.DANGER_FIRE, 16.0F);
        }
    }

    public boolean isPoisoned() {
        return isPoisoned.get();
    }

    /** Withered mark - see {@code AlienDataSyncKeys.ALIEN_IS_WITHERED}. Rides growth transitions via NBT. */
    public boolean isWithered() {
        return isWithered.get();
    }

    public void setWithered(boolean withered) {
        this.isWithered.set(withered);
    }

    /**
     * Boiler destiny - the irradiated-host birthright. Read by {@code GrowthManager.canBecomeBoiler} at the adolescent
     * -> adult transition; rides every growth step until then.
     */
    // --- [stated] Oct 21 - birth blood ------------------------------------------------------------------------
    // "The bw blood is supposed to be blood from something the chest burster is covered in and it fades over time.
    // Humans and most mobs its blood red, yautja it would be the green glowy blood, and any other blood types. Should
    // use the same colors as the blood splatter the guns use shooting things."

    /**
     * Coats this newborn in its host's blood (call once, at the burst). The colour is the guns' blood-splatter colour
     * for that host (avp_human's GunKillBloodEffect / HitScanGunAttackAction), resolved here by the same rules and the
     * same data tags - by NAME, so avp_alien needs neither avp_human nor avp_predator installed.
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

    // --- [stated] Oct 20 - the resonator's sleep (see Resonance) -------------------------------------------------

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
            // ⚠ BLib's GOAP agent ticks from LivingEntity.tick and stops only for noAi - isImmobile alone would leave a
            // sleeper planning and walking. Safe to set: only an alien that was NOT already noAi can be exposed
            // (Resonance.isImmune), and the flag is cleared on waking and on loading (see the save data below).
            setNoAi(true);
            setTarget(null);
            getNavigation().stop();
            setAggressive(false);
        }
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

    /** Woken by an attack: up and fighting at once, and the 15 seconds start again. Still slowed by the field. */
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

    /** ⚡ A sleeping alien runs no AI at all (vanilla skips serverAiStep for an immobile mob). */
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
        // Hive: variant-faction join is event-driven. finalizeSpawn fires once per fresh-spawned alien
        // (natural, spawn egg, command). Idempotent — see HiveManager.ensureVariantFactionMembership.
        hiveManager.ensureVariantFactionMembership();

        // COMMAND-SUMMONED ALIENS ARE BORN FULL SIZE ([stated]): "lets make it so that any summoned xenomorph
        // skips that growth phase and is full size immidiately. spawn eggs can stay the same as they are."
        //
        // Deliberately COMMAND only. SPAWN_EGG is excluded by his call, and MOB_SUMMONED is excluded because
        // that is the mod's OWN spawn path - carve crews, convoys, parties, reinforcements, repopulation all
        // finalize with it, and they are supposed to grow like anything the hive produces. /summon is the
        // testing tool, so it is the one that skips.
        if (spawnType == MobSpawnType.COMMAND) {
            moltingManager.matureImmediately();
        }

        // Hive: if this alien spawned inside a location that has it in its reserves, decrement the reserves and
        // copy genes from the location's leader (preserves the legacy "spawned alien inherits leader's genes"
        // behavior).
        var locationAtPos = HiveLocationRegistry.INSTANCE.getByChunk(
            level.getLevel().dimension(),
            new net.minecraft.world.level.ChunkPos(blockPosition())
        );
        if (locationAtPos != null && locationAtPos.isAlive()) {
            if (locationAtPos.localReserves().getCount(getType()) > 0) {
                if (locationAtPos.localReserves().trySpawn(getType())) {
                    ReserveSpawnUtil.markSpawnedFromReserves(this);
                }
            }

            var leaderId = locationAtPos.leadership().getLeaderIdOrNull();
            // [stated] Oct 25 - a bank draw takes the SEATED ROYAL'S genes from the bank path, once; skip the leader
            // copy for it (see ReserveSpawnUtil.isSeatedRoyalGenesPending). Everything else keeps the leader copy.
            if (leaderId != null && !ReserveSpawnUtil.isSeatedRoyalGenesPending()) {
                var leaderEntity = level.getLevel().getEntity(leaderId);
                if (leaderEntity instanceof Alien leaderAlien) {
                    var leaderGeneContainer = GeneManagerProxy.getOrCreate(leaderAlien);
                    var selfGeneContainer = GeneManagerProxy.getOrCreate(this);
                    leaderGeneContainer.transfer(selfGeneContainer, true);
                }
            }

            // Hive: any xenomorph spawning into a claimed chunk auto-joins both the owning lineage and the location
            // faction. Covers natural spawns, spawn eggs, /summon, and MOB_SUMMONED reinforcements/raid units that
            // funnel through finalizeSpawn. (Note: EntityTransitionUtil.transitionInto does NOT call finalizeSpawn —
            // transitions carry membership over explicitly via FactionMembershipTransfer.) The Phase 9 invariant task
            // evicts variant mismatches, so cross-variant strangers don't stick.
            if (getType().is(AlienEntityTypeTags.XENOMORPHS)) {
                LocationMembership.join(locationAtPos, this);
            }
        }

        return super.finalizeSpawn(level, difficulty, spawnType, spawnGroupData);
    }

    /**
     * ⭐⭐ NOTHING LIVES WITHOUT ITS HEAD. [stated] "everything without a head should die not just the irradiated."
     * <p>
     * ⚠⚠ THERE WAS NO SUCH RULE ANYWHERE IN THE MOD - not for irradiated, not for anyone. A head could be torn off (the
     * ravager's head-rip, an explosion's limb roll) and the body simply carried on, minus its attacks that
     * {@code requiresHead()} but otherwise alive and pathing. He saw it on irradiated xenos because that is what he was
     * fighting; it was never strain-specific.
     * </p>
     * <p>
     * ⚠ GENERIC_KILL, NOT A BIG NUMBER. It is in {@code bypasses_invulnerability}, so a headless chrysalis curled in
     * its defence stance still dies - which is right, that stance protects against being HIT, not against already
     * having been decapitated. A plain damage source would have left exactly that immortal case behind.
     * </p>
     * <p>
     * ⚠ THE isDeadOrDying GUARD IS LOAD-BEARING. Boiler and burster call {@code detachAllLimbs()} as part of their own
     * death explosion - without this they would be killed a second time mid-detonation, from inside their own death
     * handler.
     * </p>
     * <p>
     * ⚠ SCOPE: this is on {@code Alien}, so it covers every xenomorph, ovomorph and facehugger. A decapitated MARINE is
     * avp_human's to decide and is untouched.
     * </p>
     */
    private void dieIfHeadless() {
        if (isDeadOrDying() || !(this instanceof Dismemberable dismemberable)) {
            return;
        }

        var manager = dismemberable.getDismembermentManager();

        // Cheap exit: the overwhelming majority of aliens have never lost anything, and this runs every tick.
        if (manager == null || !manager.hasAnyDetached()) {
            return;
        }

        if (isHeadDetached()) {
            hurt(damageSources().genericKill(), com.alien.common.util.LethalDamage.AMOUNT);
        }
    }

    /**
     * ⭐⭐ WHETHER THIS ALIEN HAS LOST ITS HEAD.
     * <p>
     * ⚠ Shared with {@code QueenIncapacitationManager}, which must refuse to put a BEHEADED queen into the downed state
     * — a ravager taking her head was lethal damage, the down happened first, and the sourceless kill that follows was
     * then shrugged off by the very state it had just created. She stayed sprawled, headless and alive. One accessor so
     * the two places cannot disagree about what "beheaded" means.
     * </p>
     */
    public boolean isHeadDetached() {
        if (!(this instanceof Dismemberable dismemberable)) {
            return false;
        }
        var manager = dismemberable.getDismembermentManager();
        if (manager == null || !manager.hasAnyDetached()) {
            return false;
        }
        // ⭐⭐⭐ READ THE DETACHED IDS DIRECTLY. NO HEAD MEANS DEAD, FOR EVERY CASTE, WITH NO EXCEPTIONS.
        //
        // ⚠⚠ THE CATEGORY WALK ALONE WAS NOT ENOUGH. Limb definitions are DATAPACK-DRIVEN
        // (data/avp_alien/blib_limbs/*.json, loaded through LimbDefinitionRegistry.replaceTier2) and only a couple
        // of castes are built in Java - the praetorian's Java set has arms, legs and a tail but NO head. Matching on
        // the detached id is the one test that holds however a caste's limbs were registered.
        //
        // ⚠ THE QUEEN GUARD IS BUILT ON THIS METHOD, so a wrong answer here silently disables "a beheaded queen
        // never goes down" as well - which is why that report kept coming back after it was called fixed.
        for (var limbId : manager.getDetachedLimbIds()) {
            if (limbId.getPath().endsWith("_head")) {
                return true;
            }
        }

        // Second route for castes that DO register a categorised head definition (boiler, burster).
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

        super.tick();

        // [stated] Oct 20 - the resonator's sleep: wakes once no pulse has reached it for ~2 seconds (power cut, out of
        // range, resonator broken). Client: the roll onto / off its side.
        if (level().isClientSide) {
            resonanceTiltTicks = isResonanceAsleep()
                ? Math.min(SLEEP_TILT_TICKS, resonanceTiltTicks + 1)
                : Math.max(0, resonanceTiltTicks - 1);
        } else {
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

            // Fertility gene (avp_human): a queen's or empress's egg-lay cooldown runs faster, +100% at the cap.
            // Checked once a second, so the cooldown gets 20 x the gene's value in extra ticks.
            if (tickCount % 20 == 0) {
                tickFertilityGene();
            }
        }

        // Oct 5 - profiler v3 laps (/blib perf "inside the tick"); free while no session runs.
        var perfLap = com.blib.api.common.perf.v1.BLibPerf.start();

        if (!level().isClientSide) {
            // ⚠ Runs before the AI does: a grudge that lapsed this tick would let the alien turn away from something
            // still hitting it. AlienRetaliation.refreshGrudge only re-stamps while the attacker is alive and close,
            // so "it hit me and ran" still times out exactly as before.
            AlienRetaliation.refreshGrudge(this);

            // Before the headless check: a burst kills it, and the rest of the tick copes with a dead alien as it
            // does with any other death.
            irradiatedFireRolled = IrradiatedFireBurst.tick(this, irradiatedFireRolled);

            dieIfHeadless();
        }

        // The withered mark, made visible. This was ParticleTypes.SMOKE at a quarter of ticks - vanilla's smoke is
        // GREY, and on something as small and quick as a chestburster, in a dark hive already full of acid, it read as
        // nothing at all. SQUID_INK is the only genuinely BLACK particle vanilla has; it is given a slight upward
        // drift so it behaves like smoke coming off the thing rather than ink sinking through it, and a grey wisp
        // still rises with it so the effect keeps some volume.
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
            // Capture/delivery itself is a GOAP action (HostActions) - only the stun timer ticks here.
            com.alien.common.gameplay.hive.party.HostGrabImmunity.tickStun(this);
        }

        if (!level().isClientSide) {
            hasTarget.set(getTarget() != null);
            // 🚨🚨 DEBOUNCED - AND THE LOG PROVES WHY. MovementAnalyzer.isMovingHorizontally() is an EXACT-ZERO test
            // on last tick's delta, so any tick without progress flips it false for that tick alone.
            //
            // ⚠⚠ MEASURED, NOT GUESSED. /avp hive diag anim on a "stiff" nether crusher:
            // chose=IDLE moving=false
            // chose=WALK moving=true ... same for 1 more ticks
            // chose=IDLE moving=false
            // - alternating every one to two ticks, forever. The animator swaps WALK <-> IDLE each time, and
            // although both commands are idempotent, ALTERNATING between two different ones re-dispatches each, so
            // both restart at frame 0. The mob looks frozen and walk only ever shows its opening frames.
            //
            // ⚠ Worst on slow, wide castes - a crusher is 1.8 blocks across and stalls constantly - which is why it
            // looked caste-specific when the mechanism is shared by everything.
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
     * {@return how fast this alien must be going, as a share of its movement speed attribute in blocks a tick, for its
     * run clip to play instead of its walk clip} A caste whose clips are paced to its real speed returns
     * {@link #PACED_RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER}.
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

        // Hysteresis: a moving alien must slow well below the entry threshold before it drops back to a walk, so
        // jitter around the boundary can no longer flip the gait (and restart the animation) tick after tick.
        var travelledSquared = deltaX * deltaX + deltaZ * deltaZ;
        var enterSquared = speedThreshold * speedThreshold;
        if (isMovingQuickly.get()) {
            var exitFactorSquared = RUN_ANIMATION_EXIT_THRESHOLD_FACTOR * RUN_ANIMATION_EXIT_THRESHOLD_FACTOR;
            return travelledSquared >= enterSquared * exitFactorSquared;
        }
        return travelledSquared >= enterSquared;
    }

    /**
     * Rolls the fallout biome's chance to irradiate this alien.
     * <p>
     * What happens on a hit is NOT "become irradiated" — it is {@link AlienIrradiationUtil#irradiate}'s three-way rule,
     * so an ABERRANT dies here rather than being promoted. This used to call the transition util directly and
     * unguarded, which meant standing in fallout upgraded the one strain that is supposed to be killed by it.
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

        // Was `>= 90`, which is 90..100 inclusive — eleven values, an 11% roll against a documented 10%. Stated as a
        // percentage now so the number in the constant is the number in the design.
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
        // Radiation never hurts the species - except the aberrant strain, the weak line that burns instead. This is
        // the enforcement of the decree the talon code already states ("aliens are radiation-immune AS A SPECIES"):
        // environmental radiation from nuked ground was still damaging xenomorphs - including, absurdly, the
        // IRRADIATED strain ([stated] tester report). Variant-conditional, so it cannot live in the blanket tag.
        if (damageSource.is(AlienDamageTypesTags.RADIATION) && getVariant() != AlienVariant.ABERRANT) {
            return true;
        }
        // ⚠⚠ Oct 19 (his report: irradiated xenos froze in the chem thrower's and the distributor's cryo, "when they
        // should be immune"). The strain hazard table - irradiated immune to cryo, every strain but the nether one
        // immune to extreme cold, the nether strain immune to rocket flames, all of them to suffocation and acid rain -
        // was only ever applied to cocoons and ovipositors. A living alien never consulted it, so none of it held.
        // avp_human's freeze asks exactly this method before freezing anything, so this is what stops the freeze too.
        if (StrainHazardImmunity.isImmune(getVariant(), damageSource)) {
            return true;
        }

        return damageSource.is(AlienDamageTypesTags.DOES_NOT_HURT_ALIENS) || super.isInvulnerableTo(damageSource);
    }

    @Override
    public boolean killedEntity(@NotNull ServerLevel level, @NotNull LivingEntity entity) {
        var killedEntity = super.killedEntity(level, entity);

        if (
            // If entity was successfully killed...
            killedEntity
                // AND this alien type can reproduce...
                && AlienVariantTypes.getFor(getVariant()).canReproduce()
                // AND the entity killed was not an alien (hive wars shouldn't result in endless growth)...
                && !entity.getType().is(AlienEntityTypeTags.ALIENS)
        ) {
            // Hive: add a bonus drone or runner (depending on host type) to the reserves of the location whose
            // chunk this alien is standing in. No-op when the alien is outside any claimed chunk — feral aliens
            // don't generate reserves.
            var location = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunkPosition());
            if (location != null && location.isAlive()) {
                var wasRunnerHostKilled = entity.getType().is(AlienEntityTypeTags.RUNNER_HOSTS);

                var bonusCount = switch (getGeneManager()) {
                    case GeneManagerProxy.EMPTY ignored -> 1;
                    case GeneManagerProxy.Wrapper geneManagerProxy -> (int) geneManagerProxy.geneManager()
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

    /** Floor chance per limb for an explosion to tear it off, applied even on grazing hits. */
    private static final float EXPLOSION_LIMB_BASE_CHANCE = 0.10F;

    /** Bonus chance per limb scaled by how much of the alien's max health the explosion consumed (capped at 1×). */
    private static final float EXPLOSION_LIMB_DAMAGE_BONUS = 0.40F;

    /** Floor chance per leg for a fall to break it off, applied even on shallow drops that still register damage. */
    private static final float FALL_LEG_BASE_CHANCE = 0.05F;

    /** Bonus chance per leg scaled by how much of the alien's max health the fall consumed (capped at 1×). */
    private static final float FALL_LEG_DAMAGE_BONUS = 0.30F;

    /** Bonus chance per leg scaled by how depleted the alien's health is post-fall (capped at 1×). */
    private static final float FALL_LEG_LOW_HEALTH_BONUS = 0.30F;

    /** [stated] Oct 19 - nether xenos take double damage from cold. */
    public static final float NETHER_COLD_DAMAGE_MULTIPLIER = 2.0F;

    /** [stated] Oct 19 - every strain but the nether one takes double damage from fire. */
    public static final float FIRE_DAMAGE_MULTIPLIER = 2.0F;

    /** [stated] Oct 19 - aberrants take double radiation damage. */
    public static final float ABERRANT_RADIATION_DAMAGE_MULTIPLIER = 2.0F;

    /**
     * The irradiated fire burst's one roll per fire (IrradiatedFireBurst). Not saved: a reload simply allows a roll.
     */
    private boolean irradiatedFireRolled;

    @Override
    public boolean hurt(@NotNull DamageSource damageSource, float damage) {
        // Oct 17: a host that attacks a royal loses the hive's mercy. Here for the HARBINGER, which has no hurt of its
        // own; the queen and empress mark it at the top of theirs too, because theirs can return before reaching this.
        // Marking twice is harmless - an entity tag is only ever added once.
        HostMercy.onRoyalStruck(this, damageSource);

        // [stated] Oct 20 - "If the xeno is attacked it wakes up and defends itself but its still slowed".
        if (!level().isClientSide && damageSource.getEntity() != null) {
            wakeFromResonanceByAttack();
        }

        // ⭐ CHITIN VS THIRD-PARTY GUNFIRE (TACZ + Point Blank). Applied to the incoming amount before anything else
        // reads it, so every downstream consequence - death, dismemberment thresholds, aggro - sees the reduced figure
        // and stays consistent.
        //
        // ⚠⚠ THIS CANNOT BE DONE WITH ARMOUR ATTRIBUTES. Two of TACZ's four bullet damage types sit in
        // minecraft:bypasses_armor, and Point Blank uses plain player_attack, so a multiplier is the only lever that
        // reaches all of them. One shared budget per xenomorph, with a floor so every hit still visibly lands. See
        // GunDamageParity.
        //
        // ⚠ No-op without either mod installed: the multiplier is 1.
        damage *= com.alien.compatibility.guns.GunDamageParity.damageMultiplier(this, damageSource, damage);

        // [stated] Oct 19 - "nether xenos should take double damage from ... freeze damage in general". Every
        // nether-strain alien takes twice the damage from cold of any kind: vanilla's freezing, avp_human's cryofluid
        // and cryo vapor, the predator freeze grenade's blast, Ad Astra's cryo fuel and the space mods' extreme cold
        // (which only the nether strain feels at all). Matched by the vanilla is_freezing tag and this mod's own
        // cryo_fuel and extreme_cold tags, so no other mod is needed at compile time. Applied before anything reads
        // the amount, like the gunfire parity above.
        if (
            getVariant() == AlienVariant.NETHER
                && (damageSource.is(DamageTypeTags.IS_FREEZING)
                    || damageSource.is(AlienDamageTypesTags.CRYO_FUEL)
                    || damageSource.is(AlienDamageTypesTags.EXTREME_COLD))
        ) {
            damage *= NETHER_COLD_DAMAGE_MULTIPLIER;
        }

        // [stated] Oct 19 - "infernium and fire in general does double damage to base strain and aberrant ... double
        // damage to irradiated too". Every strain but the nether one: anything in vanilla's is_fire (burning, lava,
        // fire, infernium vapor, blaze fireballs).
        if (getVariant() != AlienVariant.NETHER && damageSource.is(DamageTypeTags.IS_FIRE)) {
            damage *= FIRE_DAMAGE_MULTIPLIER;
        }

        // [stated] Oct 19 - "radiation damage doubles for aberrants". The aberrant is the only strain radiation can
        // touch at all (isInvulnerableTo refuses it for the rest), so this is the whole of radiation's effect on
        // aliens: avp_alien's and avp_human's radiation sickness, avp_human's radiation, Stellaris' - the radiation
        // tag.
        var aberrantRadiation = getVariant() == AlienVariant.ABERRANT && damageSource.is(AlienDamageTypesTags.RADIATION);

        // [stated] Oct 19 - "I wouldn't make the nuke have them burst ... otherwise it would make hundreds of limbs".
        // A lethal dose (AlienIrradiationUtil's kill: fallout ground, the irradiation potion, a warhead's sickness)
        // just kills - no burst. The burst is only for an aberrant WEAKENED to a tenth by ordinary radiation.
        var lethalDose = damage >= com.alien.common.util.LethalDamage.AMOUNT;

        if (aberrantRadiation) {
            damage *= ABERRANT_RADIATION_DAMAGE_MULTIPLIER;
        }

        // Rescue: hurting a xenomorph that is carrying a captured host makes it drop the host and be stunned.
        //
        // The captive itself is excluded: a carried player can look down and hit the drone under them (see
        // MixinProjectileUtil_AllowHittingVehicle, which deliberately allows hitting an alien vehicle), and letting
        // that free them would bypass the struggle bar entirely. Rescue is something SOMEONE ELSE does for you; your
        // own way out is HostStruggle.
        if (!level().isClientSide) {
            var captive = com.alien.common.gameplay.hive.party.HostCaptureTask.carriedHost(this);
            var attacker = damageSource.getEntity();
            var directAttacker = damageSource.getDirectEntity();
            if (captive != null && attacker != captive && directAttacker != captive) {
                com.alien.common.gameplay.hive.party.HostGrabImmunity.breakCapture(this, captive);
            }
        }
        var healthBefore = getHealth();
        var isHurt = super.hurt(damageSource, damage);

        // [stated] Oct 19 - "if taking radiation damage under 10% health they explode": an aberrant left alive at or
        // under a tenth of its health by a radiation hit bursts, every time (the irradiated strain's fire burst is the
        // 50/50 one). The same burst: limbs blown off, no blocks broken. Not on a lethal dose - see lethalDose - and
        // never more than a few a second in one world (IrradiatedFireBurst.allowBurst), so a crowd of aberrants dying
        // in fallout cannot carpet the ground in limbs.
        if (
            isHurt
                && aberrantRadiation
                && !lethalDose
                && isAlive()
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
                // Cry for help so that nearby vents may try and summon help.
                gameEvent(alienVariantType.cryForHelpEvent());
            }

            // ⚠⚠ CREATIVE AND SPECTATOR STAMP NOTHING. This hook is the FIRST link in the retribution chain:
            // it creates the AttackCampaign entry that HiveTerritoryAggroTask then accrues dwell against, and once
            // the dwell threshold is crossed the hive sends two raid waves at whoever it names. An admin testing a
            // sword in creative was earning himself a raid. AttackPartyDispatch refuses to LAUNCH one at a creative
            // player, which is why this never showed as a raid - the entry, the dwell and the campaign were all
            // still being built, they just died at the last gate.
            if (
                getType().is(AlienEntityTypeTags.XENOMORPHS)
                    && damageSource.getEntity() instanceof ServerPlayer player
                    && !AlienPredicates.isIgnoredByHive(player)
            ) {
                recordAttackByPlayer(player);
            }

            // SIEGE CLOCK FEED. [stated] territory attrition keys on "prolonged combat ... over 15 minutes or so of
            // active combat/aggro with a player or enemy faction" in the hive's territory. A qualifying hit is: a
            // hive member, standing in a chunk its location claims, hurt by a player or by a living attacker from
            // OUTSIDE its own lineage (same-lineage crossfire and acid splash are not a siege). Environmental damage
            // has no attacking entity and never qualifies. Duration filtering happens in PopulationPressureDecayTask
            // - this just timestamps the hit.
            if (
                !level().isClientSide
                    && getType().is(AlienEntityTypeTags.XENOMORPHS)
                    && damageSource.getEntity() instanceof LivingEntity attackerEntity
            ) {
                recordSiegeDamage(attackerEntity);

                // ⭐ CRY FOR HELP. One drone flailing alone while its sisters haul eggs past the fight is what made
                // the hive look passive against another mod's hostiles. Nearby kin adopt the same attacker, through
                // the very field the retaliation override already reads - so no new target path, and every ally and
                // captive rule still applies. See AlienRetaliation.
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
     * Rolls each registered limb independently for explosion-driven dismemberment. Probability per limb scales with how
     * much of max health the explosion stripped, so tossing TNT under a drone is much more dangerous than catching the
     * edge of a creeper blast.
     * <p>
     * Eligibility rules:
     * <ul>
     * <li>Head-category limbs are only eligible if the explosion <em>killed</em> the alien — surviving an explosion
     * never costs you your head.</li>
     * <li>Leg-category limbs are off-limits for xenomorphs whose {@code CrawlingManager} reports
     * {@code canCrawl() == false} — they wouldn't be able to crawl after, and standing on remaining legs reads
     * weird.</li>
     * <li>Arm- and tail-category limbs are always eligible.</li>
     * </ul>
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
     * Rolls each leg-category limb independently for fall-driven dismemberment. Only crawl-capable xenomorphs are
     * eligible — losing a leg forces them into a crawl, so a mob that can't crawl would otherwise be stuck. Probability
     * scales with both the fraction of max health the fall consumed and how depleted the alien's remaining health is,
     * so a beat-up xeno hitting the ground hard is far more likely to come up missing a leg than a healthy one taking a
     * shallow drop.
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

    // Prevent the alien from drowning or otherwise running out of air.
    @Override
    public int getAirSupply() {
        return Integer.MAX_VALUE;
    }

    @Override
    protected float getWaterSlowDown() {
        return 0.9F;
    }

    // Prevent fall damage below certain distance values.
    @Override
    public int calculateFallDamage(float fallDistance, float damageMultiplier) {
        return fallDistance < 16 ? 0 : super.calculateFallDamage(fallDistance, damageMultiplier);
    }

    // Max fall distance for pathfinding purposes. Oct 31 - 15, the deepest drop that still costs nothing
    // (calculateFallDamage is 0 below 16): one more block of ledge a xeno can plan its own way down from.
    @Override
    public int getMaxFallDistance() {
        return 15;
    }

    @Override
    public boolean canBeAffected(MobEffectInstance mobEffectInstance) {
        if (mobEffectInstance.getEffect().is(AlienMobEffectTags.DOES_NOT_AFFECT_ALIENS)) {
            return false;
        }

        // The effect-side half of the radiation decree: the sickness never takes hold on a non-aberrant alien, so
        // its damage ticks never even start. The damage-side refusal in isInvulnerableTo still stands behind it for
        // any radiation damage dealt directly without the effect.
        if (mobEffectInstance.getEffect().is(AlienMobEffectTags.RADIATION) && getVariant() != AlienVariant.ABERRANT) {
            return false;
        }

        return super.canBeAffected(mobEffectInstance);
    }

    /**
     * AVPHuman's full-suit radiation armor tag, referenced BY ID so no avp_human class is touched - the tag simply has
     * no members when the mod is absent.
     */
    private static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> RADIATION_RESISTANT_ARMORS =
        net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ITEM,
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "radiation_resistant_armors")
        );

    /**
     * AVPHuman's entity tag of things radiation never touches (undead, the invulnerable, yautja with the predator mod's
     * contribution). By id, so it is an empty tag rather than a missing class when avp_human is absent - and tag files
     * load whatever mod their namespace belongs to, so avp_predator's entry still counts in an alien-plus-predator
     * pack. Sep 23: the touch rule checked the ARMOUR tag but never this one, so in a pack without avp_human a yautja
     * took radiation sickness from an irradiated warrior's claws.
     */
    private static final net.minecraft.tags.TagKey<net.minecraft.world.entity.EntityType<?>> RADIATION_RESISTANT_ENTITIES =
        net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ENTITY_TYPE,
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "radiation_resistant")
        );

    /**
     * AVPHuman's radiation effect, resolved lazily by id - a SOFT dependency: empty when avp_human is absent and the
     * irradiated touch simply does nothing. Cached after the first lookup (registries are frozen by then).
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

        // Withered aliens fight like wither skeletons: every landed hit inflicts the wither. Fellow aliens are
        // untouched - wither sits in the does_not_affect_aliens effect tag.
        if (hurt && isWithered() && target instanceof net.minecraft.world.entity.LivingEntity livingTarget) {
            livingTarget.addEffect(
                new MobEffectInstance(net.minecraft.world.effect.MobEffects.WITHER, 200, 0),
                this
            );
        }

        // IRRADIATED strain: every landed hit adds to the victim's AVPHuman radiation EXPOSURE, so a fight
        // escalates them up the sickness ladder instead of handing out one fixed dose. Optional dependency - the
        // compat class is only touched when avp_human is actually present.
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
     * Whether the irradiated touch may dose this victim. Deliberately mirrors AVPHuman's own {@code canBeIrradiated}
     * gate, because this hook calls {@code addEffect} directly and would otherwise bypass every protection the mod
     * grants its players:
     * <ul>
     * <li><b>A full radiation-resistant armor set stops it outright.</b> The MK50 suit trades armor points and mobility
     * for radiation protection - a claw through it must not make that trade worthless.</li>
     * <li><b>Fellow aliens are never dosed</b> - the species is radiation-immune by decree.</li>
     * <li><b>An active radiation effect is never refreshed.</b> AVPHuman's damage curve is driven by how much of the
     * ORIGINAL duration has elapsed; re-applying on every claw would keep resetting a victim into the harmless
     * incubation window, so a dose is a dose and it must be allowed to run.</li>
     * </ul>
     */
    private boolean canBeIrradiatedByTouch(net.minecraft.world.entity.LivingEntity victim) {
        // Aliens are radiation-immune AS A SPECIES - except the aberrant strain, which is not. Aberrants are the
        // weak line: it is why they cannot convert to irradiated the way normal and nether do, and it is why they
        // burn instead. The avp_human:radiation_resistant tag we contribute lists every alien EXCEPT them, and this
        // mirrors it so claws and talons agree with the environment.
        if (victim instanceof Alien irradiatedAlien && irradiatedAlien.getVariant() != AlienVariant.ABERRANT) {
            return false;
        }
        if (victim.getType().is(RADIATION_RESISTANT_ENTITIES)) {
            return false;
        }
        // NOTE: deliberately NOT refused for an already-irradiated victim any more. Under AVPHuman's exposure
        // counter, repeat hits are supposed to accumulate - refusing them would mean a swarm could never take you
        // past the first rung of the ladder.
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

    @Override
    public boolean isPersistenceRequired() {
        if (super.isPersistenceRequired()) {
            return true;
        }
        // Load-window guard: the hive registry is rebuilt from BLib faction data on load, and until that has happened
        // once it cannot place ANY member in a hive - so every member would read as non-persistent and vanilla would
        // despawn it the moment it ticks on load. That is the "on join, every xeno but the queen vanished" bug (the
        // queen has her own registry-independent persistence). Until the registry is ready, hold every hive xenomorph
        // persistent so nothing is culled in that window.
        if (!HiveLocationRegistry.INSTANCE.hasRebuilt() && getType().is(AlienEntityTypeTags.XENOMORPHS)) {
            return true;
        }
        // Hive: an alien is persistent if it's standing in a hive location and either (a) the location's boss bar
        // is angry (an active fight), or (b) it's the location's current leader.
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
     * Nov 9 - vanilla never deletes an alien on peaceful. {@code Mob.checkDespawn} discards any monster whose
     * {@code shouldDespawnInPeaceful} is true, persistence or not - queens included - and the hive kept spawning them
     * back from reserves. PeacefulStasis stores every alien instead and puts it back when the difficulty goes up. Only
     * the peaceful rule changes: distance despawning and the reserve banking after it are untouched.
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
        // Hive: hive-owned xenomorphs always return to their owning location's reserves when vanilla despawns them,
        // even if they wandered into an unclaimed chunk. Feral xenomorphs still count as strain leaks.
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
        // A LEADERSHIP DUEL is not a siege - [stated] "this is a battle for leadership": the empresses' mutual
        // blows are sanctioned by the species and feed no clocks, no grudges, no attrition.
        if (com.alien.common.gameplay.hive.empress.EndEmpressDuel.isDuelist(attackerEntity.getUUID())) {
            return;
        }
        // Creative/spectator hits are not a siege - same rule as the intrusion timer ([stated] Aug 1): an admin
        // sword-testing in creative must not start 15 minutes of territory attrition against the hive.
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
     * Clears the reserve-return mark. Used by the crawl-retreat rule when its conditions stop holding (the xenomorph
     * found headroom to stand, so its standing attacks are back and it should fight, not be quietly banked the next
     * time it idles). A disband-marked carve worker that briefly entered and left retreat loses its disband mark too -
     * it then simply lives on as an ordinary member, which is harmless.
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

    @Override
    public void remove(@NotNull RemovalReason removalReason) {
        // ⭐⭐ YANKED OUT OF THE WORLD ALIVE == DEAD, AS FAR AS THE HIVE IS CONCERNED.
        //
        // [stated] "theres a mod called mob capture tool that seems to corrupt or erase data affecting hives...
        // erases lineage ID changes queen's personal ID as well as if she were an entirely different individual",
        // then: "i think it should mark her as dead that way the hive replaces her and the revenge party is sent
        // out."
        //
        // ⚠⚠ THE PROBLEM IS THAT `remove(KILLED)` NEVER CALLS `die()`. MobCapturingTool does exactly
        // saveWithoutId -> remove(KILLED) -> EntityType.create + load, so a captured royal leaves the world
        // without a single death hook firing: the founder seat still names her, the lineage still counts her, and
        // the hive waits forever for a queen that is sitting in somebody's inventory. Releasing her later cannot
        // repair that, because the faction registry that holds lineage membership is keyed OUTSIDE her NBT - it is
        // the one part of her identity the capture round-trip cannot carry.
        //
        // ⚠ SO WE DO NOT TRY TO PRESERVE HER. Treating the removal as a death is cheaper and leaves the hive
        // CONSISTENT rather than subtly wrong: the seat clears, a successor is crowned, and the grudge fires.
        // If she is released later she is simply a queen with no seat - which the founding path already handles,
        // she goes and digs her own hive.
        //
        // ⚠ THE ALIVE TEST IS WHAT KEEPS THIS SAFE. A genuinely killed entity has already run `die()` and is dead
        // by the time it is removed, so it never reaches this branch and nothing runs twice. Only a removal that
        // takes a LIVING entity out of the world - which no vanilla path does with KILLED - lands here.
        if (
            !level().isClientSide
                && removalReason == RemovalReason.KILLED
                && !isRemoved()
                && isAlive()
                && !isDeadOrDying()
        ) {
            onRemovedAliveTreatAsDeath();
        }

        // DIAGNOSTIC (queen bug 1 - "she seems to despawn while digging her core"). Every mod-side removal path was
        // audited and none can touch a queen (eviction exempts avp mobs, brood bank is host-born-only, convoys never
        // carry queens, the reserve unload handler guards the QUEENS tag), and vanilla distance-despawn is disabled
        // by her persistence - so whatever removes her is unknown, and this names it: reason + caller stack at the
        // exact moment. Prime suspect: PEACEFUL difficulty, which Monster.checkDespawn honours REGARDLESS of
        // persistence (shouldDespawnInPeaceful is never overridden in this mod). Remove once the culprit is known.
        // Nov 22 - ONLY FOR A QUEEN THAT HAS LIVED IN THE WORLD. Other mods build a throwaway copy of every entity
        // type to inspect it and discard it at once (Abyssia does this at server start to find sea animals), which
        // printed this warning and a full stack for all eight queens and empresses on every boot. Such a copy is
        // never added to a level, so it has never ticked: tickCount is still 0. A real queen has ticked.
        if (
            !level().isClientSide
                && !isRemoved()
                && tickCount > 0
                && getType().is(AlienEntityTypeTags.QUEENS)
        ) {
            if (removalReason == RemovalReason.UNLOADED_TO_CHUNK || removalReason == RemovalReason.CHANGED_DIMENSION) {
                // Normal chunk churn - one line, no stack, so "unloaded at T and never seen again" is visible in a
                // timeline without drowning the log.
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
        // Hive: BLib's faction system handles removal cleanup automatically when the entity is killed or
        // discarded — no manual hive.removeHiveMember call needed.
    }

    @Override
    public void die(@NotNull DamageSource damageSource) {
        // Free any egg destination this hauler had reserved - a dead carrier must not keep a nursery bed or a
        // webbed host locked out of the hive.
        if (!level().isClientSide) {
            com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.EggSpotClaims.releaseAll(getUUID());
        }

        // Untrack this member from its party NOW, while we know it truly died. Resolution cannot otherwise tell a
        // dead member from one that is merely in an unloaded chunk, and was writing off both.
        if (!level().isClientSide) {
            com.alien.common.gameplay.hive.party.PartyMemberDeath.onDeath(this);
        }
        // Hive raid attribution: if a player gets the kill credit, record it against every lineage this alien
        // belongs to. Defers to vanilla's getKillCredit so indirect kills (TNT, fall damage from broken block,
        // etc) count when vanilla counts them.
        if (getType().is(AlienEntityTypeTags.XENOMORPHS)) {
            var killer = getKillCredit();
            if (
                !ConvoyMemberTracker.isRaidMember(this)
                    && killer instanceof ServerPlayer player
                    && level() instanceof ServerLevel serverLevel
            ) {
                // A kill by someone the hive cannot see is not a kill it can hold a grudge over. Both books are
                // skipped together: the lineage's raid-aggro kill ledger, and the location's combat-respite counter
                // that silences its ambient spawning after 40 deaths.
                if (!AlienPredicates.isIgnoredByHive(player)) {
                    attributeKillToLineages(player.getUUID(), serverLevel.getGameTime());
                    recordHiveCombatKill(player);
                }
            }
            ConvoyMemberTracker.unregisterKilled(this);
            // ANY royal death (queen or empress, any cause, killer or not) surrenders the founder pointer on the
            // hives she was seated at. Before this, setFounderId(null) had exactly one caller in the whole tree -
            // QueenInhibitionService - so a location kept naming a long-dead queen forever. That made
            // "founderId != null" read as "once had a queen" rather than "has a living queen", which stalled the
            // post-replacement grudge (it waits for a successor that the queenless path never crowned) and let the
            // empress election seat a hive with no queen in it at all.
            // ⚠⚠ THE FAILED-DAUGHTER LINE MUST GO ABOVE onRoyalDiedClearFounder(). That call surrenders the founder
            // pointer on every hive she was seated at, so one line later a reigning queen reads as LANDLESS and
            // would announce as a daughter who never made it. The ordering IS the correctness of the check.
            if (
                level() instanceof ServerLevel daughterDeathLevel
                    && com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.isLandlessDaughter(this)
            ) {
                com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements
                    .announceFailed(daughterDeathLevel, this);
            }
            if (getType().is(AlienEntityTypeTags.QUEENS)) {
                onRoyalDiedClearFounder();
            }
            // Hive empress death clears the lineage's empress slot so the next emergence ritual can fire.
            if (getType().is(AlienEntityTypeTags.EMPRESSES)) {
                // BROKEN THRONE: she was cast out by her own empire and died on the ruin it left her, guarded by
                // whatever refused to leave. Checked BEFORE onEmpressDied because exile has already surrendered the
                // lineage's empressId - the only thing that still remembers what she was is the flag on her.
                // A code grant rather than a kill criterion: "exiled" is entity state, not an entity type, so no tag
                // could tell this death apart from killing a reigning empress.
                if (
                    this instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress
                        && empress.isExiled()
                        && getKillCredit() instanceof net.minecraft.server.level.ServerPlayer throneBreaker
                ) {
                    com.alien.common.data.AlienAdvancements.BROKEN_THRONE.grant(throneBreaker);
                }
                onEmpressDied();
            }
            // Queen killed by a player → revenge raid (ungated 3-wave strike against the killer), and mark her
            // location for the post-replacement grudge so the crowned successor prioritizes that player.
            if (
                getType().is(AlienEntityTypeTags.QUEENS)
                    && getKillCredit() instanceof ServerPlayer queenKiller
                    && level() instanceof ServerLevel queenLevel
            ) {
                onQueenKilled(queenKiller, queenLevel);
            }
            // END-STYLE succession: ANY royal death (any killer, any cause) in an end-style hive raises a regent
            // praetorian at the spot - [stated] "when a queen dies a praetorian spawns out of the reserves. and
            // persists." Deliberately outside the player-killer gate above: a queen who suffocates or falls to a
            // mob still leaves her fortress a regent.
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
     * OBSERVE, DON'T INTERFERE - [stated] "the other aliens dont join in the fight they will observe but not
     * interfere." While a leadership duel runs, no xenomorph may attack either duelist - only the rival empress herself
     * may. Vanilla consults canAttack before committing to a target, so this one gate covers every AI route. Players
     * are not bound by the ritual.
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

    private void onQueenKilled(ServerPlayer killer, ServerLevel serverLevel) {
        var server = serverLevel.getServer();

        // Case A — a captured queen (severed into her own inhibited lineage) dies mid-recovery. She's no longer a
        // member of her original hive, so the ONLY link back is the RescueCampaign holding her UUID. Scan all
        // locations for it: convert the recovery into a revenge raid carrying the logged failure count, then clear the
        // campaign so the firewall can finally crown a replacement.
        if (convertRescueToRevengeOnDeath(server, killer)) {
            return;
        }

        // Case B — a normal (in-hive) founder queen killed by a player: grudge + straight revenge raid.
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(getUUID())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }

            // Mark this queen's own location (the one she founded) for the post-replacement grudge.
            for (var location : lineage.locationsById().values()) {
                if (getUUID().equals(location.founderId())) {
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
     * If this dying queen has an open {@link com.alien.common.gameplay.hive.party.RescueCampaign} on some hive
     * location, converts recovery → revenge: dispatches a revenge raid from that original hive carrying the campaign's
     * failure count context, stamps the grudge, and clears the campaign (unblocking the firewall). Returns true if a
     * conversion happened.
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

                // Convert. The revenge raid fires ungated against the killer; the grudge is stamped so the eventual
                // replacement also prioritizes them (the 3-strike patience was against the loss, not the method).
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
     * Clear this royal's founder pointer on every hive that named her.
     * <p>
     * Scans the locations of every lineage she belonged to rather than trusting a single resolver, because a royal can
     * die outside her own claimed chunks (dragged off by a raid, killed mid-convoy, executed in a player's lab) and the
     * seat still has to be released. Null founder is the established "queenless" state the growth, economy and
     * maturation tasks already read - see QueenInhibitionService, which sets exactly this.
     */
    /**
     * A third party removed this alien from the world while it was still alive. Run the hive-side bookkeeping that
     * {@code die} would have run, so the colony is not left holding a pointer to something that no longer exists.
     * <p>
     * ⚠ HIVE BOOKKEEPING ONLY - NO LOOT, NO LIMBS, NO DEATH ANIMATION. It deliberately does NOT call {@code die()}:
     * that would spawn drops for a mob nobody killed and hand out advancements for a kill that never happened. What the
     * hive needs is the STATE change, not the spectacle.
     * </p>
     * <p>
     * ⚠ THE REVENGE RAID NEEDS A KILLER AND USUALLY WILL NOT HAVE ONE. {@code getKillCredit()} is only set by actual
     * combat, and capturing a queen does no damage - so a player who simply pockets her gets no raid. If they softened
     * her up first, the credit is still there and the raid fires. That asymmetry is honest: the hive avenges violence
     * it can attribute, and a bloodless abduction leaves nobody to blame.
     * </p>
     */
    private void onRemovedAliveTreatAsDeath() {
        if (!getType().is(AlienEntityTypeTags.XENOMORPHS)) {
            return;
        }

        com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.EggSpotClaims.releaseAll(getUUID());
        com.alien.common.gameplay.hive.party.PartyMemberDeath.onDeath(this);
        ConvoyMemberTracker.unregisterKilled(this);

        // A daughter POCKETED en route counts as failed just as much as one killed en route - the hive spent the
        // same jelly and the same lifetime slot either way, and she is equally never going to found. Above the
        // founder-clear for the same ordering reason as the death path.
        if (
            level() instanceof ServerLevel abductedDaughterLevel
                && com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.isLandlessDaughter(this)
        ) {
            com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements
                .announceFailed(abductedDaughterLevel, this);
        }

        if (getType().is(AlienEntityTypeTags.QUEENS)) {
            onRoyalDiedClearFounder();
        }

        if (getType().is(AlienEntityTypeTags.EMPRESSES)) {
            onEmpressDied();
        }

        if (getType().is(AlienEntityTypeTags.QUEENS) && level() instanceof ServerLevel abductedLevel) {
            var abductor = getKillCredit() instanceof ServerPlayer credited
                ? credited
                : recentTerritoryVisitor(abductedLevel);

            if (abductor != null) {
                onQueenKilled(abductor, abductedLevel);
            }
        }

        com.alien.Alien.LOGGER.info(
            "Hive: {} {} was removed from the world ALIVE (reason=KILLED) - treated as a death so the hive can move on",
            getType().builtInRegistryHolder().key().location(),
            getUUID()
        );
    }

    /**
     * ⭐⭐ WHO WAS IN THE HIVE WHEN SHE VANISHED. [stated] "the hive tracks who enters and is present in the hive area so
     * whoever is present when the queen vanishes should be marked for the revenge."
     * <p>
     * ⚠ THIS IS THE FALLBACK, NOT THE PRIMARY. A real kill still uses {@code getKillCredit()} - vanilla already knows
     * exactly who did it, and indirect kills (TNT, a fall she took from a broken block) resolve correctly there. This
     * only answers the case credit CANNOT answer: an abduction does no damage, so there is no credit to read, and
     * without this a queen could be pocketed with no consequence at all.
     * </p>
     * <p>
     * ⚠ IT REUSES THE VISIT LEDGER THE HIVE ALREADY KEEPS. {@code HiveTerritoryAggroTask.recordVisitors} stamps every
     * player it sees in the territory with the tick they were seen, so the answer is already written down - nothing new
     * is tracked and nothing extra ticks.
     * </p>
     * <p>
     * ⚠ MOST RECENT VISITOR, AND ONLY IF RECENT. Picking the newest stamp is what makes "present when she vanished"
     * mean it: a player who walked through the claim an hour ago is not blamed for an abduction they were nowhere near.
     * ⚠ AND THE PLAYER MUST STILL BE ONLINE - the raid targets a live player, and blaming someone who logged out would
     * fire a campaign at nobody.
     * </p>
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

    /** How recently a player must have been seen in the territory to be blamed for a royal vanishing. 30 seconds. */
    private static final long ABDUCTION_WITNESS_WINDOW_TICKS = 600L;

    private void onRoyalDiedClearFounder() {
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
    }

    private void onEmpressDied() {
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(getUUID())) {
            if (!com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            // \u2b50\u2b50 A RIVAL EMPRESS INHERITS BEFORE THE THRONE IS EVER VACANT.
            //
            // [stated] "yes the oldest is soverign when there is two and if something happens the second oldest takes
            // over." The lineage keeps every non-sovereign empress in a list ordered by crowning time, so succession
            // is simply the next entry.
            //
            // \u26a0 THE COOLDOWN BELOW MUST NOT RUN WHEN AN HEIR EXISTS. That cooldown is there so killing an empress
            // BUYS something - without it the lineage still holds four hives and the next scan crowns a replacement
            // immediately. But when a rival is already standing there, the crown has not been vacated at all and
            // there is nothing to wait for; punishing the players with a cooldown for a throne that never emptied
            // would be the opposite of what it is for.
            // ⚠⚠ THIS RUNS BEFORE THE SUCCESSION BRANCH, AND THAT ORDERING IS THE WHOLE POINT.
            //
            // 🚨 IT USED TO SIT BELOW, AFTER A `continue`. So when a sovereign empress died AND an heir inherited -
            // the one path that skips ahead - her seat was NEVER vacated, and the throne stayed recorded to a dead
            // empress permanently. The comment right here warned about exactly that outcome while the code above it
            // caused it.
            //
            // 🚨🚨 THE CONSEQUENCE IS THE EMPRESS EGGSACK LOOP. ForcedEmpressFounding asks "is this throne occupied by
            // SOMEBODY ELSE" by comparing location.sittingEmpressId() against her own id. Against a dead empress's
            // stale id that test is true forever, so the rightful heir is treated as an intruder every tick, sent
            // away by EmpressSchism.relocate - WHICH STRIPS HER OVIPOSITOR ON THE WAY OUT - fails to found anywhere,
            // and does it again a second later. Reported as an empress who "keeps making a sack then getting up then
            // making a sack again", with the log filling up with "the lineage has room, so she leaves to found for
            // it" / "could not find anywhere to found - she remains displaced" once a second.
            //
            // ⭐ Vacating first is safe: promoteNextEmpress works off the pretender list and never reads the seat.
            // Independent of the crown, exactly as the original note said - a pretender holds a hive without holding
            // the lineage.
            for (var location : com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.all()) {
                if (getUUID().equals(location.sittingEmpressId())) {
                    location.setSittingEmpressId(null);
                }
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

                // Killing her has to BUY something. Without this the lineage still holds 4+ hives, so the very next
                // scan crowns her successor and the players get nothing for the fight.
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
     * Notes that {@code player} was hostile to a member of this alien's home hive location right now — feeds
     * {@code HiveTerritoryAggroTask}'s intrusion dwell tracking (a player who breaches the claim, fights members, and
     * lingers past the dwell threshold earns a two-wave retribution campaign). Only the "recently hostile" timestamp is
     * stamped here; the dwell accrual and campaign start happen in the aggro task, which has the in-claim timing
     * context this per-hit hook lacks.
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
     * Tells the whole world a strain has arrived, and gives it a voice.
     * <p>
     * Public because IRRADIATED does not come through the leak path at all - it is announced from
     * {@code NukeConversion} on every conversion, since a hive being MADE is a thing that can happen repeatedly and is
     * worth hearing about each time. The other three fire once, on first sighting.
     * <p>
     * The sound is played AT EACH PLAYER rather than at a position, so a world-wide announcement is actually heard
     * world-wide instead of only by whoever happens to be standing near the newcomer.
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

    /** One signature per strain, so you know what has turned up before you read the line. */
    private static net.minecraft.sounds.SoundEvent strainArrivalSound(AlienVariant alienVariant) {
        return switch (alienVariant) {
            case NORMAL -> com.alien.common.registry.init.AlienSoundEvents.ENTITY_QUEEN_SCREAM.get();
            case NETHER -> net.minecraft.sounds.SoundEvents.WITHER_SPAWN;
            case ABERRANT -> net.minecraft.sounds.SoundEvents.ANVIL_USE;
            case IRRADIATED -> net.minecraft.sounds.SoundEvents.WARDEN_EMERGE;
        };
    }

    // TODO: Use level-specific phrasing here.
    private @Nullable String getStrainLeakMessageForVariant(AlienVariant alienVariant) {
        return switch (alienVariant) {
            case NORMAL -> "The perfect organism has found a new world to conquer...";
            case NETHER -> "Hell has found its way into this plane of existence...";
            case ABERRANT -> "Genetic experiments have found their way into the wide open world...";
            // Deliberately silent HERE. An irradiated strain is not a leak: nothing crossed over from anywhere, it
            // is MADE out of a hive that was already present. It also has to announce itself on EVERY conversion
            // rather than once per world the way a genuine leak does, so the line lives in NukeConversion instead.
            case IRRADIATED -> null;
        };
    }

    /**
     * NBT key for {@link #hostBorn}. Deliberately NOT in {@code GrowthManager.TRANSITION_NBT_KEY_BLACKLIST}, so the
     * flag rides {@code EntityTransitionUtil.transitionInto} through every growth step: the chestburster that crawls
     * out of a cow is tagged once, and the adult it eventually becomes still knows it was host-born.
     */
    private static final String NBT_HOST_BORN = "avp_host_born";

    /** True if this line began inside a host (chestburst), rather than being simulated out of a reserve bank. */
    private boolean hostBorn;

    public boolean isHostBorn() {
        return hostBorn;
    }

    public void setHostBorn(boolean hostBorn) {
        this.hostBorn = hostBorn;
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);

        // [stated] Oct 20 - a resonator sleeper saved mid-sleep wakes on load: its noAi was the sleep's, not its own.
        if (compoundTag.getBoolean(NBT_RESONANCE_SLEPT)) {
            setNoAi(false);
        }

        hiveManager.load(compoundTag);
        moltingManager.load(compoundTag);
        this.hostBorn = compoundTag.getBoolean(NBT_HOST_BORN);

        if (compoundTag.contains(NBT_HOST_TYPE)) {
            var resourceLocationString = compoundTag.getString(NBT_HOST_TYPE);
            // tryParse: a broken name must not stop the alien loading
            var resourceLocation = ResourceLocation.tryParse(resourceLocationString);
            var savedHostType = resourceLocation == null
                ? null
                : BuiltInRegistries.ENTITY_TYPE.getOptional(resourceLocation).orElse(null);

            if (savedHostType != null) {
                this.hostTypeOption = Option.some(savedHostType);
                this.unreadHostType = null;
            } else {
                this.unreadHostType = resourceLocationString;
            }
        }
        this.convoyMembership = loadConvoyMembership(compoundTag);
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);

        if (isResonanceAsleep()) {
            compoundTag.putBoolean(NBT_RESONANCE_SLEPT, true);
        }

        hiveManager.save(compoundTag);
        moltingManager.save(compoundTag);
        compoundTag.putBoolean(NBT_HOST_BORN, hostBorn);

        if (unreadHostType != null) {
            compoundTag.putString(NBT_HOST_TYPE, unreadHostType);
        } else {
            hostTypeOption.ifSome(hostType -> {
                var resourceLocation = BuiltInRegistries.ENTITY_TYPE.getKey(hostTypeOption.unwrap());
                compoundTag.putString(NBT_HOST_TYPE, resourceLocation.toString());
            });
        }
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
        this.unreadHostType = null;
    }

    private static final ResourceLocation aberrantDebuff = com.alien.Alien.MOD.resources().createLocation("aberrant_debuff");

    private static final ResourceLocation predalienBuff = com.alien.Alien.MOD.resources().createLocation("predalien_buff");

    private static final ResourceLocation irradiatedBuff = com.alien.Alien.MOD.resources().createLocation("irradiated_buff");

    private static final ResourceLocation empressBuff = com.alien.Alien.MOD.resources().createLocation("empress_buff");

    /**
     * Empress influence changes rarely, so the membership walk is throttled rather than run every tick.
     * <p>
     * Phased by entity id, not raw tickCount: a hive that spawns a wave of forty aliens in one tick would otherwise
     * give them all the same modulo phase, and every one of them would do the walk on the same tick forever.
     */
    private static final int EMPRESS_BUFF_RECHECK_TICKS = 40;

    /**
     * Strain buffs, and the health correction that has to ride with them.
     * <p>
     * THE BUG THIS FIXES: {@link #applyBuff} raises MAX_HEALTH by 20% for an irradiated alien, but nothing moved its
     * CURRENT health to match - so one spawned at its unbuffed value against a taller bar and visibly regenerated the
     * difference through {@code healPassively}. It arrived wounded for no reason.
     * <p>
     * Corrected by SCALING rather than topping up, which is the same one line for two different situations:
     * <ul>
     * <li>A FRESH SPAWN is at full health, so the ratio holds it at full - 40/40 becomes 48/48.</li>
     * <li>An alien TRANSITIONING to irradiated mid-life keeps the wound it already had - 20/40 becomes 24/48, still
     * half. Topping up would have healed it as a side effect of changing strain, which is a free heal for anything
     * caught in a nuke.</li>
     * </ul>
     * BOTH DIRECTIONS, deliberately - the aberrant debuff is the same code path at -20%, an 0.8x multiplier. It never
     * showed the bug because dropping the maximum below current health makes vanilla clamp on its own, but that clamp
     * is NOT proportional: a wounded aberrant at 20/40 keeps its 20 against a new max of 32 and comes out at 62%,
     * relatively healthier for having been debuffed. Scaling both ways keeps a half-health alien at half whichever
     * direction its maximum moved.
     */
    private void applyDynamicAttributes() {
        var maxHealthBefore = getMaxHealth();

        applyVariantBuffs();

        // Only ever true on the tick a modifier actually lands - applyBuff is guarded by hasModifier, so every
        // subsequent tick leaves the maximum untouched and this does nothing.
        var maxHealthAfter = getMaxHealth();
        if (maxHealthAfter != maxHealthBefore && maxHealthBefore > 0.0F) {
            setHealth(getHealth() * (maxHealthAfter / maxHealthBefore));
        }
    }

    private static final ResourceLocation netherBuff = com.alien.Alien.MOD.resources().createLocation("nether_buff");

    /**
     * Nov 30 - which settings this alien's bonuses were last worked out from. The bonuses are only looked at again when
     * the strain settings or this mob's MOB STATS change, so the per-tick cost stays one comparison.
     */
    private int bonusGeneration = Integer.MIN_VALUE;

    private void applyVariantBuffs() {
        // Nov 30 - SERVER ONLY. The percentages now come from a config file (the settings screen's STRAINS page), and
        // a client joined to a server holds its own copy, not the server's. Health, armor and the rest reach the
        // client through vanilla's attribute sync, so nothing on the client needs to work them out.
        if (level().isClientSide()) {
            return;
        }

        var generation = com.alien.common.config.AlienStrainConfig.generation() * 31 + com.blib.api.common.settings.v1.MobStats
            .generation();
        var refresh = generation != bonusGeneration;
        bonusGeneration = generation;

        // PREDALIEN, and deliberately NOT part of the strain chain below - it is a CASTE buff, not a strain one, so it
        // stacks with whichever strain the predalien happens to be.
        //
        // [stated] "predaliens get a buff of 1.5x... if they are irradiated they get both so a total of 1.7x. if its
        // an aberrant predalien its 1.3x." That falls out for free from how applyBuff works: every modifier is
        // computed as baseValue * percentage and added with ADD_VALUE, so they SUM against the base rather than
        // compounding. On a 40-health base: +50% is +20, +20% irradiated is +8, and 40 + 20 + 8 = 68 = 1.7x exactly.
        // Aberrant instead subtracts 8, giving 52 = 1.3x.
        //
        // Nov 30 - the percentages are the STRAINS settings (defaults are the numbers above), and they are worked out
        // from the base WITH the MOB STATS change counted in, so a strain's bonus follows the stat set there.
        if (getType().is(AlienEntityTypeTags.PREDALIENS)) {
            applyBuffs(com.alien.common.config.AlienStrainConfig.predalien(), predalienBuff, refresh);
        }

        if (isAberrant()) {
            applyBuffs(com.alien.common.config.AlienStrainConfig.aberrant(), aberrantDebuff, refresh);
        } else if (isIrradiated()) {
            applyBuffs(com.alien.common.config.AlienStrainConfig.irradiated(), irradiatedBuff, refresh);
        } else if (isNetherAfflicted()) {
            // Nov 30 - nether had no bonus; it now has a setting, 0 by default, which adds nothing.
            applyBuffs(com.alien.common.config.AlienStrainConfig.nether(), netherBuff, refresh);
        }

        // EMPRESS: a third, independent axis. Strain is what you ARE and caste is what you GREW INTO; this is who
        // you ANSWER TO, so it stacks with both. [stated] "an irradaiated predalien empress for example would have 3
        // bonuses empress bonus, predalien bonus, and irradiated bonus." Summed against base like every other buff
        // here, so on a 40-health base: +50% predalien +20, +20% irradiated +8, +30% empress +12, total 80 = 2.0x.
        //
        // The ONLY buff on this list that can be taken away, so unlike the others it also has to be REMOVED - she
        // dies, she is exiled, the hive leaves her lineage, or the alien simply walks off her territory. The
        // enclosing applyDynamicAttributes rescales current health proportionally in BOTH directions, so losing it
        // wounds rather than kills.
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
     * Adds a bonus as a share of the base. Nov 30 - with {@code refresh} it is also checked against the settings: a
     * changed percentage replaces the modifier, and 0% takes it off.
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
     * Whether this alien BELONGS to a hive under empress influence - by MEMBERSHIP, not by where it is standing.
     * <p>
     * [stated] "its meant to apply to the whole hive raids included a empress is punishing it makes you want to find
     * and kill her." A positional test would have quietly switched the buff off the moment a raid crossed its own
     * border, which is exactly the fight where it is supposed to matter. Strain and caste buffs travel with the
     * creature; so does this one.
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

    /** The mirror of {@link #applyBuff} - only needed for buffs that can be revoked, which today means the empress. */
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
