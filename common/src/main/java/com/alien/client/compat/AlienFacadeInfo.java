package com.alien.client.compat;

import com.alien.Alien;
import com.alien.common.registry.init.block.AlienFacades;
import com.blib.api.client.viewer.v1.BLibViewers;
import com.blib.api.client.viewer.v1.ViewerInfo;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * The resin facade page in JEI, REI and EMI ([stated] Oct 24: every new block ships with its recipe-viewer support).
 * The stonecutter recipes themselves show in each viewer's own stonecutter tab.
 */
public final class AlienFacadeInfo {

    private AlienFacadeInfo() {}

    public static void register() {
        BLibViewers.registerInfo(
            new ViewerInfo(
                ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, "info/resin_facades"),
                () -> AlienFacades.neutralItems().values().stream().map(holder -> new ItemStack(holder.get())).toList(),
                List.of(
                    Component.translatable("info.avp_alien.resin_facades.title").withStyle(ChatFormatting.BOLD),
                    Component.translatable("info.avp_alien.resin_facades.cutting"),
                    Component.translatable("info.avp_alien.resin_facades.shapes"),
                    Component.translatable("info.avp_alien.resin_facades.strain"),
                    Component.translatable("info.avp_alien.resin_facades.disguise"),
                    Component.translatable("info.avp_alien.resin_facades.hive"),
                    Component.translatable("info.avp_alien.resin_facades.burn")
                )
            )
        );
    }
}
