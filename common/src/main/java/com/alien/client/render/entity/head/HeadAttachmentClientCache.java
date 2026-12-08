package com.alien.client.render.entity.head;

import com.alien.common.model.parasite.HeadAttachmentProfile;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Client copy of the synced head-attachment profiles, pre-converted from model pixels to blocks so the renderer never
 * converts per frame. {@code AlienClientPacketListener} replaces it whole on each {@code S2CHeadAttachmentDataPayload}
 * (player load and datapack reload). Keyed by entity type id.
 */
public final class HeadAttachmentClientCache {

    private static final double PIXELS_TO_BLOCKS = 1 / 16.0;

    private static volatile Map<ResourceLocation, BakedHeadAttachment> BAKED = Map.of();

    private HeadAttachmentClientCache() {}

    /**
     * All values in blocks. Null offsets mean "use the renderer's default formula". {@code referenceHeight} is already
     * in blocks (host hitbox, not model) and is passed through as is; null means no per-individual scaling.
     */
    public record BakedHeadAttachment(
        Vec3 size,
        Vec3 pivot,
        @Nullable Double verticalOffset,
        @Nullable Double faceOffset,
        @Nullable Double referenceHeight
    ) {}

    public static @Nullable BakedHeadAttachment get(EntityType<?> entityType) {
        return BAKED.get(BuiltInRegistries.ENTITY_TYPE.getKey(entityType));
    }

    public static void replaceAll(Map<ResourceLocation, HeadAttachmentProfile> profiles) {
        var baked = new HashMap<ResourceLocation, BakedHeadAttachment>();

        for (var entry : profiles.entrySet()) {
            var profile = entry.getValue();

            baked.put(
                entry.getKey(),
                new BakedHeadAttachment(
                    profile.size().scale(PIXELS_TO_BLOCKS),
                    profile.pivot().scale(PIXELS_TO_BLOCKS),
                    profile.verticalOffset().map(value -> value * PIXELS_TO_BLOCKS).orElse(null),
                    profile.faceOffset().map(value -> value * PIXELS_TO_BLOCKS).orElse(null),
                    profile.referenceHeight().orElse(null)
                )
            );
        }

        BAKED = Map.copyOf(baked);
    }
}
