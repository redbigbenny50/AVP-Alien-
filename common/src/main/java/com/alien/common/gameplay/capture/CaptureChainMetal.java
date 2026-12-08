package com.alien.common.gameplay.capture;

import com.alien.AlienResources;
import com.alien.common.registry.init.item.AlienItems;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomModelData;

/**
 * The metal a capture chain was crafted from (avp_human's steel, titanium, ferroaluminum, aluminum or composite chain),
 * so it looks like that metal as an item and when drawn. With mixed chains the top one wins; vanilla's or any other
 * chain gives the original look. Every metal behaves the same.
 * <p>
 * 0 is the original look, 1-5 the metals. On the item it is stored in {@code custom_model_data} so model overrides pick
 * the texture and stacks of different metals stay separate; holds, links and anchors carry it alongside.
 */
public final class CaptureChainMetal {

    /** Index -> metal name; 0 is the original iron look. Matches avp_human's {@code <metal>_chain} items. */
    private static final String[] NAMES = { "", "steel", "titanium", "ferroaluminum", "aluminum", "composite" };

    private CaptureChainMetal() {}

    /**
     * The metal of a chain ITEM going into the recipe (0 for vanilla's chain or any other). By id, so avp_human need
     * not be installed.
     */
    public static int ofChainItem(ItemStack chain) {
        if (chain.isEmpty()) {
            return 0;
        }

        var id = BuiltInRegistries.ITEM.getKey(chain.getItem());

        if (!id.getNamespace().equals("avp_human") || !id.getPath().endsWith("_chain")) {
            return 0;
        }

        var metal = id.getPath().substring(0, id.getPath().length() - "_chain".length());

        for (var index = 1; index < NAMES.length; index++) {
            if (NAMES[index].equals(metal)) {
                return index;
            }
        }

        return 0;
    }

    /** The metal of a capture chain stack. */
    public static int of(ItemStack captureChain) {
        var data = captureChain.get(DataComponents.CUSTOM_MODEL_DATA);
        return data == null ? 0 : valid(data.value());
    }

    /** Marks a capture chain stack with a metal (0 clears it back to the original look). */
    public static ItemStack apply(ItemStack captureChain, int metal) {
        metal = valid(metal);

        if (metal == 0) {
            captureChain.remove(DataComponents.CUSTOM_MODEL_DATA);
        } else {
            captureChain.set(DataComponents.CUSTOM_MODEL_DATA, new CustomModelData(metal));
        }

        return captureChain;
    }

    /** A capture chain item of this metal - what comes back when a chain is taken off a mob or an anchor. */
    public static ItemStack stack(int metal) {
        return apply(new ItemStack(AlienItems.CAPTURE_CHAIN.get()), metal);
    }

    /** The texture the chain is drawn with (between a holder, a mob and an anchor). */
    public static ResourceLocation chainTexture(int metal) {
        metal = valid(metal);
        return AlienResources.location(
            metal == 0 ? "textures/entity/capture_chain.png" : "textures/entity/capture_chain_" + NAMES[metal] + ".png"
        );
    }

    public static int valid(int metal) {
        return metal > 0 && metal < NAMES.length ? metal : 0;
    }
}
