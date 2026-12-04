package com.alien.fabric.data.model;

import com.alien.AlienResources;
import com.alien.common.registry.init.item.AlienXenomorphHeadItems;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.datagen.v1.FabricDataOutput;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.data.CachedOutput;
import net.minecraft.data.DataProvider;
import net.minecraft.data.PackOutput;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;

/**
 * Block states for the xenomorph head blocks (standing and wall), plus the one block model per strain they point at.
 * <p>
 * The heads are drawn by their block entity renderer, so the block model is only ever used for PARTICLES: landing on
 * the head, breaking it, sprinting across it. Dec 3 - [stated] tester report "Burster head has untextured particle
 * effects when you fall on it from a high distance". These block states used to point at the head's ITEM model
 * ({@code builtin/entity}), which has no particle texture, so every particle was the purple and black missing texture.
 * Each head now points at a model holding only a particle texture - its strain's chitin block, as vanilla skulls use
 * soul sand - and the item model is left as it was.
 * </p>
 */
public final class XenomorphHeadBlockStateProvider implements DataProvider {

    private static final String[] STRAIN_PREFIXES = { "aberrant_", "irradiated_", "nether_" };

    private final FabricDataOutput output;

    public XenomorphHeadBlockStateProvider(FabricDataOutput output) {
        this.output = output;
    }

    @Override
    public @NotNull CompletableFuture<?> run(CachedOutput cachedOutput) {
        var blockStates = output.createPathProvider(PackOutput.Target.RESOURCE_PACK, "blockstates");
        var models = output.createPathProvider(PackOutput.Target.RESOURCE_PACK, "models");
        var futures = new ArrayList<CompletableFuture<?>>();

        AlienXenomorphHeadItems.GENERIC_BLOCK_ENTRIES.forEach(entry -> {
            var model = particleModelPath(entry.itemPath());
            futures.add(saveBlockState(cachedOutput, blockStates, entry.standingBlock().get(), model));
            futures.add(saveBlockState(cachedOutput, blockStates, entry.wallBlock().get(), model));
        });

        futures.add(saveParticleModel(cachedOutput, models, ""));

        for (var prefix : STRAIN_PREFIXES) {
            futures.add(saveParticleModel(cachedOutput, models, prefix));
        }

        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new));
    }

    /** The strain prefix of a head ("nether_" for nether_drone_head), or "" for the normal strain. */
    private static String strainPrefix(String itemPath) {
        for (var prefix : STRAIN_PREFIXES) {
            if (itemPath.startsWith(prefix)) {
                return prefix;
            }
        }

        return "";
    }

    /** block/xenomorph_head, block/nether_xenomorph_head, ... - one per strain, shared by all of its heads. */
    private static String particleModelPath(String itemPath) {
        return "block/" + strainPrefix(itemPath) + "xenomorph_head";
    }

    private static CompletableFuture<?> saveBlockState(
        CachedOutput cachedOutput,
        PackOutput.PathProvider pathProvider,
        Block block,
        String modelPath
    ) {
        var blockId = BuiltInRegistries.BLOCK.getKey(block);
        var root = new JsonObject();
        var variants = new JsonObject();
        var variant = new JsonObject();

        variant.addProperty("model", AlienResources.location(modelPath).toString());
        variants.add("", variant);
        root.add("variants", variants);

        return DataProvider.saveStable(cachedOutput, root, pathProvider.json(blockId));
    }

    /** A model with no faces and only a particle texture: the strain's chitin block. */
    private static CompletableFuture<?> saveParticleModel(
        CachedOutput cachedOutput,
        PackOutput.PathProvider pathProvider,
        String prefix
    ) {
        var root = new JsonObject();
        var textures = new JsonObject();

        textures.addProperty("particle", AlienResources.location("block/" + prefix + "chitin_block").toString());
        root.add("textures", textures);

        return DataProvider.saveStable(
            cachedOutput,
            root,
            pathProvider.json(AlienResources.location("block/" + prefix + "xenomorph_head"))
        );
    }

    @Override
    public @NotNull String getName() {
        return "Xenomorph Head Block States";
    }
}
