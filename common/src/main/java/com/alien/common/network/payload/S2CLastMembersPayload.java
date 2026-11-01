package com.alien.common.network.payload;

import com.alien.Alien;
import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * Server -> client: the network ids of a dying hive's last members to outline for this player ([stated] Oct 29: at 10
 * or fewer, highlighted for "everyone in the territory"). Comma-separated; empty clears the outline.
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
