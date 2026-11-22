package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.lunge;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackLimbRequirement;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Compose2;
import com.just.ai.goap.sensor.Sensors;
import com.just.core.functional.option.Option;
import net.minecraft.world.entity.LivingEntity;

public class LungeSensors {

    public static <T extends Xenomorph> Compose2<T, Option<LivingEntity>, Boolean, Boolean> createLungeRangeSensor(LungeConfig config) {
        return Sensors.compose(
            GOAPSensors.NEAREST_ATTACKABLE_TARGET.key(),
            GOAPSensors.IS_ON_GROUND.key(),
            StateKey.sensed("is_target_in_lunge_range"),
            (xenomorph, attackTargetOption, isOnGround) -> {
                if (!isOnGround || attackTargetOption.isNone() || !hasRequiredLegs(xenomorph)) {
                    return false;
                }

                if (!isLungeCooldownExpired(xenomorph, config)) {
                    return false;
                }

                var attackTarget = attackTargetOption.unwrap();

                return isInLungeRange(xenomorph, attackTarget, config)
                    && xenomorph.getSensing().hasLineOfSight(attackTarget);
            }
        );
    }

    public static boolean hasRequiredLegs(Xenomorph xenomorph) {
        return XenomorphAttackLimbRequirement.ALL_LEGS.isSatisfiedBy(xenomorph);
    }

    private static boolean isLungeCooldownExpired(Xenomorph xenomorph, LungeConfig config) {
        var ticksSinceLastLunge = xenomorph.tickCount - xenomorph.getXenomorphData().getLastLungeTick();
        return ticksSinceLastLunge >= config.cooldownInTicks();
    }

    private static boolean isInLungeRange(Xenomorph xenomorph, LivingEntity target, LungeConfig config) {
        var dx = xenomorph.getX() - target.getX();
        var dz = xenomorph.getZ() - target.getZ();
        var horizontalDistanceSquared = dx * dx + dz * dz;

        var minimumRangeSquared = config.minRangeInBlocks() * config.minRangeInBlocks();
        var maximumRangeSquared = config.maxRangeInBlocks() * config.maxRangeInBlocks();

        if (horizontalDistanceSquared > maximumRangeSquared) {
            return false;
        }

        // Nov 10 - [tester] xenos "launching" up the face of a temple at prey on its roof, "crawling on air". A target
        // well ABOVE is climbed to now, not leapt at: a lunge may rise at most a ledge's height. Downward pounces keep
        // their full range, and with climbing switched off (game rule, caste) the old upward leap is the way up.
        if (xenomorph.isSurfaceClimbCapableNow() && target.getY() - xenomorph.getY() > MAX_LUNGE_RISE_WHEN_CLIMBING) {
            return false;
        }

        var dy = Math.abs(xenomorph.getY() - target.getY());
        var verticalDistanceSquared = dy * dy;

        if (verticalDistanceSquared > maximumRangeSquared) {
            return false;
        }

        var minimumVerticalLungeRange = xenomorph.getBbHeight() * xenomorph.getBbHeight();
        var isTargetTooCloseHorizontally = horizontalDistanceSquared < minimumRangeSquared;
        var isTargetTooCloseVertically = dy <= minimumVerticalLungeRange;

        return !isTargetTooCloseHorizontally || !isTargetTooCloseVertically;
    }

    /** The most a lunge may rise, in blocks, for a xenomorph that can climb instead. */
    private static final double MAX_LUNGE_RISE_WHEN_CLIMBING = 3.0;

    private LungeSensors() {
        throw new UnsupportedOperationException();
    }
}
