package com.alien.fabric.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/**
 * Nov 30 - Mod Menu's Config button opens the settings screen on this module's page (the "modmenu" entry point in
 * fabric.mod.json). [stated] "have configurator and other config mods bring up this screen". Mod Menu only loads this
 * class when it is installed.
 */
public final class AlienModMenu implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return parent -> com.blib.api.client.settings.v1.SettingsScreen.forConfigButton("alien", parent);
    }
}
