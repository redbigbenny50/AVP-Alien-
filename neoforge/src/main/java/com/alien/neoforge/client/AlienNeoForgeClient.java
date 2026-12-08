package com.alien.neoforge.client;

import com.alien.Alien;
import com.alien.client.AlienClient;
import com.alien.client.AlienClientHooks;
import com.alien.client.screen.FieldManualScreen;
import com.alien.neoforge.client.render.ResinAlphaBakedModel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(value = Alien.MOD_ID, dist = Dist.CLIENT)
public class AlienNeoForgeClient {

    /**
     * NeoForge injects the {@code ModContainer}, which is needed to register the mod-list "Config" button.
     */
    public AlienNeoForgeClient(IEventBus modBus, net.neoforged.fml.ModContainer container) {
        // The mod-list config button. avp_alien doesn't use NeoForge's ModConfigSpec (its config is one JSON file
        // shared by both loaders), so it registers a screen factory instead.
        container.registerExtensionPoint(
            net.neoforged.neoforge.client.gui.IConfigScreenFactory.class,
            // Opens the shared settings screen (/avp alien settings).
            (ignoredContainer, parent) -> com.blib.api.client.settings.v1.SettingsScreen.forConfigButton("alien", parent)
        );

        modBus.addListener(ResinAlphaBakedModel::modifyBakingResult);
        AlienClient.initialize();
        AlienClientHooks.registerFieldManualScreenOpener(
            () -> net.minecraft.client.Minecraft.getInstance().setScreen(new FieldManualScreen())
        );
        NeoForge.EVENT_BUS.register(com.alien.neoforge.client.render.HiveRenderHook.class);
    }
}
