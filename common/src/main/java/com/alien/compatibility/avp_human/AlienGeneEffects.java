package com.alien.compatibility.avp_human;

import com.alien.common.model.alien.Host;
import net.minecraft.world.entity.Entity;

/**
 * avp_human gene values that drive avp_alien timers. Every method returns 0 without avp_human; its classes are only
 * touched inside {@link Impl}. Accelerated Growth speeds molts (+100% at the cap), Rapid Gestation the embryo in a host
 * (half the time at the cap, read from the facehugger's line), and Fertility the egg-laying cooldown (+100% at the
 * cap).
 */
public final class AlienGeneEffects {

    private AlienGeneEffects() {}

    public static double acceleratedGrowth(Entity entity) {
        return AVPHuman.MOD.isLoaded() ? Impl.value(entity, "accelerated_growth") : 0.0;
    }

    public static double fertility(Entity entity) {
        return AVPHuman.MOD.isLoaded() ? Impl.value(entity, "fertility") : 0.0;
    }

    /** Sterile defect: true when the entity carries it. A sterile queen or empress lays at half speed. */
    public static boolean sterile(Entity entity) {
        return AVPHuman.MOD.isLoaded() && Impl.value(entity, "sterile") >= 0.5;
    }

    public static double rapidGestation(Host host) {
        return AVPHuman.MOD.isLoaded() ? Impl.embryoValue(host, "rapid_gestation") : 0.0;
    }

    private static final class Impl {

        static double value(Entity entity, String gene) {
            return com.human.common.util.GeneValues.get(entity, com.human.common.gameplay.gene.Genes.byName(gene));
        }

        static double embryoValue(Host host, String gene) {
            if (host.getOrCreateParasiteGeneContainer() instanceof GeneContainerProxy.Wrapper(var container)) {
                var g = com.human.common.gameplay.gene.Genes.byName(gene);
                // The embryo wakes the line's dormant genes when it is born, so both count.
                return container.getActiveGeneMap().getValue(g) + container.getDormantGeneMap().getValue(g);
            }
            return 0.0;
        }
    }
}
