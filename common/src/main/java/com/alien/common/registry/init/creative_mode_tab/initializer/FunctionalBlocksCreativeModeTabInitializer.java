package com.alien.common.registry.init.creative_mode_tab.initializer;

import com.alien.common.registry.init.block.AlienBlocks;
import com.alien.compatibility.avp_human.AVPHuman;
import net.minecraft.world.item.CreativeModeTab;

import java.util.function.Consumer;

public class FunctionalBlocksCreativeModeTabInitializer {

    public static final Consumer<CreativeModeTab.Output> OUTPUT_CONSUMER = output -> {
        XenomorphHeadCreativeModeTabEntries.addHeads(output);
        addResinContainers(output);
        CreativeModeTabUtil.accept(output, AlienBlocks.JELLY_VAT);
    };

    /** In the functional blocks tab, beside the heads, rather than the already long resin building tab. */
    private static void addResinContainers(CreativeModeTab.Output output) {
        CreativeModeTabUtil.accept(output, AlienBlocks.RESIN_CONTAINER);
        CreativeModeTabUtil.accept(output, AlienBlocks.NETHER_RESIN_CONTAINER);
        CreativeModeTabUtil.accept(output, AlienBlocks.ABERRANT_RESIN_CONTAINER);
        // Irradiated content is AVP: Human content, like every other irradiated group.
        if (AVPHuman.MOD.isLoaded()) {
            CreativeModeTabUtil.accept(output, AlienBlocks.IRRADIATED_RESIN_CONTAINER);
        }
    }
}
