package com.alien.common.gameplay.entity.living.alien.xenomorph.spitter;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.CrawlAttack;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.ai.SpitterGOAP;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienSoundEvents;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class Spitter extends Xenomorph implements GOAPUser<Spitter> {

    /**
     * Prone attacks: a spitter down a leg must use only crawl attacks. The crawl preference in
     * {@code XenomorphAttackConfig} restricts a crawling caste to crawl attacks only if it has some, so these must
     * exist.
     */
    /** Slightly softer than a standing swing, matching the predalien's crawl claw. */
    private static final float CRAWL_DAMAGE_FRACTION = 0.8F;

    public static final AttackType CRAWL_CLAW = CrawlAttack.create(
        "spitter_crawl_claw",
        CRAWL_DAMAGE_FRACTION,
        CrawlAttack.Limb.ARM,
        16
    );

    /** Head, not arm, so a crawling spitter that has also lost both arms still has a bite. */
    public static final AttackType CRAWL_BITE = CrawlAttack.create(
        "spitter_crawl_bite",
        CRAWL_DAMAGE_FRACTION,
        CrawlAttack.Limb.HEAD,
        14
    );

    public static final AttackType CLAW = AttackType.builder("spitter_claw")
        .requiresAnyArm()
        .defaultDurationInTicks(20)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType BITE = AttackType.builder("spitter_bite")
        .requiresHead()
        .defaultDurationInTicks(10)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType TAIL = AttackType.builder("spitter_tail")
        .requiresTail()
        .defaultDurationInTicks(19)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType SPIT = AttackType.builder("spitter_spit")
        .requiresHead()
        .defaultDurationInTicks(20)
        .damageApplicator((xenomorph, target) -> {})
        .build();

    private static final XenomorphConfig CONFIG = XenomorphConfig.builder(XenomorphPathConfig.MEDIUM_TALL, Spitter::getType)
        .attackConfig(
            XenomorphAttackConfig.builder()
                .addRegular(CLAW)
                .addRegular(BITE)
                .addRegular(CRAWL_CLAW)
                .addRegular(CRAWL_BITE)
                .addRegular(TAIL)
                .build()
        )
        .build();

    private final SpitterAnimationDispatcher animationDispatcher;

    private final SpitterData spitterData;

    /**
     * True while the spitter is on all fours. Read by SpitterAnimator for the idle and attack set, and by
     * StandardXenomorphLimbHitboxes to replay the matching clip server-side. See {@link #updateQuadPosture()}.
     */
    public final DataAccessor<Boolean> isQuadPosture;

    /**
     * Entity id of what it is aiming at while holding a wall or ceiling, or -1. Synced; SpitterAnimator turns the head.
     * See AlienDataSyncKeys.SPITTER_SURFACE_AIM_TARGET_ID.
     */
    public final DataAccessor<Integer> surfaceAimTargetId;

    public Spitter(EntityType<? extends Spitter> entityType, Level level) {
        super(entityType, level, CONFIG);
        this.animationDispatcher = new SpitterAnimationDispatcher(this);
        this.spitterData = new SpitterData();
        this.isQuadPosture = new DataAccessor<>(this, AlienDataSyncKeys.SPITTER_IS_QUAD_POSTURE.get());
        this.surfaceAimTargetId = new DataAccessor<>(this, AlienDataSyncKeys.SPITTER_SURFACE_AIM_TARGET_ID.get());
    }

    @Override
    public void tick() {
        super.tick();

        if (!level().isClientSide) {
            updateQuadPosture();
            updateSurfaceAim();
        }
    }

    /**
     * Spitting from a wall or ceiling. With its target in range and sight it stays put and spits, but the body is left
     * as the climb has it: only the head turns (target id synced via {@link #surfaceAimTargetId}, turned in
     * SpitterAnimator), and it plays its own {@code crawl.attack.spit} clip so the body isn't stood up off the wall.
     *
     * @param target what it is aiming at
     */
    public void aimFromSurface(LivingEntity target) {
        spitterData.aimFromSurface(target.getId(), tickCount);
    }

    private void updateSurfaceAim() {
        var aim = isClimbingSurface() ? spitterData.surfaceAimTargetId(tickCount) : -1;

        if (surfaceAimTargetId.get() != aim) {
            surfaceAimTargetId.set(aim);
        }
    }

    /** A spitter aiming from a wall stays on it. */
    @Override
    public int blib$surfaceHoldLimitTicks() {
        return spitterData.surfaceAimTargetId(tickCount) != -1 ? SURFACE_AIM_HOLD_LIMIT_TICKS : super.blib$surfaceHoldLimitTicks();
    }

    /** Five minutes: longer than any stand-off, and still an end if something has gone wrong. */
    private static final int SURFACE_AIM_HOLD_LIMIT_TICKS = 20 * 60 * 5;

    /**
     * The posture latch: running and lunging drop it onto all fours, walking and spitting stand it up, standing still
     * holds what it was (quad.idle exists for this). Frozen while an attack runs, because the limb hitboxes ask for the
     * clip every tick of a swing while the dispatcher asks once at the start; a mid-swing change would split them.
     */
    private void updateQuadPosture() {
        // Frozen mid-swing, and the swing itself was started from whatever posture was current.
        if (isAttacking()) {
            return;
        }

        // Crawling, swimming and airborne have their own clip sets that are not quad, so they stand it back up.
        if (getCrawlingManager().isCrawling() || isUnderWater() || !onGround()) {
            isQuadPosture.set(false);
            return;
        }

        // Running or pouncing puts it down; both are quad clips.
        if (isMovingQuickly.get() || isLunging.get()) {
            isQuadPosture.set(true);
            return;
        }

        // Walking stands it up - there is no quad walk clip.
        if (isMovingHorizontally.get()) {
            isQuadPosture.set(false);
            return;
        }

        // Standing still: hold.
    }

    /**
     * Stands the spitter up for its signature attack: the spit is a biped clip with no quad version. {@code attackType}
     * is already set here, and {@link #updateQuadPosture()} freezes during the attack, so the whole swing runs upright.
     */
    @Override
    public void beginAttack(int durationInTicks) {
        if (!level().isClientSide && attackType.get() == SPIT) {
            isQuadPosture.set(false);
        }

        super.beginAttack(durationInTicks);
    }

    public static AttributeSupplier.Builder createSpitterAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 12.0F)
            .add(Attributes.ARMOR_TOUGHNESS, 6.0F)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 0.4F)
            .add(Attributes.FOLLOW_RANGE, 35F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0.5f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 2F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.1F);
    }

    @Override
    public Agent.Builder<Spitter> blib$applyGOAPAgentProperties(Agent.Builder<Spitter> agentBuilder) {
        return SpitterGOAP.applyAgentProperties(agentBuilder);
    }

    @Override
    public @Nullable Graph<Spitter> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(SpitterGOAP.GRAPH);
    }

    /**
     * The spit has its own clip for a wall or ceiling (crawl.attack.spit), so it may be used there. See
     * Xenomorph.isAttackDrawnProne.
     */
    @Override
    public boolean isAttackDrawnProne(AttackType attack) {
        return attack == SPIT;
    }

    public SpitterData getSpitterData() {
        return spitterData;
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);
        spitterData.load(compoundTag);
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);
        spitterData.save(compoundTag);
    }

    public SpitterAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        return switch (alienVariant) {
            case NORMAL -> AlienEntityTypes.SPITTER.get();
            case NETHER -> AlienEntityTypes.NETHER_SPITTER.get();
            case ABERRANT -> AlienEntityTypes.ABERRANT_SPITTER.get();
            case IRRADIATED -> AlienEntityTypes.IRRADIATED_SPITTER.get();
        };
    }

    /** Its walk and run clips are paced to its real speed, so the run clip takes over sooner (see Alien). */
    @Override
    protected double runAnimationSpeedThresholdMultiplier() {
        return PACED_RUN_ANIMATION_SPEED_THRESHOLD_MULTIPLIER;
    }
}
