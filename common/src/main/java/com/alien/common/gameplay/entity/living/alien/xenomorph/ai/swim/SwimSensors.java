package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.swim;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;

public class SwimSensors {

    /**
     * The shallowest water that can count as swimmable for any creature, so a poured bucket or a one-deep puddle never
     * does.
     */
    private static final double SHALLOW_WATER_DEPTH = 1.0;

    /**
     * Deep enough that this creature is swimming rather than wading: half its height, at least one block. Every swim
     * decision uses this, not isInWater(), which is true in a single wet block.
     */
    public static boolean isSubmerged(Xenomorph xenomorph) {
        // A nether strain treats lava exactly like water, swim decisions included.
        var inLava = xenomorph.isNetherAfflicted() && xenomorph.isInLava();

        if (!xenomorph.isInWater() && !inLava) {
            return false;
        }

        var depth = Math.max(
            xenomorph.getFluidHeight(net.minecraft.tags.FluidTags.WATER),
            inLava ? xenomorph.getFluidHeight(net.minecraft.tags.FluidTags.LAVA) : 0.0D
        );
        var needed = Math.max(SHALLOW_WATER_DEPTH, standingHeight(xenomorph) * 0.5D);

        if (depth > needed) {
            return true;
        }

        // Under water the box shrinks, and fluid height only counts the blocks the box overlaps, so a small box inside
        // one block reads at most 1.0 even in deep water. Probe the column at the depth the rule asks for instead.
        var probe = net.minecraft.core.BlockPos.containing(xenomorph.getX(), xenomorph.getY() + needed, xenomorph.getZ());
        var fluid = xenomorph.level().getFluidState(probe);
        return fluid.is(net.minecraft.tags.FluidTags.WATER) || (inLava && fluid.is(net.minecraft.tags.FluidTags.LAVA));
    }

    /**
     * The creature's full standing height. Its box shrinks under water (and while crawling), so anything that sizes a
     * landing spot or a depth rule reads this rather than the current box.
     */
    public static double standingHeight(Xenomorph xenomorph) {
        return xenomorph.getType().getDimensions().height() * xenomorph.getScale();
    }

    public static final Sensor.Mono<Xenomorph, Boolean> NEEDS_WATER_TO_LAND_TRANSITION = Sensors.map(
        StateKey.sensed("needs_water_to_land_transition"),
        xenomorph -> {
            if (!isSubmerged(xenomorph)) {
                return false;
            }

            var target = xenomorph.getTarget();

            return target != null && !target.isInWater();
        }
    );

    /**
     * In water with nothing to chase: the trigger for {@code SwimToShoreAction}. The exact complement of
     * {@link #NEEDS_WATER_TO_LAND_TRANSITION} (which needs a target out of the water), so both can never be eligible.
     */
    public static final Sensor.Mono<Xenomorph, Boolean> IS_STRANDED_IN_WATER = Sensors.map(
        StateKey.sensed("is_stranded_in_water"),
        xenomorph -> isSubmerged(xenomorph) && xenomorph.getTarget() == null
    );

    private SwimSensors() {
        throw new UnsupportedOperationException();
    }
}
