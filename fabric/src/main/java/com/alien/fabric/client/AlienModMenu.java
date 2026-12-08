package com.alien.fabric.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/**
 * Mod Menu's Config button opens the settings screen on this module's page (the "modmenu" entry point in
 * fabric.mod.json). Only loaded when Mod Menu is installed.
 */
public final class AlienModMenu implements ModMenuApi {

    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return parent -> com.blib.api.client.settings.v1.SettingsScreen.forConfigButton("alien", parent);
    }
}
