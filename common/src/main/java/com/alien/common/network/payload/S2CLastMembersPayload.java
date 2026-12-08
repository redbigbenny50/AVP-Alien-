package com.alien.common.network.payload;

import com.alien.Alien;
import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * Server to client: network ids of a dying hive's last members (10 or fewer) to outline for everyone in the territory.
 * Comma-separated; empty clears the outline.
 */
public record S2CLastMembersPayload(String ids) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = Alien.MOD.resources().createLocation("last_members");

    public static final Type<S2CLastMembersPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CLastMembersPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.STRING_UTF8,
        S2CLastMembersPayload::ids,
        S2CLastMembersPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
