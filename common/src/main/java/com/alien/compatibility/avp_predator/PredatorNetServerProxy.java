package com.alien.compatibility.avp_predator;

import net.minecraft.world.entity.LivingEntity;

/**
 * Server-side view of avp_predator's net hold (the client {@link PredatorNetProxy} reads synced overlay state). Every
 * avp_predator type lives in the nested class, loaded only when the mod is present.
 */
public final class PredatorNetServerProxy {

    public static boolean isNetted(LivingEntity entity) {
        return AVPPredator.MOD.isLoaded() && Bridge.isNetted(entity);
    }

    private static final class Bridge {

        private static boolean isNetted(LivingEntity entity) {
            return com.predator.common.gameplay.net.PredatorNet.isNetted(entity);
        }

        private Bridge() {
            throw new UnsupportedOperationException();
        }
    }

    private PredatorNetServerProxy() {
        throw new UnsupportedOperationException();
    }
}
