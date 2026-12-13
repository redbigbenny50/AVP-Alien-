package com.alien.common.gameplay.entity.living.alien.predalien_chestburster;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.juvenile.JuvenileGOAP;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.entity.v1.BLibEntityPredicates;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.AvoidEntityGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * The predalien chestburster. A {@link Xenomorph}, like the ordinary {@code Chestburster}, because the chestburster
 * cocoon runs on the molt pipeline ({@code CocoonManager}) that only xenomorphs have. Same config, goals and juvenile
 * GOAP as the chestburster; growth is saved by the inherited manager under the same NBT keys.
 */
public class PredalienChestburster extends Xenomorph implements GOAPUser<PredalienChestburster>, ChestbursterCocoon.Holder {

    /** As the chestburster's: chestbursters swim poorly and avoid water. */
    private static final XenomorphConfig CONFIG = XenomorphConfig
        .builder(
            XenomorphPathConfig.SMALL_DOOR.withWaterAffinity(XenomorphPathConfig.WaterAffinity.AVOID),
            PredalienChestburster::getType
        )
        .healthRegenPerSecond(0.5F)
        .canCrawl(false)
        .canCrawlAfterLegLoss(false)
        .build();

    private static final Graph<PredalienChestburster> GOAP_GRAPH = JuvenileGOAP.buildGraph();

    public static AttributeSupplier.Builder createPredalienChestbursterAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 0f)
            .add(Attributes.ARMOR_TOUGHNESS, 0f)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 0.1F)
            .add(Attributes.FOLLOW_RANGE, 16F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 0F)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 0.25F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 1.05F)
            .add(Attributes.SCALE, 0.4F);
    }

    private final PredalienChestbursterAnimationDispatcher animationDispatcher;

    private final ChestbursterCocoon.Clock cocoonClock;

    public PredalienChestburster(EntityType<? extends PredalienChestburster> entityType, Level level) {
        super(entityType, level, CONFIG);
        this.animationDispatcher = new PredalienChestbursterAnimationDispatcher(this);
        this.cocoonClock = new ChestbursterCocoon.Clock(this);

        // The inherited GrowthManager (Xenomorph builds, ticks, saves and loads it); only its clock flag differs.
        getGrowthManager().setGrowOverTime(true);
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
                    : !BLibEntityPredicates.isInvulnerable(entity)
            )
        );
        goalSelector.addGoal(7, new WaterAvoidingRandomStrollGoal(this, 0.5));
    }

    @Override
    public void tick() {
        super.tick();
        // growthManager.tick() is not called here: Xenomorph.tick already ticks the inherited one.
        cocoonClock.tick();

        // As the other chestbursters: eat a spent egg / spent facehugger lying next to us to skip a molt phase (and
        // clear the litter), but not from inside a cocoon.
        if (!getCocoonManager().isLocked()) {
            com.alien.common.gameplay.entity.living.alien.MoltFeeding.tickFeeding(this);
        }
    }

    @Override
    protected float getHealthRegenPerSecond() {
        return 0.5F;
    }

    /** A GOAP agent, so the cocoon can tick: CocoonActions.COCOON is the only caller of performCocoonTick(). */
    @Override
    public Agent.Builder<PredalienChestburster> blib$applyGOAPAgentProperties(Agent.Builder<PredalienChestburster> agentBuilder) {
        return JuvenileGOAP.applyAgentProperties(agentBuilder);
    }

    @Override
    public @Nullable Graph<PredalienChestburster> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(GOAP_GRAPH);
    }

    @Override
    public ChestbursterCocoon.Clock getCocoonClock() {
        return cocoonClock;
    }

    public PredalienChestbursterAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public static @Nullable EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.PREDALIEN_CHESTBURSTER, alienVariant);
    }
}
