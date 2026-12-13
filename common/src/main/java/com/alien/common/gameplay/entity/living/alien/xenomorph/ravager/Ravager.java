package com.alien.common.gameplay.entity.living.alien.xenomorph.ravager;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.DamageApplicator;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.ai.RavagerClawAttackActions;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.ai.RavagerGOAP;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.Arrays;

public class Ravager extends Xenomorph implements GOAPUser<Ravager>, com.alien.common.gameplay.entity.CrawlPostureTransitionListener {

    @Override
    public int crawlPostureTransitionTicks(boolean enteringCrawl) {
        return enteringCrawl ? RavagerAnimationRefs.CRAWL_DOWN_TICKS : RavagerAnimationRefs.CRAWL_UP_TICKS;
    }

    public static final double FRONT_AOE_RANGE_IN_BLOCKS = 5.0;

    public static final double FRONT_AOE_CONE_ANGLE_DEGREES = 90.0;

    private static final int ATTACK_DURATION_MULTIPLIER = 3;

    private static final DamageApplicator SINGLE_CLAW_APPLICATOR = (xenomorph, target) -> {
        if (!(xenomorph instanceof Ravager ravager)) {
            return;
        }
        ravager.swing(InteractionHand.MAIN_HAND);
        RavagerClawAttackActions.singleClaw(ravager);
    };

    private static final DamageApplicator DOUBLE_CLAW_APPLICATOR = (xenomorph, target) -> {
        if (!(xenomorph instanceof Ravager ravager)) {
            return;
        }
        ravager.swing(InteractionHand.MAIN_HAND);
        RavagerClawAttackActions.doubleClaw(ravager);
    };

    public static final AttackType CLAW = AttackType.builder("ravager_claw")
        .requiresAnyArm()
        .defaultDurationInTicks(10 * ATTACK_DURATION_MULTIPLIER)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .damageApplicator(SINGLE_CLAW_APPLICATOR)
        .build();

    /**
     * {@code requiresAnyArm}, not {@code requiresBothArms}: with one arm missing it still swings at 50% damage (applied
     * in {@code RavagerClawAttackActions.doubleClaw}); with no arms it can't swing at all.
     */
    public static final AttackType CLAW_DOUBLE = AttackType.builder("ravager_claw_double")
        .requiresAnyArm()
        .defaultDurationInTicks(10 * ATTACK_DURATION_MULTIPLIER)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .damageApplicator(DOUBLE_CLAW_APPLICATOR)
        .build();

    public static final AttackType BITE = AttackType.builder("ravager_bite")
        .requiresHead()
        .defaultDurationInTicks(8 * ATTACK_DURATION_MULTIPLIER)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType TAIL = AttackType.builder("ravager_tail")
        .requiresTail()
        .defaultDurationInTicks(12 * ATTACK_DURATION_MULTIPLIER)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /** Its prone attack. One arm is enough; losing both disarms it, and it can no longer attack and should retreat. */
    public static final AttackType CRAWL_ATTACK = AttackType.builder("ravager_crawl_attack")
        .crawlAttack()
        .requiresAnyArm()
        .defaultDurationInTicks(10 * ATTACK_DURATION_MULTIPLIER)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /**
     * The underwater swipe uses both claws (swim.attack.claws), so it follows the double-claw rule: one arm is enough
     * at half damage, and with no arms it can't swing at all.
     */
    public static final AttackType SWIM_ATTACK = AttackType.builder("ravager_swim_attack")
        .requiresAnyArm()
        .defaultDurationInTicks(10 * ATTACK_DURATION_MULTIPLIER)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .damageApplicator(Ravager::applySwimAttackDamage)
        .build();

    /** Damage share of the underwater swipe with one arm missing. */
    private static final float SWIM_ATTACK_MISSING_ARM_PENALTY = 0.5F;

    private static void applySwimAttackDamage(Xenomorph xenomorph, LivingEntity target) {
        if (!com.alien.common.gameplay.entity.living.alien.xenomorph.ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        var bothArms = !com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide.isArmDetached(xenomorph, true)
            && !com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide.isArmDetached(xenomorph, false);

        xenomorph.swing(InteractionHand.MAIN_HAND);
        com.alien.common.gameplay.entity.living.alien.xenomorph.ScaledDamage.hurtScaled(
            xenomorph,
            target,
            bothArms ? 1.0F : SWIM_ATTACK_MISSING_ARM_PENALTY
        );
    }

    private static final XenomorphConfig CONFIG = XenomorphConfig.builder(XenomorphPathConfig.LARGE, Ravager::getType)
        .attackConfig(
            XenomorphAttackConfig.builder()
                .addTriggered(RavagerSpecialCleaveAttack.ATTACK)
                .build()
        )
        .parallelDigCount(2)
        .pushedByFluid(false)
        .build();

    public static AttributeSupplier.Builder createRavagerAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 16.0F)
            .add(Attributes.ARMOR_TOUGHNESS, 18.0F)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 0.75F)
            .add(Attributes.FOLLOW_RANGE, 35F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.7f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 8F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.2F);
    }

    private final RavagerAnimationDispatcher animationDispatcher;

    public Ravager(EntityType<? extends Ravager> entityType, Level level) {
        super(entityType, level, CONFIG);
        this.animationDispatcher = new RavagerAnimationDispatcher(this);
    }

    @Override
    public Agent.Builder<Ravager> blib$applyGOAPAgentProperties(Agent.Builder<Ravager> agentBuilder) {
        return RavagerGOAP.applyAgentProperties(agentBuilder);
    }

    /**
     * The attacks this caste's animator draws with a crawl clip when prone (the bite), so the ones it may use on a wall
     * or ceiling. See Xenomorph.isAttackDrawnProne. Its crawl attack needs no entry; claws, tail and cleave are drawn
     * standing.
     */
    @Override
    public boolean isAttackDrawnProne(AttackType attack) {
        return attack == BITE;
    }

    @Override
    public @Nullable Graph<Ravager> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(RavagerGOAP.GRAPH);
    }

    @Override
    public void runAttackAnimations() {
        var attack = selectAttack();

        if (attack != null) {
            startAttack(attack, getTarget());
        }
    }

    private @Nullable AttackType selectAttack() {
        // A crawler (including one on a wall or ceiling) never falls through to the standing set. Returning null when
        // it has no usable crawl attack hands it to the retreat behaviour instead of standing it up to swing.
        if (isProne()) {
            return canUseAttack(CRAWL_ATTACK) ? CRAWL_ATTACK : null;
        }

        if (isUnderWater() && canUseAttack(SWIM_ATTACK)) {
            return SWIM_ATTACK;
        }

        if (getNearbyCloseAttackTargetCount() > 1) {
            var closeAttack = selectRandomUsableAttack(CLAW, CLAW_DOUBLE);

            if (closeAttack != null) {
                return closeAttack;
            }
        }

        return selectRandomUsableAttack(CLAW, CLAW_DOUBLE, BITE, TAIL);
    }

    private @Nullable AttackType selectRandomUsableAttack(AttackType... attacks) {
        var usableAttacks = Arrays.stream(attacks)
            .filter(this::canUseAttack)
            .toList();

        if (usableAttacks.isEmpty()) {
            return null;
        }

        return usableAttacks.get(random.nextInt(usableAttacks.size()));
    }

    private long getNearbyCloseAttackTargetCount() {
        var closeTargetRangeSquared = FRONT_AOE_RANGE_IN_BLOCKS * FRONT_AOE_RANGE_IN_BLOCKS;

        return getEntitySenseCache()
            .getByClass(LivingEntity.class)
            .stream()
            .filter(target -> distanceToSqr(target) <= closeTargetRangeSquared)
            .filter(target -> getSensing().hasLineOfSight(target))
            .filter(target -> AlienPredicates.canTarget(this, target))
            .count();
    }

    public RavagerAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.RAVAGER, alienVariant);
    }
}
