package com.alien.compatibility.avp_human;

import com.alien.common.model.alien.Host;
import net.minecraft.world.entity.Entity;

/**
 * avp_human gene values that drive avp_alien timers (genetics phase 2, Oct 27). Every method answers 0 when avp_human
 * is absent; the avp_human classes are only touched inside {@link Impl}, which never loads without it.
 * <ul>
 * <li><b>Accelerated Growth</b> - a xeno's time-based growth (molts) runs faster: +100% at the cap.</li>
 * <li><b>Rapid Gestation</b> - the embryo in a host grows faster (half the time at the cap). Read from the embryo's
 * line, the genes the facehugger carried in.</li>
 * <li><b>Fertility</b> - a queen's or empress's egg-laying cooldown runs faster: +100% at the cap.</li>
 * </ul>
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
