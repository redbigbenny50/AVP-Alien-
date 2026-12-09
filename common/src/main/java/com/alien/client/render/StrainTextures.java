package com.alien.client.render;

import com.alien.AlienResources;
import com.alien.common.model.alien.variant.AlienVariant;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Picks a strain's own texture by name. Each strain has its own art (its own patterns, not a tint of the normal one),
 * so the strain's prefix goes into the file name: {@code before + prefix + after}, e.g. "boiler_" + "nether_" +
 * "chestburster". When a strain has no file of its own, the plain name ({@code before + after}) is used, so a new
 * strain shows the normal art until its textures are added, and adding the file is all it takes.
 */
public final class StrainTextures {

    private static final Map<String, ResourceLocation> RESOLVED = new ConcurrentHashMap<>();

    private StrainTextures() {}

    /** An entity texture for this strain; see the class doc. */
    public static ResourceLocation entity(AlienVariant variant, String before, String after) {
        return resolve("e", variant, before, after);
    }

    public static ResourceLocation entity(AlienVariant variant, String name) {
        return entity(variant, "", name);
    }

    /** A block texture for this strain; see the class doc. */
    public static ResourceLocation block(AlienVariant variant, String before, String after) {
        return resolve("b", variant, before, after);
    }

    private static ResourceLocation resolve(String kind, AlienVariant variant, String before, String after) {
        return RESOLVED.computeIfAbsent(kind + ':' + variant.name() + ':' + before + '|' + after, key -> {
            var plain = location(kind, before + after);

            if (variant.resourcePrefix().isEmpty()) {
                return plain;
            }

            var own = location(kind, before + variant.resourcePrefix() + after);
            return Minecraft.getInstance().getResourceManager().getResource(own).isPresent() ? own : plain;
        });
    }

    private static ResourceLocation location(String kind, String name) {
        return kind.equals("b") ? AlienResources.blockTextureLocation(name) : AlienResources.entityTextureLocation(name);
    }
}
