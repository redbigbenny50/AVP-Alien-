package com.alien.common.gameplay.effect;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.model.alien.Host;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.util.AlienEmbryoUtil;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Growth Suppression potion effect (instant, drink or splash). On a xenomorph it sets the suppressed flag, freezing
 * molting and growth until Metamorphosis clears it. On a host carrying a chestburster each dose resets the burst clock
 * to {@link #DELAY_IN_TICKS} remaining, but risks jelly sickness that ratchets hidden toxicity up to tier IV; a dose at
 * IV grants no time and instead either withers the embryo (death sentence) or kills the burster (mercy). Counters live
 * on the {@link Host} and reset when the embryo leaves.
 */
public class GrowthSuppressionStatusEffect extends MobEffect {

    private static final int JELLY_PARTICLE_COLOR = 0x7B5CA8;

    /** Five Minecraft days: what every successful dose resets the remaining gestation to. */
    public static final int DELAY_IN_TICKS = 5 * 24000;

    private static final double BASE_SICKNESS_CHANCE = 0.32;

    private static final double SICKNESS_CHANCE_PER_DOSE = 0.08;

    private static final int MAX_TOXICITY = 4;

    /**
     * One line per toxicity rung. The sickness has no distinct visual tell, so this is how a player reads the ladder;
     * the last line warns that the next dose flips the coin.
     */
    private static final String[] SICKNESS_MESSAGES = {
        "You feel movement in your chest",
        "The movement in your chest shifts, and will not settle",
        "Something thrashes behind your ribs",
        "Your chest is burning. The sickness has nowhere left to climb - one more dose and it decides for you"
    };

    /** Colours escalate with the words. */
    private static final ChatFormatting[] SICKNESS_COLOURS = {
        ChatFormatting.YELLOW,
        ChatFormatting.GOLD,
        ChatFormatting.RED,
        ChatFormatting.DARK_RED
    };

    /** Jelly Sickness durations per tier (I-IV); short on purpose - the danger is the ratchet, not the damage. */
    private static final int[] SICKNESS_DURATION_TICKS = { 200, 240, 300, 400 };

    /** Wither II for 30 seconds, both as the death sentence and the survivor's ordeal. */
    private static final int WITHERING_DURATION_TICKS = 30 * 20;

    private static final int WITHERING_AMPLIFIER = 1;

    /** One minute, matching the potions. */
    private static final int HIVES_BANE_DURATION_TICKS = 20 * 60;

    /**
     * The age an arrested baby is pinned at. Babies start at -24000 and climb one per tick, so this is over a year and
     * a half of loaded ticking from adulthood, and feeding (200 ticks per wheat) cannot realistically rescue it.
     */
    private static final int ARRESTED_BABY_AGE = -1_000_000_000;

    /**
     * Anything below this was arrested by this effect, not born recently. Public so MetamorphosisStatusEffect (the
     * cure) uses the same measure.
     */
    public static final int ARRESTED_BABY_THRESHOLD = -100_000;

    public GrowthSuppressionStatusEffect() {
        super(MobEffectCategory.HARMFUL, JELLY_PARTICLE_COLOR);
    }

    @Override
    public boolean isInstantenous() {
        return true;
    }

    @Override
    public void applyInstantenousEffect(
        @Nullable Entity source,
        @Nullable Entity indirectSource,
        @NotNull LivingEntity target,
        int amplifier,
        double health
    ) {
        if (target.level().isClientSide) {
            return;
        }

        if (target instanceof Alien alien) {
            alien.setPoisoned(true);
            return;
        }

        if (target instanceof Host host && host.getEmbryoType().isSome()) {
            handleHostDose(target, host);
            return;
        }

        // A baby has its own growth to suppress: the first dose arrests it. Later doses fall through as wasted doses.
        if (target instanceof AgeableMob ageable && ageable.isBaby()) {
            if (ageable.getAge() > ARRESTED_BABY_THRESHOLD) {
                ageable.setAge(ARRESTED_BABY_AGE);
                return;
            }
        }

        // Nothing to hold back, so the jelly is just venom (see HivesBaneStatusEffect). Covers unimplanted players,
        // adults
        // and already-arrested babies, which makes the splash version a weapon.
        target.addEffect(new MobEffectInstance(AlienMobEffects.getHivesBaneHolder(), HIVES_BANE_DURATION_TICKS, 0));
    }

    private static void handleHostDose(LivingEntity hostEntity, Host host) {
        // A survivor of a cheated death sentence: the potion is spent for this implantation.
        if (host.isSuppressionSpent()) {
            if (hostEntity instanceof Player player) {
                player.displayClientMessage(
                    Component.literal("You feel movement in your chest, the potions no longer effective")
                        .withStyle(ChatFormatting.RED),
                    false
                );
            }
            return;
        }

        // Toxicity maxed: this dose grants nothing and flips the coin instead.
        if (host.getJellyToxicity() >= MAX_TOXICITY) {
            host.setSuppressionSpent(true);

            if (hostEntity.getRandom().nextBoolean()) {
                // Death sentence: the embryo is withered now, not at the death.
                host.setEmbryoWithered(true);
            } else {
                // Mercy: the burster dies; the host endures the withering.
                host.removeEmbryo();
            }

            hostEntity.addEffect(
                new MobEffectInstance(MobEffects.WITHER, WITHERING_DURATION_TICKS, WITHERING_AMPLIFIER)
            );
            return;
        }

        // Normal dose: reset the clock to five days remaining (never stacks), then gamble.
        var doses = host.getSuppressionDoseCount() + 1;
        host.setSuppressionDoseCount(doses);
        host.setEmbryoGrowthTimeInTicks(AlienEmbryoUtil.BURST_TIME_IN_TICKS - DELAY_IN_TICKS);

        var sicknessChance = Math.min(BASE_SICKNESS_CHANCE + SICKNESS_CHANCE_PER_DOSE * (doses - 1), 1.0);

        if (hostEntity.getRandom().nextDouble() < sicknessChance) {
            var toxicity = Math.min(host.getJellyToxicity() + 1, MAX_TOXICITY);
            host.setJellyToxicity(toxicity);
            hostEntity.addEffect(
                new MobEffectInstance(
                    AlienMobEffects.getJellySicknessHolder(),
                    SICKNESS_DURATION_TICKS[toxicity - 1],
                    toxicity - 1
                )
            );

            // A message on every rung, since the roll is random and the player otherwise can't tell the ladder is
            // climbing.
            if (hostEntity instanceof Player warnedPlayer) {
                var rung = Math.min(toxicity, SICKNESS_MESSAGES.length) - 1;
                warnedPlayer.displayClientMessage(
                    Component.literal(SICKNESS_MESSAGES[rung]).withStyle(SICKNESS_COLOURS[rung]),
                    false
                );
            }
        }
    }
}
