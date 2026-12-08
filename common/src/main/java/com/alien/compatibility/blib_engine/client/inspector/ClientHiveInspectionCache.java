package com.alien.compatibility.blib_engine.client.inspector;

import com.alien.common.network.payload.S2CHiveInspectionPayload;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Client cache for the latest {@link S2CHiveInspectionPayload}, one snapshot at a time. Inspector sections request a
 * snapshot when an AVP faction is selected and render from here ("(loading...)" meanwhile). Callers compare
 * {@link #current()}'s {@code factionId} with the selection so a late reply can't paint over a newer one.
 */
public final class ClientHiveInspectionCache {

    public record HiveInspection(
        String kind,
        ResourceLocation factionId,
        CompoundTag data
    ) {}

    private static @Nullable HiveInspection current;

    private ClientHiveInspectionCache() {}

    public static @Nullable HiveInspection current() {
        return current;
    }

    public static void apply(S2CHiveInspectionPayload payload) {
        current = new HiveInspection(payload.kind(), payload.factionId(), payload.data());
    }

    public static void clear() {
        current = null;
    }
}
