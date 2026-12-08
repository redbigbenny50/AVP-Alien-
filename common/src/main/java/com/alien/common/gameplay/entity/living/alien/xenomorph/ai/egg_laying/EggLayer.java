package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying;

import com.alien.common.gameplay.entity.living.alien.HiveManager;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.compatibility.avp_human.GeneManagerProxy;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

public interface EggLayer {

    // Don't declare vanilla Entity methods (isAlive, level, getRandom...) here: they are remapped in production, so
    // the interface method stays abstract and throws AbstractMethodError. Use asEntity() instead.
    Entity asEntity();

    AlienVariant getVariant();

    HiveManager getHiveManager();

    GeneManagerProxy getGeneManager();

    boolean isEggLayCooldownReady();

    void resetEggLayCooldown();

    boolean hasOvipositor();

    Vec3 getEggLayingPosition();

    /**
     * Whether this layer is a pacified captive breeder (an inhibited queen on her chained eggsack); only {@code Queen}
     * overrides it. Her lay spot is a single slot: she waits for the egg to be moved instead of stacking. (Safe here:
     * isInhibited isn't a remapped vanilla method.)
     */
    default boolean isInhibited() {
        return false;
    }
}
