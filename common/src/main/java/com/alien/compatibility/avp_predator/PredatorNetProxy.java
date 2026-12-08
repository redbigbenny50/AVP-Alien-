package com.alien.compatibility.avp_predator;

import net.minecraft.world.entity.Entity;

/**
 * Client-side "is this entity in a capture net?" for the cocoon animation tracker. The avp_predator class is touched
 * only inside {@link Bridge}, which loads only when {@link AVPPredator#MOD} reports the mod present; a direct reference
 * would throw NoClassDefFoundError on clients without it.
 */
public final class PredatorNetProxy {

    private PredatorNetProxy() {
        throw new UnsupportedOperationException();
    }

    public static boolean isNetted(Entity entity) {
        return AVPPredator.MOD.isLoaded() && Bridge.isNetted(entity);
    }

    private static final class Bridge {

        private static boolean isNetted(Entity entity) {
            return com.predator.client.net.ClientNetState.isNetted(entity.getId());
        }
    }
}
