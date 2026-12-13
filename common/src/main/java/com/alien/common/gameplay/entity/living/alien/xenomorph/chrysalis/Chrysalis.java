package com.alien.common.gameplay.entity.living.alien.xenomorph.chrysalis;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.StunningChargeAttack;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.chrysalis.ai.ChrysalisGOAP;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienBlockTags;
import com.blib.api.common.block.v1.BlockBreakProgressManager;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.LinkedHashSet;
import java.util.Set;

public class Chrysalis extends Xenomorph implements GOAPUser<Chrysalis> {

    public static final AttackType CLAW = AttackType.builder("chrysalis_claw")
        .requiresAnyArm()
        .defaultDurationInTicks(20)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType BITE = AttackType.builder("chrysalis_bite")
        .requiresHead()
        .defaultDurationInTicks(10)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType TAIL = AttackType.builder("chrysalis_tail")
        .requiresTail()
        .defaultDurationInTicks(19)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /**
     * The stunning headbutt: a regular attack on a long cooldown, so the existing AttackCooldownTracker gates it. 1.5x
     * its own 10 damage = 15, its hardest hit (bite, claw and tail are 1.0x).
     */
    private static final float CHARGE_DAMAGE_FRACTION = 1.5F;

    /**
     * Matched to the crusher charge's stun (CrusherChargeAttack.STUN_DURATION_IN_TICKS, 30 ticks). A copy, not a
     * reference, so retuning one caste doesn't silently retune the other.
     */
    private static final int CHARGE_STUN_TICKS = 30;

    private static final int CHARGE_COOLDOWN_TICKS = 40 * 20;

    public static final AttackType CHARGE = StunningChargeAttack.create(
        "chrysalis_charge",
        CHARGE_DAMAGE_FRACTION,
        CHARGE_STUN_TICKS,
        CHARGE_COOLDOWN_TICKS,
        20
    );

    /**
     * The defensive curl: 30 s of no damage with faster regen, on a 120 s cooldown; nothing can end it early. It opens
     * when badly hurt (see DEFENSE_HEALTH_FRACTION).
     */
    public static final int DEFENSE_DURATION_TICKS = 30 * 20;

    public static final int DEFENSE_COOLDOWN_TICKS = 120 * 20;

    /** Regen multiplier while curled: 30 untouchable seconds in every 150 is already a lot. */
    public static final float DEFENSE_REGEN_MULTIPLIER = 2.0F;

    /**
     * Red dust while curled, so a player knows it is up to something. Vanilla has no standalone healing particle, and
     * DAMAGE_INDICATOR and HEART already mean something else to players.
     */
    private static final Vector3f DEFENSE_PARTICLE_COLOUR = new Vector3f(0.85F, 0.05F, 0.05F);

    private static final float DEFENSE_PARTICLE_SCALE = 1.8F;

    /** How many particles per burst, and how often. Low and slow: a steady shimmer, not a smoke machine. */
    private static final int DEFENSE_PARTICLE_COUNT = 12;

    private static final int DEFENSE_PARTICLE_INTERVAL_TICKS = 5;

    /** Curls below this fraction of max health. */
    private static final float DEFENSE_HEALTH_FRACTION = 0.35F;

    public static final int ROLL_DURATION_TICKS = 100;

    public static final int ROLL_COOLDOWN_TICKS = 600;

    public static final float ROLL_SPEED_MULTIPLIER = 1.5F;

    public static final float ROLL_STRAFE_SPEED_RATIO = 1.5F;

    public static final int ROLL_SMASHED_STUN_TICKS_MIN = 28;

    public static final int ROLL_SMASHED_STUN_TICKS_MAX = 44;

    public static final float ROLL_SMASH_WALL_DAMAGE = 60F;

    /**
     * The height at which an obstacle ahead stops being terrain to roll over and becomes a wall: two full blocks. The
     * test is strict ({@code <}) so an obstacle exactly two blocks tall counts as a wall.
     * <p>
     * This also sets her step height while rolling (see {@link #maxUpStep()}); the two must agree, or a rise between
     * the normal 1.5 step and 2.0 would be neither a wall nor climbable. The crusher charge keeps its own 1.5 line.
     */
    public static final double ROLL_WALL_HEIGHT = 2.0D;

    private static final EntityDimensions ROLLING_DIMENSIONS = EntityDimensions.fixed(1.0F, 1.0F);

    /**
     * Steps as high while rolling as the roll refuses to call a wall, so anything not a wall can actually be climbed.
     * Only while rolling; otherwise the ordinary alien step.
     */
    @Override
    public float maxUpStep() {
        // Null-guarded: vanilla may ask for the step height before the constructor assigns isRolling.
        return isRolling != null && Boolean.TRUE.equals(isRolling.get())
            ? (float) ROLL_WALL_HEIGHT
            : super.maxUpStep();
    }

    public static AttributeSupplier.Builder createChrysalisAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 16.0F)
            .add(Attributes.ARMOR_TOUGHNESS, 20.0F)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 0.5F)
            .add(Attributes.FOLLOW_RANGE, 35F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.7f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 6F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.2F);
    }

    public final DataAccessor<Boolean> isRolling;

    public final DataAccessor<Float> rollYaw;

    public final DataAccessor<Integer> rollCooldownTicks;

    public final DataAccessor<Boolean> rollWasSmashed;

    public final DataAccessor<Boolean> isDefending;

    public final DataAccessor<Integer> defenseTicksRemaining;

    public final DataAccessor<Integer> defenseCooldownTicks;

    public final DataAccessor<Boolean> isStunned;

    public final DataAccessor<Integer> stunDurationTicks;

    private int rollTicksRemaining;

    private int stunTicksRemaining;

    private double previousRollDistanceSqr = -1.0;

    private int rollMovingAwayTicks = 0;

    private @Nullable BlockPos lastRollFirePos = null;

    private static final int ROLL_MOVING_AWAY_TICK_LIMIT = 5;

    /**
     * Backstop for anything the wall probe cannot see (entity wedges, awkward diagonals): grind for this long and stop.
     */
    private static final int ROLL_STALLED_TICK_LIMIT = 6;

    private static final double ROLL_STALL_EPSILON_SQUARED = 0.02 * 0.02;

    private double previousRollX = 0.0;

    private double previousRollZ = 0.0;

    private int rollStalledTicks = 0;

    private final ChrysalisAnimationDispatcher animationDispatcher;

    public Chrysalis(EntityType<? extends Chrysalis> entityType, Level level) {
        super(
            entityType,
            level,
            XenomorphConfig.builder(XenomorphPathConfig.LARGE, Chrysalis::getType)
                .attackConfig(
                    XenomorphAttackConfig.builder()
                        .addRegular(CLAW)
                        .addRegular(BITE)
                        .addRegular(TAIL)
                        .addRegular(CHARGE)
                        .build()
                )
                .parallelDigCount(2)
                .pushedByFluid(false)
                .build()
        );
        this.isRolling = new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_IS_ROLLING.get());
        this.rollYaw = new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_ROLL_YAW.get());
        this.rollCooldownTicks = new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_ROLL_COOLDOWN_TICKS.get());
        this.rollWasSmashed = new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_ROLL_WAS_SMASHED.get());
        this.isDefending = new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_IS_DEFENDING.get());
        this.defenseTicksRemaining =
            new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_DEFENSE_TICKS_REMAINING.get());
        this.defenseCooldownTicks =
            new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_DEFENSE_COOLDOWN_TICKS.get());
        this.isStunned = new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_IS_STUNNED.get());
        this.stunDurationTicks = new DataAccessor<>(this, AlienDataSyncKeys.CHRYSALIS_STUN_DURATION_TICKS.get());
        this.animationDispatcher = new ChrysalisAnimationDispatcher(this);

        isRolling.onChange($ -> refreshDimensions());
    }

    @Override
    public Agent.Builder<Chrysalis> blib$applyGOAPAgentProperties(Agent.Builder<Chrysalis> agentBuilder) {
        return ChrysalisGOAP.applyAgentProperties(agentBuilder);
    }

    /**
     * The attacks this caste's animator draws with a crawl clip when prone (bite, claw, tail), so the ones it may use
     * on a wall or ceiling. See Xenomorph.isAttackDrawnProne. Not the charge: that is its roll, which needs the ground.
     */
    @Override
    public boolean isAttackDrawnProne(AttackType attack) {
        return attack == CLAW || attack == BITE || attack == TAIL;
    }

    @Override
    public @Nullable Graph<Chrysalis> blib$getGOAPGraphOrNull() {
        // Curled or stunned: no AI at all, as with NoAI. BLib runs the planner from the entity tick, so isImmobile()
        // never stopped it: a curled, invulnerable chrysalis could still start a roll or bite.
        if (isDefending() || isStunned.get()) {
            return null;
        }
        return getActiveGOAPGraph(ChrysalisGOAP.GRAPH);
    }

    @Override
    public void travel(net.minecraft.world.phys.Vec3 vec3) {
        if (isStunned.get()) {
            var current = getDeltaMovement();
            setDeltaMovement(0, current.y, 0);
            super.travel(net.minecraft.world.phys.Vec3.ZERO);
            return;
        }

        super.travel(vec3);
    }

    @Override
    public @NotNull EntityDimensions getDefaultDimensions(@NotNull Pose pose) {
        if (isRolling.get()) {
            return ROLLING_DIMENSIONS;
        }

        return super.getDefaultDimensions(pose);
    }

    public void startRoll(float yaw) {
        if (isDefending()) {
            return; // never rolls while curled
        }
        rollYaw.set(yaw);
        rollWasSmashed.set(false);
        isRolling.set(true);
        rollTicksRemaining = ROLL_DURATION_TICKS;
        previousRollDistanceSqr = -1.0;
        rollMovingAwayTicks = 0;
        rollStalledTicks = 0;
        previousRollX = getX();
        previousRollZ = getZ();
        lastRollFirePos = null;
        setYRot(yaw);
        setYHeadRot(yaw);
        setYBodyRot(yaw);
        getNavigation().stop();
        playSound(
            AlienSoundEvents.ENTITY_XENOMORPH_LUNGE.get(),
            getSoundVolume(),
            (random.nextFloat() - random.nextFloat()) * 0.2F + 1.0F
        );
    }

    public void endRoll(boolean smashed) {
        rollWasSmashed.set(smashed);
        isRolling.set(false);
        rollTicksRemaining = 0;
        rollCooldownTicks.set(ROLL_COOLDOWN_TICKS);
        setDeltaMovement(getDeltaMovement().scale(0.2));

        if (smashed) {
            var stunDuration = random.nextIntBetweenInclusive(ROLL_SMASHED_STUN_TICKS_MIN, ROLL_SMASHED_STUN_TICKS_MAX);
            stunTicksRemaining = stunDuration;
            stunDurationTicks.set(stunDuration);
            isStunned.set(true);
            getNavigation().stop();
        }
    }

    /**
     * Chews a hole in whatever is blocking the roll: the blocks {@link #frontWallPositions} reported, plus one either
     * side so the hole is wide enough. The roll ends and stuns regardless (see the roll tick).
     */
    private void breakWallAhead() {
        if (!level().getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return;
        }

        var wallPositions = frontWallPositions();

        if (wallPositions.isEmpty()) {
            return;
        }

        var lateral = rollDirection().getClockWise();
        var damaged = new LinkedHashSet<BlockPos>();

        for (var wallPos : wallPositions) {
            for (var offset = -1; offset <= 1; offset++) {
                damaged.add(wallPos.relative(lateral, offset));
            }
        }

        for (var pos : damaged) {
            var state = level().getBlockState(pos);

            if (canDamageBlock(pos, state)) {
                BlockBreakProgressManager.damage(level(), pos, ROLL_SMASH_WALL_DAMAGE);
            }
        }
    }

    /** Mirrors the Crusher charge's blacklist: no block entities, no unbreakable blocks, nothing tagged immune. */
    private boolean canDamageBlock(BlockPos pos, BlockState state) {
        return !state.isAir()
            && !state.canBeReplaced()
            && !state.hasBlockEntity()
            && state.getDestroySpeed(level(), pos) >= 0.0F
            && !state.is(AlienBlockTags.XENOMORPH_IMMUNE)
            && !state.getCollisionShape(level(), pos).isEmpty();
    }

    private static final double ROLL_WALL_PROBE_DISTANCE = 0.5;

    private Direction rollDirection() {
        return Direction.fromYRot(rollYaw.get());
    }

    /**
     * The blocks directly ahead that the roll can't get past: those whose collision shape meets the forward-shifted
     * rolling box and whose top sits higher than {@link #ROLL_WALL_HEIGHT} above her feet. Slabs, stairs and one-block
     * rises are climbed by vanilla step-up instead.
     */
    private Set<BlockPos> frontWallPositions() {
        var yawRad = rollYaw.get() * Mth.DEG_TO_RAD;
        var forwardX = -Mth.sin(yawRad);
        var forwardZ = Mth.cos(yawRad);
        var reach = getBbWidth() / 2 + ROLL_WALL_PROBE_DISTANCE;
        var body = getBoundingBox().move(forwardX * reach, 0.0, forwardZ * reach);

        // The probe must reach up to ROLL_WALL_HEIGHT, not just span her 1x1 rolling body; otherwise it only sees the
        // layer at her feet, whose top is never above the threshold, and no wall is ever found.
        var probe = new net.minecraft.world.phys.AABB(
            body.minX,
            getY(),
            body.minZ,
            body.maxX,
            getY() + ROLL_WALL_HEIGHT,
            body.maxZ
        );
        var positions = new LinkedHashSet<BlockPos>();
        var minX = Mth.floor(probe.minX + 1.0E-4);
        var minY = Mth.floor(probe.minY + 1.0E-4);
        var minZ = Mth.floor(probe.minZ + 1.0E-4);
        var maxX = Mth.floor(probe.maxX - 1.0E-4);
        var maxY = Mth.floor(probe.maxY - 1.0E-4);
        var maxZ = Mth.floor(probe.maxZ - 1.0E-4);

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    var pos = new BlockPos(x, y, z);
                    var state = level().getBlockState(pos);
                    var shape = state.getCollisionShape(level(), pos);

                    if (
                        !state.canBeReplaced()
                            && !shape.isEmpty()
                            && shape.bounds().move(pos).intersects(probe)
                            && !isWalkableTerrainStep(pos, shape.max(Direction.Axis.Y))
                    ) {
                        positions.add(pos);
                    }
                }
            }
        }

        return positions;
    }

    private boolean isWalkableTerrainStep(BlockPos pos, double shapeTop) {
        var surfaceY = pos.getY() + shapeTop;
        return surfaceY > getY() - 0.5 && surfaceY < getY() + ROLL_WALL_HEIGHT;
    }

    private boolean hasWallAhead() {
        return !frontWallPositions().isEmpty();
    }

    public boolean isRollCooldownReady() {
        return rollCooldownTicks.get() <= 0;
    }

    public int getRollTicksRemaining() {
        return rollTicksRemaining;
    }

    @Override
    public void tick() {
        super.tick();

        if (!level().isClientSide) {
            tickDefenseState();
            tickStunState();
            tickRollState();
        }
    }

    /**
     * The defensive curl: cooldown, duration, and the decision to open it. Never mid-roll (it would freeze a rolling
     * body) or while stunned (a free escape from the stun).
     */
    private void tickDefenseState() {
        var cooldown = defenseCooldownTicks.get();

        if (cooldown > 0) {
            defenseCooldownTicks.set(cooldown - 1);
        }

        if (isDefending.get()) {
            var remaining = defenseTicksRemaining.get() - 1;
            defenseTicksRemaining.set(remaining);

            // Pin it: stopping the navigation leaves momentum, and GOAP re-issues moves, so zero the horizontal motion
            // every tick. Vertical motion is left alone so a curled chrysalis still falls.
            getNavigation().stop();
            setTarget(null);

            var motion = getDeltaMovement();
            setDeltaMovement(0.0, motion.y, 0.0);
            setXxa(0.0F);
            setZza(0.0F);
            hurtMarked = true; // server-side freeze: without this the client keeps extrapolating the old motion

            spawnDefenseParticles();

            if (remaining <= 0) {
                isDefending.set(false);
                defenseCooldownTicks.set(DEFENSE_COOLDOWN_TICKS);
            }
            return;
        }

        if (!shouldEnterDefense()) {
            return;
        }

        isDefending.set(true);
        defenseTicksRemaining.set(DEFENSE_DURATION_TICKS);
        getNavigation().stop();
    }

    private boolean shouldEnterDefense() {
        return defenseCooldownTicks.get() <= 0
            && isAlive()
            && !isRolling.get()
            && !isStunned.get()
            && getHealth() < getMaxHealth() * DEFENSE_HEALTH_FRACTION;
    }

    /**
     * Immobile while curled: vanilla skips movement input entirely when this is true (as for a dead or sleeping mob).
     * The per-tick velocity clear stays too, for momentum carried into the curl or shoves. Gravity still applies.
     */
    @Override
    protected boolean isImmobile() {
        return isDefending.get() || super.isImmobile();
    }

    public boolean isDefending() {
        return isDefending.get();
    }

    /**
     * The red shimmer that tells players the curl is up. Server-side sendParticles, so every player in range sees it.
     */
    private void spawnDefenseParticles() {
        if (tickCount % DEFENSE_PARTICLE_INTERVAL_TICKS != 0 || !(level() instanceof ServerLevel serverLevel)) {
            return;
        }

        // Spawned on the shell edge at mid-height, not the centre, where the curled model hides them.
        serverLevel.sendParticles(
            new DustParticleOptions(DEFENSE_PARTICLE_COLOUR, DEFENSE_PARTICLE_SCALE),
            getX(),
            getY(0.6),
            getZ(),
            DEFENSE_PARTICLE_COUNT,
            getBbWidth() * 0.9,
            getBbHeight() * 0.5,
            getBbWidth() * 0.9,
            0.0
        );
    }

    /**
     * No damage while curled, except {@code isBypassInvul} sources (/kill, the void), so it can never be unkillable.
     * {@code super} still applies every existing species rule underneath.
     */
    @Override
    public boolean isInvulnerableTo(@NotNull DamageSource damageSource) {
        if (isDefending.get() && !damageSource.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return true;
        }

        return super.isInvulnerableTo(damageSource);
    }

    /** Regenerates {@link #DEFENSE_REGEN_MULTIPLIER} times as fast while curled. */
    @Override
    protected float getHealthRegenPerSecond() {
        var base = super.getHealthRegenPerSecond();
        return isDefending.get() ? base * DEFENSE_REGEN_MULTIPLIER : base;
    }

    private void tickStunState() {
        if (stunTicksRemaining <= 0) {
            return;
        }

        stunTicksRemaining--;
        getNavigation().stop();

        if (stunTicksRemaining <= 0) {
            isStunned.set(false);
        }
    }

    private void tickRollState() {
        var cooldown = rollCooldownTicks.get();

        if (cooldown > 0) {
            rollCooldownTicks.set(cooldown - 1);
        }

        if (!isRolling.get()) {
            return;
        }

        if (rollTicksRemaining > 0) {
            rollTicksRemaining--;
        }

        var yaw = rollYaw.get();

        setYRot(yaw);
        setYHeadRot(yaw);
        setYBodyRot(yaw);
        getNavigation().stop();

        var yawRad = yaw * Mth.DEG_TO_RAD;
        var forwardX = -Mth.sin(yawRad);
        var forwardZ = Mth.cos(yawRad);
        var rightX = Mth.cos(yawRad);
        var rightZ = Mth.sin(yawRad);
        var speed = Math.max(0.5, getAttributeValue(Attributes.MOVEMENT_SPEED) * ROLL_SPEED_MULTIPLIER);
        var strafeSpeed = speed * ROLL_STRAFE_SPEED_RATIO;
        var strafeFactor = computeStrafeFactor(rightX, rightZ);
        var current = getDeltaMovement();

        var velX = forwardX * speed + rightX * strafeSpeed * strafeFactor;
        var velZ = forwardZ * speed + rightZ * strafeSpeed * strafeFactor;

        setDeltaMovement(velX, current.y, velZ);

        if (getVariant() == AlienVariant.NETHER) {
            leaveFireTrail();
        }

        var victim = findRollVictim();

        if (victim != null) {
            applyDirectionalKnockback(victim);
            swing(InteractionHand.MAIN_HAND);
            doHurtTarget(victim);
            endRoll(false);
            return;
        }

        // horizontalCollision alone is not an impact: vanilla raises it for any clipped movement, including step-ups.
        if (hasWallAhead()) {
            // Smash a hole in it, then stop, always. Unlike the crusher charge it doesn't continue through: 60 damage
            // breaks most blocks in one bite, so the stun would never fire. Any obstacle two blocks or taller stuns.
            breakWallAhead();
            endRoll(true);
            return;
        }

        if (isRollStalled()) {
            endRoll(true);
            return;
        }

        if (isMovingAwayFromTarget()) {
            endRoll(false);
            return;
        }

        if (rollTicksRemaining <= 0) {
            endRoll(false);
        }
    }

    /**
     * Catches what the wall probe can't see (another mob, an awkward diagonal), so a blocked roll ends in an impact
     * instead of grinding for the rest of its 100 ticks.
     */
    private boolean isRollStalled() {
        var movedX = getX() - previousRollX;
        var movedZ = getZ() - previousRollZ;

        previousRollX = getX();
        previousRollZ = getZ();

        if (movedX * movedX + movedZ * movedZ < ROLL_STALL_EPSILON_SQUARED) {
            rollStalledTicks++;
        } else {
            rollStalledTicks = 0;
        }

        return rollStalledTicks >= ROLL_STALLED_TICK_LIMIT;
    }

    private boolean isMovingAwayFromTarget() {
        var target = getTarget();

        if (target == null) {
            previousRollDistanceSqr = -1.0;
            rollMovingAwayTicks = 0;
            return false;
        }

        // Horizontal distance only: a 3D measure grows while climbing toward a target above, aborting a good uphill
        // roll.
        var dx = target.getX() - getX();
        var dz = target.getZ() - getZ();
        var currentDistanceSqr = dx * dx + dz * dz;

        if (previousRollDistanceSqr < 0) {
            previousRollDistanceSqr = currentDistanceSqr;
            return false;
        }

        if (currentDistanceSqr > previousRollDistanceSqr) {
            rollMovingAwayTicks++;
        } else {
            rollMovingAwayTicks = 0;
        }

        previousRollDistanceSqr = currentDistanceSqr;

        return rollMovingAwayTicks >= ROLL_MOVING_AWAY_TICK_LIMIT;
    }

    private double computeStrafeFactor(double rightX, double rightZ) {
        var target = getTarget();

        if (target == null) {
            return 0.0;
        }

        var toTargetX = target.getX() - getX();
        var toTargetZ = target.getZ() - getZ();
        var rightProjection = toTargetX * rightX + toTargetZ * rightZ;

        return Math.max(-1.0, Math.min(1.0, rightProjection / 5.0));
    }

    private void leaveFireTrail() {
        var currentPos = blockPosition();
        var trailPos = lastRollFirePos;

        lastRollFirePos = currentPos;

        if (trailPos == null || trailPos.equals(currentPos)) {
            return;
        }

        // Mob fire, so it follows mobGriefing and stays out of player claims, like nether acid's fire and the roll's
        // wall breaking.
        if (
            !(level() instanceof net.minecraft.server.level.ServerLevel serverLevel)
                || !serverLevel.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)
                || com.alien.Alien.MOD.territory().isPlayerClaimed(serverLevel, new net.minecraft.world.level.ChunkPos(trailPos))
                || com.blib.api.common.block.v1.BlockChangeLocks.isLocked(serverLevel, trailPos)
        ) {
            return;
        }

        if (level().isEmptyBlock(trailPos) && BaseFireBlock.canBePlacedAt(level(), trailPos, getDirection())) {
            level().setBlockAndUpdate(trailPos, BaseFireBlock.getState(level(), trailPos));
        }
    }

    private @Nullable LivingEntity findRollVictim() {
        var target = getTarget();

        if (target == null || !target.isAlive()) {
            return null;
        }

        var bounds = getBoundingBox().inflate(0.2);

        return bounds.intersects(target.getBoundingBox()) ? target : null;
    }

    private static final float ROLL_HEAD_ON_CONE_DEGREES = 30F;

    private static final double ROLL_KNOCKBACK_STRENGTH = 1.5;

    private void applyDirectionalKnockback(LivingEntity victim) {
        var yawRad = rollYaw.get() * Mth.DEG_TO_RAD;
        var forward = new Vec3(-Mth.sin(yawRad), 0, Mth.cos(yawRad));
        var right = new Vec3(Mth.cos(yawRad), 0, Mth.sin(yawRad));

        var hitVec = victim.position().subtract(position());
        var hitFlat = new Vec3(hitVec.x, 0, hitVec.z);

        Vec3 kbDir;

        if (hitFlat.lengthSqr() < 1.0E-4) {
            kbDir = forward;
        } else {
            var hitDir = hitFlat.normalize();
            var forwardComponent = hitDir.dot(forward);
            var rightComponent = hitDir.dot(right);
            var angleFromForward = Math.toDegrees(Math.atan2(rightComponent, forwardComponent));

            if (Math.abs(angleFromForward) <= ROLL_HEAD_ON_CONE_DEGREES) {
                kbDir = forward;
            } else if (rightComponent > 0) {
                kbDir = right;
            } else {
                kbDir = right.scale(-1);
            }
        }

        victim.knockback(ROLL_KNOCKBACK_STRENGTH, -kbDir.x, -kbDir.z);
        // The lift obeys knockback resistance like the shove does.
        victim.setDeltaMovement(
            victim.getDeltaMovement()
                .add(0, 0.3 * com.alien.common.gameplay.entity.living.alien.xenomorph.BackhandAttack.knockbackScale(victim), 0)
        );
        victim.hurtMarked = true;
    }

    public ChrysalisAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.CHRYSALIS, alienVariant);
    }
}
