package com.alien.common.gameplay.entity.living.alien.xenomorph.razor_claw;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.FlurryAttackExecutor;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ScaledDamage;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.razor_claw.ai.RazorClawGOAP;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.init.AlienSoundEvents;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

public class RazorClaw extends Xenomorph implements GOAPUser<RazorClaw> {

    public static final AttackType CLAW = AttackType.builder("razor_claw_claw")
        .requiresAnyArm()
        .defaultDurationInTicks(20)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType BITE = AttackType.builder("razor_claw_bite")
        .requiresHead()
        .defaultDurationInTicks(10)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType TAIL = AttackType.builder("razor_claw_tail")
        .requiresTail()
        .defaultDurationInTicks(19)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /**
     * The underwater swipe uses both claws (swim.attack.claws), so it follows the double-claw rule: one arm is enough
     * at half damage, and with no arms it can't swing at all.
     */
    public static final AttackType SWIM_ATTACK = AttackType.builder("razor_claw_swim_attack")
        .requiresAnyArm()
        .activationCondition(xenomorph -> xenomorph.isUnderWater())
        .defaultDurationInTicks(15)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .damageApplicator(RazorClaw::applySwimAttackDamage)
        .build();

    /** Damage share of the underwater swipe with one arm missing. */
    private static final float SWIM_ATTACK_MISSING_ARM_PENALTY = 0.5F;

    private static void applySwimAttackDamage(Xenomorph xenomorph, LivingEntity target) {
        if (!ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        var bothArms = !MirroredAttackSide.isArmDetached(xenomorph, true)
            && !MirroredAttackSide.isArmDetached(xenomorph, false);

        xenomorph.swing(InteractionHand.MAIN_HAND);
        ScaledDamage.hurtScaled(xenomorph, target, bothArms ? 1.0F : SWIM_ATTACK_MISSING_ARM_PENALTY);
    }

    // The dodge kit: a dodge on a close melee or gun attack takes no damage and grants a 60 s speed buff (2.5x for
    // movement and attacks). The flurry (quick) is only usable during the buff. Dodge cooldown 180 s.

    public static final int DODGE_BUFF_TICKS = 60 * 20;

    public static final int DODGE_COOLDOWN_TICKS = 180 * 20;

    /** 2.5x, applied as a MULTIPLY_TOTAL modifier of +1.5. */
    public static final double DODGE_SPEED_MULTIPLIER = 2.5;

    /** Close range is the whole trigger: a bullet fired from 3 blocks is dodged, the same bullet from 30 is not. */
    private static final double DODGE_TRIGGER_RANGE = 5.0;

    private static final ResourceLocation DODGE_SPEED_MODIFIER_ID = AlienResources.location("razor_claw_dodge_speed");

    /**
     * The tell while the speed buff is up: light blue to white dust. {@code DustColorTransitionOptions} fades each
     * mote, so it reads as one shimmer, and it differs at a glance from the chrysalis curl's flat red.
     */
    private static final Vector3f DODGE_PARTICLE_FROM_COLOUR = new Vector3f(0.45F, 0.78F, 1.0F);

    private static final Vector3f DODGE_PARTICLE_TO_COLOUR = new Vector3f(1.0F, 1.0F, 1.0F);

    private static final float DODGE_PARTICLE_SCALE = 1.0F;

    /** Slightly denser and faster than the chrysalis curl: this one is a speed buff, so it should look quick. */
    private static final int DODGE_PARTICLE_COUNT = 5;

    private static final int DODGE_PARTICLE_INTERVAL_TICKS = 3;

    /**
     * The flurry: a both-arms quick attack whose clip plays 4 times in succession. Needs at least one arm
     * ({@code requiresAnyArm()}); one missing arm halves the damage in {@code applyQuickDamage}.
     */
    public static final int QUICK_FLURRY_REPEATS = 4;

    /**
     * One unbuffed repeat. Public with the repeat count: the animator splits the synced (buff-scaled) duration by the
     * count and falls back to this before the duration arrives.
     */
    public static final int QUICK_TICKS_PER_REPEAT = 8;

    private static final float QUICK_DAMAGE_FRACTION = 0.45F;

    private static final float QUICK_MISSING_ARM_PENALTY = 0.5F;

    private static final int QUICK_COOLDOWN_TICKS = 30 * 20;

    /** The armour-piercing charge: a hard hit that bypasses armour, on a 90 s cooldown. */
    private static final float CHARGE_DAMAGE_FRACTION = 1.6F;

    private static final int CHARGE_COOLDOWN_TICKS = 90 * 20;

    /**
     * Gated on the buff: {@code activationCondition} refuses it outside the buff, and the cooldown only limits repeats
     * within a buff window.
     */
    public static final AttackType QUICK = AttackType.builder("razor_claw_quick")
        .requiresAnyArm()
        .defaultDurationInTicks(QUICK_FLURRY_REPEATS * QUICK_TICKS_PER_REPEAT)
        .cooldownInTicks(QUICK_COOLDOWN_TICKS)
        .activationCondition(xenomorph -> xenomorph instanceof RazorClaw razorClaw && razorClaw.hasDodgeBuff())
        .executorFactory(() -> new FlurryAttackExecutor(QUICK_FLURRY_REPEATS, QUICK_TICKS_PER_REPEAT))
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .damageApplicator(RazorClaw::applyQuickDamage)
        .build();

    public static final AttackType CHARGE = AttackType.builder("razor_claw_charge")
        .requiresAnyArm()
        .defaultDurationInTicks(24)
        .cooldownInTicks(CHARGE_COOLDOWN_TICKS)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .damageApplicator(RazorClaw::applyChargeDamage)
        .build();

    private static final XenomorphConfig CONFIG = XenomorphConfig.builder(XenomorphPathConfig.LARGE, RazorClaw::getType)
        .attackConfig(
            XenomorphAttackConfig.builder()
                .addRegular(CLAW)
                .addRegular(BITE)
                .addRegular(TAIL)
                .addRegular(SWIM_ATTACK)
                .addRegular(QUICK)
                .addTriggered(RazorClawSweepAttack.ATTACK)
                .addTriggered(CHARGE)
                .build()
        )
        .parallelDigCount(2)
        .pushedByFluid(false)
        .build();

    private static final int BLOOD_LOSS_DURATION_IN_TICKS = 20 * 15;

    public static AttributeSupplier.Builder createRazorClawAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 10.0F)
            .add(Attributes.ARMOR_TOUGHNESS, 12.0F)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 0.6F)
            .add(Attributes.FOLLOW_RANGE, 35F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.7f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 6F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.2F);
    }

    private final RazorClawAnimationDispatcher animationDispatcher;

    public final DataAccessor<Integer> dodgeBuffTicks;

    public final DataAccessor<Integer> dodgeCooldownTicks;

    /** Bumped on every dodge; the animator edge-detects it so the clip plays exactly once. */
    public final DataAccessor<Integer> dodgeId;

    public RazorClaw(EntityType<? extends RazorClaw> entityType, Level level) {
        super(entityType, level, CONFIG);
        this.dodgeBuffTicks = new DataAccessor<>(this, AlienDataSyncKeys.RAZOR_CLAW_DODGE_BUFF_TICKS.get());
        this.dodgeCooldownTicks = new DataAccessor<>(this, AlienDataSyncKeys.RAZOR_CLAW_DODGE_COOLDOWN_TICKS.get());
        this.dodgeId = new DataAccessor<>(this, AlienDataSyncKeys.RAZOR_CLAW_DODGE_ID.get());
        this.animationDispatcher = new RazorClawAnimationDispatcher(this);
    }

    public boolean hasDodgeBuff() {
        return dodgeBuffTicks.get() > 0;
    }

    /**
     * Every attack takes 1/{@code DODGE_SPEED_MULTIPLIER} of its ticks while the buff is up. Animators derive clip
     * speed from the synced attack duration, so clips speed up to match and swing and damage stay in sync. One dial for
     * both halves of the buff.
     */
    @Override
    public float attackSpeedMultiplier() {
        return hasDodgeBuff() ? (float) DODGE_SPEED_MULTIPLIER : 1.0F;
    }

    @Override
    public void tick() {
        super.tick();

        if (!level().isClientSide) {
            tickDodgeState();
        }
    }

    private void tickDodgeState() {
        var cooldown = dodgeCooldownTicks.get();

        if (cooldown > 0) {
            dodgeCooldownTicks.set(cooldown - 1);
        }

        var buff = dodgeBuffTicks.get();

        if (buff > 0) {
            // The buff's tick count is saved but its speed modifier is not, so after a reload the buff showed with no
            // speed. Applying it here is safe to repeat (the modifier is only added when missing).
            if (buff - 1 > 0) {
                applyDodgeSpeedModifier();
            }

            dodgeBuffTicks.set(buff - 1);
            spawnDodgeBuffParticles();

            if (buff - 1 <= 0) {
                removeDodgeSpeedModifier();
            }
        }
    }

    /**
     * The blue-to-white shimmer that says the speed buff is up. Server-side sendParticles, so every player in range
     * sees it.
     */
    private void spawnDodgeBuffParticles() {
        if (tickCount % DODGE_PARTICLE_INTERVAL_TICKS != 0 || !(level() instanceof ServerLevel serverLevel)) {
            return;
        }

        serverLevel.sendParticles(
            new DustColorTransitionOptions(
                DODGE_PARTICLE_FROM_COLOUR,
                DODGE_PARTICLE_TO_COLOUR,
                DODGE_PARTICLE_SCALE
            ),
            getX(),
            getY(0.5),
            getZ(),
            DODGE_PARTICLE_COUNT,
            getBbWidth() * 0.5,
            getBbHeight() * 0.4,
            getBbWidth() * 0.5,
            0.0
        );
    }

    /**
     * The dodge lives in {@code hurt}: it has to refuse damage that is already being dealt, which a sensor could only
     * react to afterwards. Gated on distance to the attacker, so fire, falls, acid and anything with no attacker can't
     * be dodged.
     */
    @Override
    public boolean hurt(@NotNull DamageSource damageSource, float damage) {
        if (tryDodge(damageSource)) {
            return false;
        }

        return super.hurt(damageSource, damage);
    }

    private boolean tryDodge(DamageSource damageSource) {
        if (level().isClientSide || !isAlive() || dodgeCooldownTicks.get() > 0) {
            return false;
        }

        // Nothing to sidestep if nobody swung: environmental damage, acid pools and DoT effects fall through.
        if (!(damageSource.getEntity() instanceof LivingEntity attacker)) {
            return false;
        }

        // Bypass-invulnerability sources (/kill, the void) are not attacks and can't be dodged.
        if (damageSource.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            return false;
        }

        if (distanceToSqr(attacker) > DODGE_TRIGGER_RANGE * DODGE_TRIGGER_RANGE) {
            return false;
        }

        beginDodge();
        return true;
    }

    private void beginDodge() {
        dodgeBuffTicks.set(DODGE_BUFF_TICKS);
        dodgeCooldownTicks.set(DODGE_COOLDOWN_TICKS);
        dodgeId.set(dodgeId.get() + 1);
        applyDodgeSpeedModifier();
    }

    /**
     * Transient and id-keyed: not saved, and re-adding the same id refreshes rather than stacks, so repeated dodges
     * can't compound the speed.
     */
    private void applyDodgeSpeedModifier() {
        var attribute = getAttribute(Attributes.MOVEMENT_SPEED);

        if (attribute == null || attribute.getModifier(DODGE_SPEED_MODIFIER_ID) != null) {
            return;
        }

        attribute.addTransientModifier(
            new AttributeModifier(
                DODGE_SPEED_MODIFIER_ID,
                DODGE_SPEED_MULTIPLIER - 1.0,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
            )
        );
    }

    private void removeDodgeSpeedModifier() {
        var attribute = getAttribute(Attributes.MOVEMENT_SPEED);

        if (attribute != null) {
            attribute.removeModifier(DODGE_SPEED_MODIFIER_ID);
        }
    }

    /**
     * Half damage with one arm missing. With both gone the swing never gets here: {@code requiresAnyArm()} refuses it.
     */
    private static void applyQuickDamage(Xenomorph xenomorph, LivingEntity target) {
        if (!ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        var bothArms = !MirroredAttackSide.isArmDetached(xenomorph, true)
            && !MirroredAttackSide.isArmDetached(xenomorph, false);
        var fraction = bothArms ? QUICK_DAMAGE_FRACTION : QUICK_DAMAGE_FRACTION * QUICK_MISSING_ARM_PENALTY;

        xenomorph.swing(InteractionHand.MAIN_HAND);
        ScaledDamage.hurtScaled(xenomorph, target, fraction);
    }

    /**
     * Armour bypass comes from the damage type, which is in BLib's {@code bypasses_armor_only}: armour and toughness
     * are skipped while a raised shield, protection enchantments and resistance still apply. Vanilla MAGIC did this
     * once, but it also passed through shields, let witches shrug most of it off and read "killed by magic".
     */
    private static void applyChargeDamage(Xenomorph xenomorph, LivingEntity target) {
        if (!ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        xenomorph.swing(InteractionHand.MAIN_HAND);

        var registry = xenomorph.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE);
        var piercing = new DamageSource(
            registry.getHolderOrThrow(com.alien.common.registry.key.AlienDamageTypeKeys.RAZOR_CLAW_CHARGE),
            xenomorph
        );
        var damage = (float) xenomorph.getAttributeValue(Attributes.ATTACK_DAMAGE) * CHARGE_DAMAGE_FRACTION;

        target.hurt(piercing, damage);
    }

    @Override
    public Agent.Builder<RazorClaw> blib$applyGOAPAgentProperties(Agent.Builder<RazorClaw> agentBuilder) {
        return RazorClawGOAP.applyAgentProperties(agentBuilder);
    }

    /**
     * The attacks this caste's animator draws with a crawl clip when prone (bite, claw, tail), so the ones it may use
     * on a wall or ceiling. See Xenomorph.isAttackDrawnProne. Not the flurry, charge or spin: those are always drawn
     * standing.
     */
    @Override
    public boolean isAttackDrawnProne(AttackType attack) {
        return attack == CLAW || attack == BITE || attack == TAIL;
    }

    @Override
    public @Nullable Graph<RazorClaw> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(RazorClawGOAP.GRAPH);
    }

    @Override
    public boolean doHurtTarget(@NotNull Entity entity) {
        var result = super.doHurtTarget(entity);

        if (result && entity instanceof LivingEntity livingEntity) {
            livingEntity.addEffect(
                new MobEffectInstance(
                    AlienMobEffects.getBloodLossHolder(),
                    BLOOD_LOSS_DURATION_IN_TICKS,
                    0
                )
            );
        }

        return result;
    }

    public RazorClawAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.RAZOR_CLAW, alienVariant);
    }
}
