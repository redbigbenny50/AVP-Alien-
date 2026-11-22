package com.alien.common.network.payload;

import com.alien.Alien;
import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * Server -> client: switch the xenomorph spring tails (and their [TAIL-DIAG] logging) on or off for this client, from
 * {@code /avp tailphysics on|off}. The tails are drawn client-side, so the command tells the client. Consumed by
 * {@code AlienClientPacketListener#handleTailPhysics}.
 */
public record S2CTailPhysicsPayload(boolean enabled) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = Alien.MOD.resources().createLocation("tail_physics");

    public static final Type<S2CTailPhysicsPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CTailPhysicsPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.BOOLEAN,
        S2CTailPhysicsPayload::enabled,
        S2CTailPhysicsPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
