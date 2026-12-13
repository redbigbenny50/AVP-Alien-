package com.alien.common.gameplay.entity.living.alien.predalien_adolescent;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.adolescent.ai.CorneredTracker;
import com.alien.common.gameplay.entity.living.alien.adolescent.ai.HuntPreyGoal;
import com.alien.common.gameplay.entity.living.alien.adolescent.ai.JuvenileFeeding;
import com.alien.common.gameplay.entity.living.alien.adolescent.ai.JuvenileMeleeGoal;
import com.alien.common.gameplay.entity.living.alien.adolescent.ai.JuvenilePrey;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.juvenile.JuvenileGOAP;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.entity.v1.BLibEntityPredicates;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A {@link Xenomorph}, like {@code Adolescent}, because {@code GrowthManager} only routes xenomorphs through the cocoon
 * pipeline (so its {@code molt.predalien.*} clips play). As with {@code Adolescent}: no hive attack config, outside the
 * {@code avp_alien:xenomorphs} tag, and {@link #setTarget} refuses anything but prey or whatever corners it.
 */
public class PredalienAdolescent extends Xenomorph implements GOAPUser<PredalienAdolescent> {

    private static final Graph<PredalienAdolescent> GOAP_GRAPH = JuvenileGOAP.buildGraph();

    public static final AttackType BITE = AttackType.builder("predalien_adolescent_bite")
        .requiresHead()
        .defaultDurationInTicks(15)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType SWIPE = AttackType.builder("predalien_adolescent_swipe")
        .requiresAnyArm()
        .defaultDurationInTicks(15)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /** Mirrors {@code Adolescent.CONFIG}; see there for the reasoning. */
    private static final XenomorphConfig CONFIG = XenomorphConfig
        .builder(XenomorphPathConfig.SMALL_DOOR, PredalienAdolescent::getType)
        .attackConfig(
            XenomorphAttackConfig.builder()
                .addRegular(BITE)
                .addRegular(SWIPE)
                .build()
        )
        .healthRegenPerSecond(0.5F)
        .canCrawl(false)
        .canCrawlAfterLegLoss(false)
        .build();

    private final CorneredTracker corneredTracker = new CorneredTracker();

    public static AttributeSupplier.Builder createPredalienAdolescentAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 0f)
            .add(Attributes.ARMOR_TOUGHNESS, 0f)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 0.1F)
            .add(Attributes.FOLLOW_RANGE, 16F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0F)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 0.5F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.025F)
            .add(Attributes.SCALE, 0.7F);
    }

    private final PredalienAdolescentAnimationDispatcher animationDispatcher;

    public PredalienAdolescent(EntityType<? extends PredalienAdolescent> entityType, Level level) {
        super(entityType, level, CONFIG);

        this.animationDispatcher = new PredalienAdolescentAnimationDispatcher(this);

        // Use the inherited GrowthManager; Xenomorph already ticks and saves it, so a second one would double growth.
        getGrowthManager().setGrowOverTime(true);
    }

    /** Prey, or whatever has it cornered; see {@code Adolescent.setTarget}. */
    @Override
    public void setTarget(@Nullable LivingEntity livingEntity) {
        if (livingEntity != null && !mayTarget(livingEntity)) {
            return;
        }

        super.setTarget(livingEntity);
    }

    private boolean mayTarget(LivingEntity candidate) {
        if (JuvenilePrey.isPrey(candidate)) {
            return true;
        }

        return corneredTracker.isCornered(this) && candidate == getLastHurtByMob();
    }

    @Override
    public void tick() {
        super.tick();
        // As the other adolescents: eat a spent egg / spent facehugger lying next to us to skip a molt phase.
        com.alien.common.gameplay.entity.living.alien.MoltFeeding.tickFeeding(this);

        if (level().isClientSide) {
            return;
        }

        if (!corneredTracker.tick(this)) {
            return;
        }

        var threat = CorneredTracker.threatOf(this);

        if (threat != null && getTarget() != threat) {
            setTarget(threat);
        }
    }

    @Override
    public @Nullable EntityType<? extends Alien> getTypeForVariant(AlienVariant alienVariant) {
        return getType(alienVariant);
    }

    @Override
    protected void registerGoals() {
        // Stops wandering once a molt is due, so canStartMolting() (still, no path) can pass and the molt starts when
        // it settles, not only at the forced-molt timeout. Below fighting and fleeing.
        goalSelector.addGoal(5, new com.alien.common.gameplay.entity.living.alien.ai.SettleToMoltGoal(this));
        // Melee above avoid (see Adolescent.registerGoals); a target only exists if it is prey or has it cornered.
        goalSelector.addGoal(2, new JuvenileMeleeGoal(this, 1.1D));
        this.goalSelector.addGoal(
            3,
            new AvoidEntityGoal<>(
                this,
                LivingEntity.class,
                8,
                1,
                1.2,
                entity -> entity instanceof Alien alien
                    ? AlienPredicates.areAliensEnemies(this, alien)
                    : !BLibEntityPredicates.isInvulnerable(entity) && !JuvenilePrey.isPrey(entity)
            )
        );
        goalSelector.addGoal(7, new WaterAvoidingRandomStrollGoal(this, 0.5));
        targetSelector.addGoal(1, new HuntPreyGoal(this));
    }

    /**
     * A kill is a meal: it advances growth ({@code GrowthManager.feedOnMeal}). Not limited to prey, so a cornered
     * juvenile that kills its attacker still feeds; {@code setTarget} stops it from seeking such fights.
     */
    @Override
    public boolean killedEntity(@NotNull ServerLevel level, @NotNull LivingEntity killed) {
        var result = super.killedEntity(level, killed);

        if (result && getGrowthManager().feedOnMeal()) {
            JuvenileFeeding.playEatFeedback(this, killed);
        }

        return result;
    }

    @Override
    protected float getHealthRegenPerSecond() {
        return 0.5F;
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);
    }

    public PredalienAdolescentAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static @Nullable EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.PREDALIEN_ADOLESCENT, alienVariant);
    }

    /**
     * Juveniles are GOAP agents (see {@link JuvenileGOAP}) so {@code getActiveGOAPGraph} can swap in
     * {@code CocoonGOAP.GRAPH} while cocooning; without an agent the cocoon would never start.
     */
    @Override
    public Agent.Builder<PredalienAdolescent> blib$applyGOAPAgentProperties(Agent.Builder<PredalienAdolescent> agentBuilder) {
        return JuvenileGOAP.applyAgentProperties(agentBuilder);
    }

    @Override
    public @Nullable Graph<PredalienAdolescent> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(GOAP_GRAPH);
    }
}
