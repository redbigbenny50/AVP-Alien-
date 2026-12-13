package com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.ai;

import com.alien.common.gameplay.entity.living.alien.xenomorph.ravager.Ravager;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.List;

public class RavagerAreaAttackUtil {

    public static List<LivingEntity> getEntitiesInFront(Ravager ravager, double rangeInBlocks, double coneAngleInDegrees) {
        var searchBox = ravager.getBoundingBox()
            .expandTowards(getForward(ravager).scale(rangeInBlocks))
            .inflate(ravager.getBbWidth(), ravager.getBbHeight() * 0.5, ravager.getBbWidth());

        return ravager.level()
            .getEntitiesOfClass(
                LivingEntity.class,
                searchBox,
                // Everything in the cone but its own hive and what the hive keeps (allied xenos, eggs, facehuggers,
                // captive and embryo-carrying hosts).
                target -> target != ravager
                    && target.isAlive()
                    && !com.alien.common.util.AlienPredicates.isSparedBySweep(ravager, target)
                    && isInAttackCone(ravager, target, rangeInBlocks, coneAngleInDegrees)
            );
    }

    private static boolean isInAttackCone(Ravager ravager, LivingEntity target, double rangeInBlocks, double coneAngleInDegrees) {
        var forward = getForward(ravager);
        var toTarget = target.position().subtract(ravager.position());
        var horizontalToTarget = new Vec3(toTarget.x, 0, toTarget.z);
        var distance = horizontalToTarget.length();

        if (distance <= 0.001 || distance > rangeInBlocks + target.getBbWidth() * 0.5) {
            return false;
        }

        var dot = forward.dot(horizontalToTarget.normalize());
        var minDot = Math.cos(Math.toRadians(coneAngleInDegrees * 0.5));

        return dot >= minDot && ravager.getSensing().hasLineOfSight(target);
    }

    private static Vec3 getForward(Ravager ravager) {
        var forward = ravager.getViewVector(1.0F);
        return new Vec3(forward.x, 0, forward.z).normalize();
    }

    /**
     * True when {@code target} is shorter than the ravager; gates tearing limbs off on a strike. Height, not volume,
     * because volume made stocky mobs like cows read as ravager-sized.
     */
    public static boolean isSmallerThanRavager(Ravager ravager, LivingEntity target) {
        return target.getBbHeight() < ravager.getBbHeight();
    }

    private RavagerAreaAttackUtil() {
        throw new UnsupportedOperationException();
    }
}
