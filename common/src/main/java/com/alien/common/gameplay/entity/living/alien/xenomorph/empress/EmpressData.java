package com.alien.common.gameplay.entity.living.alien.xenomorph.empress;

import com.blib.api.common.nbt.v1.model.NBTSerializable;
import net.minecraft.nbt.CompoundTag;

import java.util.concurrent.TimeUnit;

public class EmpressData implements NBTSerializable {

    private static final String NBT_EGG_LAY_COOLDOWN = "eggLayCooldownInTicks";

    private static final String NBT_EXILED = "exiled";

    private static final int MAX_EGG_LAY_COOLDOWN_IN_TICKS = (int) TimeUnit.MINUTES.toSeconds(1) * 20;

    private int eggLayCooldownInTicks;

    /**
     * Her hive fell and the lineage left her behind. Permanent and one-way: an exiled empress has surrendered her
     * ovipositor and can never grow another, so she guards her chamber instead of populating it - the same shape as an
     * irradiated royal, who also holds a throne she cannot breed from.
     */
    private boolean exiled;

    public EmpressData() {
        this.eggLayCooldownInTicks = MAX_EGG_LAY_COOLDOWN_IN_TICKS;
    }

    /** Fractional cooldown progress carried between ticks by the Fertility gene. Not saved: at most one tick. */
    private double fertilityProgress;

    public void tick() {
        if (eggLayCooldownInTicks > 0) {
            eggLayCooldownInTicks--;
        }
    }

    /**
     * Fertility gene: runs the egg-lay cooldown {@code bonusRate} ticks extra per tick (1.0 at the cap = twice as
     * fast). Called once a second from Alien.tick with 20 x the gene value.
     */
    public void tickFertility(double bonusRate) {
        if (bonusRate == 0 || eggLayCooldownInTicks <= 0) {
            return;
        }

        // Negative (the Sterile defect) winds the cooldown back up, never past its full length.
        fertilityProgress += bonusRate;
        var whole = (int) fertilityProgress;
        fertilityProgress -= whole;
        eggLayCooldownInTicks = Math.clamp(eggLayCooldownInTicks - whole, 0, MAX_EGG_LAY_COOLDOWN_IN_TICKS);
    }

    public boolean isEggLayCooldownReady() {
        return eggLayCooldownInTicks <= 0;
    }

    public void resetEggLayCooldown() {
        this.eggLayCooldownInTicks = MAX_EGG_LAY_COOLDOWN_IN_TICKS;
    }

    public boolean isExiled() {
        return exiled;
    }

    /** One-way. Nothing un-exiles an empress. */
    public void setExiled() {
        this.exiled = true;
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(NBT_EGG_LAY_COOLDOWN)) {
            this.eggLayCooldownInTicks = compoundTag.getInt(NBT_EGG_LAY_COOLDOWN);
        }
        this.exiled = compoundTag.getBoolean(NBT_EXILED);
    }

    @Override
    public void save(CompoundTag compoundTag) {
        compoundTag.putInt(NBT_EGG_LAY_COOLDOWN, eggLayCooldownInTicks);
        if (exiled) {
            compoundTag.putBoolean(NBT_EXILED, true);
        }
    }
}
