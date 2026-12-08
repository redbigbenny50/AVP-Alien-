package com.alien.common.gameplay.entity.dismemberment;

import com.blib.api.common.dismemberment.v1.Dismemberable;
import com.blib.api.common.dismemberment.v1.LimbCategories;
import com.blib.api.common.dismemberment.v1.LimbDismemberer;
import com.blib.api.common.dismemberment.v1.entity.DismemberedLimbEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/**
 * Server-side decapitation for ravager attacks: detaches the first registered head-category limb on the target, so any
 * mob with a {@code HEAD} limb definition loses its head the same way.
 */
public final class RavagerHeadDismemberment {

    /** Horizontal push on the severed head, in blocks/tick; BLib's default tumble alone barely moves it. */
    private static final double HORIZONTAL_KNOCKBACK = 0.15;

    /** Vertical push, in blocks/tick, so the head arcs rather than skidding along the ground. */
    private static final double VERTICAL_KNOCKBACK = 0.05;

    private RavagerHeadDismemberment() {}

    public static void tryDismemberHead(LivingEntity target) {
        tryDismemberHead(target, null);
    }

    public static void tryDismemberHead(LivingEntity target, @Nullable Consumer<DismemberedLimbEntity> configurer) {
        if (target.level().isClientSide) {
            return;
        }

        if (!(target instanceof Dismemberable)) {
            return;
        }

        LimbDismemberer.detachFirstOfCategory(target, LimbCategories.HEAD, configurer);
    }

    /**
     * A limb configurer that pushes the severed head away from {@code from} (usually the ravager), on top of BLib's
     * random tumble.
     */
    public static Consumer<DismemberedLimbEntity> knockbackAwayFrom(Entity from) {
        return limb -> {
            var dx = limb.getX() - from.getX();
            var dz = limb.getZ() - from.getZ();
            var distSq = dx * dx + dz * dz;

            if (distSq < 1.0e-4) {
                return;
            }

            var dist = Math.sqrt(distSq);
            var ux = dx / dist;
            var uz = dz / dist;

            var current = limb.getDeltaMovement();
            limb.setDeltaMovement(
                current.x + ux * HORIZONTAL_KNOCKBACK,
                current.y + VERTICAL_KNOCKBACK,
                current.z + uz * HORIZONTAL_KNOCKBACK
            );
        };
    }
}
