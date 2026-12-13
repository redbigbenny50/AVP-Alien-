package com.alien.common.gameplay.entity.living.alien.xenomorph.spitter;

import com.blib.api.common.nbt.v1.model.NBTSerializable;
import net.minecraft.nbt.CompoundTag;

public class SpitterData implements NBTSerializable {

    private static final String NBT_LAST_SPIT_TICK = "lastSpitTick";

    private static final int SPIT_COOLDOWN_IN_TICKS = 20 * 3;

    private int lastSpitTick = -SPIT_COOLDOWN_IN_TICKS;

    public boolean isCooldownReady(int currentTick) {
        if (currentTick < lastSpitTick) {
            return true;
        }

        return currentTick - lastSpitTick >= SPIT_COOLDOWN_IN_TICKS;
    }

    public int getLastSpitTick() {
        return lastSpitTick;
    }

    public void setLastSpitTick(int tick) {
        this.lastSpitTick = tick;
    }

    /** What it is aiming at from a wall or ceiling, and the last tick that aim holds for. Not saved. */
    private int surfaceAimTargetId = -1;

    private int surfaceAimUntilTick = Integer.MIN_VALUE;

    /** How long (in ticks) an aim lasts after the last tick it was asked for: bridges the gap between two actions. */
    private static final int SURFACE_AIM_HOLD_TICKS = 5;

    /**
     * Aims at this entity from the surface it is holding, from now until a few ticks after it stops being asked.
     *
     * @param targetId    the target's entity id
     * @param currentTick the spitter's tick count
     */
    public void aimFromSurface(int targetId, int currentTick) {
        this.surfaceAimTargetId = targetId;
        this.surfaceAimUntilTick = currentTick + SURFACE_AIM_HOLD_TICKS;
    }

    /**
     * {@return the entity id it is aiming at from a surface, or -1}
     *
     * @param currentTick the spitter's tick count
     */
    public int surfaceAimTargetId(int currentTick) {
        return currentTick <= surfaceAimUntilTick ? surfaceAimTargetId : -1;
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(NBT_LAST_SPIT_TICK)) {
            // A tickCount mark, and tickCount restarts at 0 on load: count it as long past, or the cooldown comes back
            // once tickCount catches up with the old mark.
            this.lastSpitTick = -SPIT_COOLDOWN_IN_TICKS;
        }
    }

    @Override
    public void save(CompoundTag compoundTag) {
        compoundTag.putInt(NBT_LAST_SPIT_TICK, lastSpitTick);
    }
}
