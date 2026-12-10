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

    /**
     * Resolved locations by name parts, then by strain. Looked up without building a key, since renderers ask every
     * frame. Forgotten when the resource packs are reloaded (see {@link #forgetAfterReload}).
     */
    private static final Map<String, Map<String, ResourceLocation[]>> ENTITY = new ConcurrentHashMap<>();

    private static final Map<String, Map<String, ResourceLocation[]>> BLOCK = new ConcurrentHashMap<>();

    /** The first loaded pack when the cache was filled; a reload opens every pack anew, so this object changes. */
    private static Object packsSeen;

    private static long nextReloadCheckNanos;

    private StrainTextures() {}

    /**
     * Empties the cache once the resource packs have been reloaded (F3+T, the pack screen), so a pack that adds or
     * removes a strain texture shows at once. Looked at no more than once a second, as asking is not free.
     */
    private static void forgetAfterReload() {
        var now = System.nanoTime();

        if (now < nextReloadCheckNanos) {
            return;
        }

        nextReloadCheckNanos = now + 1_000_000_000L;
        Object first = Minecraft.getInstance().getResourceManager().listPacks().findFirst().orElse(null);

        if (first != packsSeen) {
            packsSeen = first;
            ENTITY.clear();
            BLOCK.clear();
        }
    }

    /** An entity texture for this strain; see the class doc. */
    public static ResourceLocation entity(AlienVariant variant, String before, String after) {
        return resolve(ENTITY, "e", variant, before, after);
    }

    public static ResourceLocation entity(AlienVariant variant, String name) {
        return entity(variant, "", name);
    }

    /** A block texture for this strain; see the class doc. */
    public static ResourceLocation block(AlienVariant variant, String before, String after) {
        return resolve(BLOCK, "b", variant, before, after);
    }

    private static ResourceLocation resolve(
        Map<String, Map<String, ResourceLocation[]>> cache,
        String kind,
        AlienVariant variant,
        String before,
        String after
    ) {
        forgetAfterReload();
        var byVariant = cache.computeIfAbsent(before, $ -> new ConcurrentHashMap<>())
            .computeIfAbsent(after, $ -> new ResourceLocation[AlienVariant.values().length]);
        var resolved = byVariant[variant.ordinal()];

        if (resolved == null) {
            var plain = location(kind, before + after);

            if (variant.resourcePrefix().isEmpty()) {
                resolved = plain;
            } else {
                var own = location(kind, before + variant.resourcePrefix() + after);
                resolved = Minecraft.getInstance().getResourceManager().getResource(own).isPresent() ? own : plain;
            }

            byVariant[variant.ordinal()] = resolved;
        }

        return resolved;
    }

    private static ResourceLocation location(String kind, String name) {
        return kind.equals("b") ? AlienResources.blockTextureLocation(name) : AlienResources.entityTextureLocation(name);
    }
}
