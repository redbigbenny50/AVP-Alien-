package com.alien.common.gameplay.entity.living.alien.ai;

import com.alien.common.gameplay.entity.living.alien.Alien;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/**
 * Makes a juvenile stand still when a molt phase is due, so {@code MoltingManager.canStartMolting()} (which wants no
 * movement, path or aggro) can pass. It only stops navigation; {@code MoltingManager.tick()} does the molt. Registered
 * below melee and avoid goals so combat and fleeing still win; MOLT_FORCE_TICKS covers the rest.
 */
public class SettleToMoltGoal extends Goal {

    private final Alien alien;

    public SettleToMoltGoal(Alien alien) {
        this.alien = alien;
        setFlags(EnumSet.of(Flag.MOVE, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        return alien.getMoltingManager().isWaitingToMolt();
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public void start() {
        alien.getNavigation().stop();
    }

    @Override
    public void tick() {
        // Held every tick: a re-plan elsewhere can hand navigation a fresh path, and canStartMolting() reads the path.
        alien.getNavigation().stop();
        alien.setDeltaMovement(alien.getDeltaMovement().multiply(0.0D, 1.0D, 0.0D));
    }

    @Override
    public void stop() {
        alien.getNavigation().stop();
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }
}
