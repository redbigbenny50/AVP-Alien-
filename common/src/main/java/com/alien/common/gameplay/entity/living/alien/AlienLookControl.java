package com.alien.common.gameplay.entity.living.alien;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.LookControl;

/**
 * The vanilla look control plus a record of the last game tick it ran. Vanilla levels a mob's head pitch at the start
 * of every look tick, so the look control only levels it while the AI runs. When the AI is held (asleep, netted,
 * shackled, stunned, captive or no AI), the alien levels its pitch itself; see Alien#tick.
 */
public class AlienLookControl extends LookControl {

    private long lastTickGameTime = Long.MIN_VALUE;

    public AlienLookControl(Mob mob) {
        super(mob);
    }

    @Override
    public void tick() {
        lastTickGameTime = mob.level().getGameTime();
        super.tick();
    }

    /** Whether the look control ran during the given game tick. */
    public boolean ranAt(long gameTime) {
        return lastTickGameTime == gameTime;
    }
}
