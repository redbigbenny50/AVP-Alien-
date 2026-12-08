package com.alien.common.gameplay.entity.living.alien.xenomorph;

import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

public interface AttackExecutor {

    Supplier<AttackExecutor> DEFAULT_FACTORY = DefaultAttackExecutor::new;

    /** Total ticks the attack occupies (windup + active). Drives {@link Xenomorph#beginAttack(int)}. */
    int totalDurationInTicks(AttackType attack);

    /**
     * Entity-aware duration, so a buffed caste can swing faster. Defaults to the plain figure so an executor that
     * doesn't scale its own {@code onStart} clock can't desync; override both to speed up.
     */
    default int totalDurationInTicks(Xenomorph entity, AttackType attack) {
        return totalDurationInTicks(attack);
    }

    /** Called once when the attack starts; capture per-invocation state here. */
    void onStart(Xenomorph entity, AttackType attack, @Nullable LivingEntity target);

    /** Called every tick while the attack is active. Returns {@code true} if the attack should continue. */
    boolean onTick(Xenomorph entity, AttackType attack);

    /** Called when the attack finishes (naturally or aborted); release any held references. */
    default void onComplete(Xenomorph entity, AttackType attack) {}
}
