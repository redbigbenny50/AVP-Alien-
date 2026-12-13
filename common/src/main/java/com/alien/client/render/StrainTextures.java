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

    /**
     * The loaded packs when the cache was filled. Compared by identity: a reload reopens every pack from disk as a new
     * object, and enabling or disabling one changes the list. Not just the first pack: that is the built-in vanilla
     * pack, whose object survives every reload.
     */
    private static java.util.List<Object> packsSeen = java.util.List.of();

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
        java.util.List<Object> packs = Minecraft.getInstance()
            .getResourceManager()
            .listPacks()
            .map(pack -> (Object) pack)
            .toList();

        if (!samePacks(packs, packsSeen)) {
            packsSeen = packs;
            ENTITY.clear();
            BLOCK.clear();
        }
    }

    private static boolean samePacks(java.util.List<Object> a, java.util.List<Object> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (a.get(i) != b.get(i)) {
                return false;
            }
        }
        return true;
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
