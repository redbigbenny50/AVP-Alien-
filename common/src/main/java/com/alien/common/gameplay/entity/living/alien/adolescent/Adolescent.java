package com.alien.common.gameplay.entity.living.alien.adolescent;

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
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.data_sync.v1.DataAccessor;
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
 * The adolescent extends {@link Xenomorph} so {@code GrowthManager} routes its growth through the cocoon pipeline and
 * its molt clips play. It is still a coward: it stays out of the {@code avp_alien:xenomorphs} tag that most hive logic
 * filters on, and {@link #setTarget} only admits prey and whatever has it cornered.
 */
public class Adolescent extends Xenomorph implements GOAPUser<Adolescent> {

    private static final Graph<Adolescent> GOAP_GRAPH = JuvenileGOAP.buildGraph();

    /**
     * The juvenile's two small attacks. Limb requirements are real: no head means no bite, no arms means no swipe.
     */
    public static final AttackType BITE = AttackType.builder("adolescent_bite")
        .requiresHead()
        .defaultDurationInTicks(15)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType SWIPE = AttackType.builder("adolescent_swipe")
        .requiresAnyArm()
        .defaultDurationInTicks(15)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    /**
     * An attack config only says what a swing looks like; {@link #setTarget} decides whether one happens. Crawling is
     * off: at 0.7 x 0.7 it fits anywhere already, it has no limb definitions to lose a leg, and its animator has no
     * crawl branch.
     */
    private static final XenomorphConfig CONFIG = XenomorphConfig
        .builder(XenomorphPathConfig.SMALL_DOOR, alienVariant -> getType(alienVariant, false))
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

    public static AttributeSupplier.Builder createAdolescentAttributes() {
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

    private static final String NBT_HAS_DORSAL_TUBES = "hasDorsalTubes";

    public final DataAccessor<Boolean> hasDorsalTubes;

    private final AdolescentAnimationDispatcher animationDispatcher;

    public Adolescent(EntityType<? extends Adolescent> entityType, Level level) {
        super(entityType, level, CONFIG);

        this.hasDorsalTubes = new DataAccessor<>(this, AlienDataSyncKeys.ADOLESCENT_HAS_DORSAL_TUBES.get());

        this.animationDispatcher = new AdolescentAnimationDispatcher(this);

        // Use the GrowthManager Xenomorph already builds, ticks and saves; a second one would grow it twice per tick.
        // Adult castes molt on triggers, so only the grow-over-time flag differs.
        getGrowthManager().setGrowOverTime(true);
    }

    @Override
    public @Nullable EntityType<? extends Alien> getTypeForVariant(AlienVariant alienVariant) {
        return getType(alienVariant, isRoyal());
    }

    @Override
    protected void registerGoals() {
        // Priority order is the behaviour: melee sits above avoid, so once a target exists (prey or a cornering
        // attacker) fighting beats fleeing. Avoid still runs against everything else.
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
                    // Prey is excluded from the flee list, or the avoid and hunt goals would fight over the same entity
                    // every tick.
                    : !BLibEntityPredicates.isInvulnerable(entity) && !JuvenilePrey.isPrey(entity)
            )
        );
        goalSelector.addGoal(7, new WaterAvoidingRandomStrollGoal(this, 0.5));
        targetSelector.addGoal(1, new HuntPreyGoal(this));
    }

    @Override
    public void tick() {
        // No growthManager.tick() here: Xenomorph.tick already ticks it.
        super.tick();
        // Eat a spent egg / spent facehugger lying next to us to skip a molt phase (and clear the litter).
        com.alien.common.gameplay.entity.living.alien.MoltFeeding.tickFeeding(this);

        if (!level().isClientSide) {
            getHostType().ifSome(hostType -> hasDorsalTubes.set(!hostType.is(AlienEntityTypeTags.RUNNER_HOSTS)));
            updateSelfDefence();
        }
    }

    /**
     * Admits only prey and the attacker of a cornered juvenile. Checked here rather than in the goals because many hive
     * systems call {@code setTarget} directly. A juvenile chased across open ground keeps running.
     */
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

    /**
     * Keeps the cornered latch current and lets the juvenile turn on whatever has it trapped. The tracker must tick
     * before the attacker is offered, because {@link #setTarget} refuses a threat until the tracker says cornered.
     */
    private void updateSelfDefence() {
        if (!corneredTracker.tick(this)) {
            return;
        }

        var threat = CorneredTracker.threatOf(this);

        if (threat != null && getTarget() != threat) {
            setTarget(threat);
        }
    }

    /**
     * A kill is a meal and skips part of the growth stage ({@code GrowthManager.feedOnMeal}). Not limited to prey: a
     * cornered juvenile that kills its attacker still gets to eat.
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

        if (compoundTag.contains(NBT_HAS_DORSAL_TUBES)) {
            hasDorsalTubes.set(compoundTag.getBoolean(NBT_HAS_DORSAL_TUBES));
        }
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);

        compoundTag.putBoolean(NBT_HAS_DORSAL_TUBES, hasDorsalTubes.get());
    }

    public AdolescentAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static @Nullable EntityType<? extends Alien> getType(AlienVariant alienVariant, boolean isRoyal) {
        if (isRoyal) {
            return switch (alienVariant) {
                case NORMAL -> AlienEntityTypes.ROYAL_ADOLESCENT.get();
                case NETHER -> AlienEntityTypes.ROYAL_NETHER_ADOLESCENT.get();
                case ABERRANT -> AlienEntityTypes.ROYAL_ABERRANT_ADOLESCENT.get();
                case IRRADIATED -> null;
            };
        }

        return switch (alienVariant) {
            case NORMAL -> AlienEntityTypes.ADOLESCENT.get();
            case NETHER -> AlienEntityTypes.NETHER_ADOLESCENT.get();
            case ABERRANT -> AlienEntityTypes.ABERRANT_ADOLESCENT.get();
            case IRRADIATED -> null;
        };
    }

    /**
     * The juvenile is a GOAP agent so the inherited {@code getActiveGOAPGraph} swap to {@code CocoonGOAP.GRAPH} has
     * something to run; without it a prepared cocoon sat pending forever. See {@link JuvenileGOAP}.
     */
    @Override
    public Agent.Builder<Adolescent> blib$applyGOAPAgentProperties(Agent.Builder<Adolescent> agentBuilder) {
        return JuvenileGOAP.applyAgentProperties(agentBuilder);
    }

    @Override
    public @Nullable Graph<Adolescent> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(GOAP_GRAPH);
    }
}
