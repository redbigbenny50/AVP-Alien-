package com.alien.common.data;

import com.alien.Alien;
import com.alien.common.model.parasite.HeadAttachmentProfile;
import com.alien.common.network.HeadAttachmentSync;
import com.alien.common.registry.HeadAttachmentRegistry;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

/**
 * Loads facehugger head-attachment profiles from {@code data/<namespace>/head_data/<name>.json}, one per mob. Profiles
 * are keyed by their {@code entity} field, so datapacks can add or override mobs. After each (re)load the set is pushed
 * to all clients so {@code /reload} works without relogging.
 */
public class HeadAttachmentReloadListener extends SimpleJsonResourceReloadListener {

    public static final String DIRECTORY_NAME = "head_data";

    private static final Gson GSON = new GsonBuilder()
        .setPrettyPrinting()
        .disableHtmlEscaping()
        .create();

    public HeadAttachmentReloadListener() {
        super(GSON, DIRECTORY_NAME);
    }

    @Override
    protected void apply(
        @NotNull Map<ResourceLocation, JsonElement> resourceLocationJsonElementMap,
        @NotNull ResourceManager resourceManager,
        @NotNull ProfilerFiller profilerFiller
    ) {
        HeadAttachmentRegistry.clear();

        for (var entry : resourceLocationJsonElementMap.entrySet()) {
            var id = entry.getKey();
            var jsonElement = entry.getValue();

            HeadAttachmentProfile.CODEC.parse(JsonOps.INSTANCE, jsonElement)
                .resultOrPartial(err -> Alien.LOGGER.error("Failed to parse HeadAttachmentProfile {}: {}", id, err))
                .ifPresent(HeadAttachmentRegistry::register);
        }

        Alien.LOGGER.info("Loaded {} facehugger head attachment profile(s)", HeadAttachmentRegistry.size());

        // No-op during first server boot (no players yet); live after /reload.
        HeadAttachmentSync.broadcastToAll();
    }
}
