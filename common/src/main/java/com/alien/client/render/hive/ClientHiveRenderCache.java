package com.alien.client.render.hive;

import com.alien.common.gameplay.hive.render.HiveRenderDataBuilder;
import com.alien.common.network.payload.S2CHiveRenderDataPayload;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Client cache of the latest {@link S2CHiveRenderDataPayload}, decoded for rendering. The per-loader world-render hook
 * reads {@link #current()} each frame to draw the wireframe. Each payload replaces the snapshot; empty until the first
 * payload and after {@link #clear()}.
 */
public final class ClientHiveRenderCache {

    /** One hive's render data: slab band Y's and its claimed chunks. */
    public record HiveRender(
        int floorY,
        int ceilingY,
        List<ChunkPos> chunks
    ) {}

    private static volatile List<HiveRender> current = List.of();

    private ClientHiveRenderCache() {}

    /** The level the snapshot came in for: a different level (another world, server or dimension) reads as empty. */
    private static volatile java.lang.ref.WeakReference<net.minecraft.world.level.Level> currentLevel =
        new java.lang.ref.WeakReference<>(null);

    public static List<HiveRender> current() {
        // Left over from a level the player has since left: nothing to draw there, and the old boxes were drawn in the
        // next world until a new payload came (none does while the overlay is off there).
        if (currentLevel.get() != net.minecraft.client.Minecraft.getInstance().level) {
            return List.of();
        }
        return current;
    }

    public static void clear() {
        current = List.of();
    }

    /** Decode an incoming payload into cached {@link HiveRender}s. Called on the client packet thread. */
    public static void apply(S2CHiveRenderDataPayload payload) {
        currentLevel = new java.lang.ref.WeakReference<>(net.minecraft.client.Minecraft.getInstance().level);
        var tag = payload.data();
        var hives = new ArrayList<HiveRender>();

        var list = tag.getList(HiveRenderDataBuilder.K_HIVES, net.minecraft.nbt.Tag.TAG_COMPOUND);
        for (var i = 0; i < list.size(); i++) {
            var entry = list.getCompound(i);
            var floorY = entry.getInt(HiveRenderDataBuilder.K_FLOOR_Y);
            var ceilingY = entry.getInt(HiveRenderDataBuilder.K_CEILING_Y);

            var packed = entry.getLongArray(HiveRenderDataBuilder.K_CHUNKS);
            var chunks = new ArrayList<ChunkPos>(packed.length);
            for (var p : packed) {
                chunks.add(HiveRenderDataBuilder.unpackChunk(p));
            }
            hives.add(new HiveRender(floorY, ceilingY, chunks));
        }

        current = hives;
    }
}
