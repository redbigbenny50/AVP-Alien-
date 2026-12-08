package com.alien.common.gameplay.entity.living.alien.xenomorph.crusher;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.HeadbuttAttack;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.ai.CrusherGOAP;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienSoundEvents;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

public class Crusher extends Xenomorph implements GOAPUser<Crusher> {

    public static final AttackType BITE = AttackType.builder("crusher_bite")
        .requiresHead()
        .defaultDurationInTicks(14)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType TAIL = AttackType.builder("crusher_tail")
        .requiresTail()
        .defaultDurationInTicks(17)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /**
     * The headbutt: medium damage, high knockback, and the only attack that throws the target up as well as back.
     * {@code HeadbuttAttack} reuses the backhand's damage and away-vector maths with a much larger vertical component.
     * 0.7 of the crusher's own 10 damage.
     */
    private static final float HEADBUTT_DAMAGE_FRACTION = 0.7F;

    private static final double HEADBUTT_KNOCKBACK_STRENGTH = 0.85;

    private static final double HEADBUTT_VERTICAL_BOOST = 0.62;

    public static final AttackType HEADBUTT = HeadbuttAttack.create(
        "crusher_headbutt",
        HEADBUTT_DAMAGE_FRACTION,
        HEADBUTT_KNOCKBACK_STRENGTH,
        HEADBUTT_VERTICAL_BOOST,
        20
    );

    public static AttributeSupplier.Builder createCrusherAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 14.0F)
            .add(Attributes.ARMOR_TOUGHNESS, 8.0F)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 0.5F)
            .add(Attributes.FOLLOW_RANGE, 35F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.7f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 7F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.2F);
    }

    private final CrusherAnimationDispatcher animationDispatcher;

    public Crusher(EntityType<? extends Crusher> entityType, Level level) {
        super(
            entityType,
            level,
            XenomorphConfig.builder(XenomorphPathConfig.WIDE, Crusher::getType)
                .attackConfig(
                    XenomorphAttackConfig.builder()
                        .addRegular(BITE)
                        .addRegular(TAIL)
                        .addRegular(HEADBUTT)
                        .addTriggered(CrusherChargeAttack.ATTACK)
                        .build()
                )
                .parallelDigCount(2)
                .build()
        );
        this.animationDispatcher = new CrusherAnimationDispatcher(this);
    }

    @Override
    public Agent.Builder<Crusher> blib$applyGOAPAgentProperties(Agent.Builder<Crusher> agentBuilder) {
        return CrusherGOAP.applyAgentProperties(agentBuilder);
    }

    /**
     * The attacks the animator draws with a crawl clip when prone (bite as crawl.attack.bite, tail and headbutt as
     * crawl.attack.left/right), so the ones usable while holding a wall or ceiling. Not the charge or its windup. See
     * Xenomorph.isAttackDrawnProne.
     */
    @Override
    public boolean isAttackDrawnProne(AttackType attack) {
        return attack == BITE || attack == TAIL || attack == HEADBUTT;
    }

    @Override
    public @Nullable Graph<Crusher> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(CrusherGOAP.GRAPH);
    }

    public CrusherAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        return switch (alienVariant) {
            case NORMAL -> AlienEntityTypes.CRUSHER.get();
            case NETHER -> AlienEntityTypes.NETHER_CRUSHER.get();
            case ABERRANT -> AlienEntityTypes.ABERRANT_CRUSHER.get();
            case IRRADIATED -> AlienEntityTypes.IRRADIATED_CRUSHER.get();
        };
    }
}
