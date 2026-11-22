package com.alien.common.network.payload;

import com.alien.Alien;
import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.impl.StreamCodecs;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * Nov 10 - server -> client: switch the facehugger planted feet on or off for this client, from
 * {@code /avp plantedfeet on|off}. The legs are posed client-side, so the command tells the client. Consumed by
 * {@code AlienClientPacketListener#handlePlantedFeet}.
 *
 * @param enabled true to switch them on
 */
public record S2CPlantedFeetPayload(boolean enabled) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = Alien.MOD.resources().createLocation("planted_feet");

    public static final Type<S2CPlantedFeetPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CPlantedFeetPayload> CODEC = RecordStreamCodec.of(
        StreamCodecs.BOOLEAN,
        S2CPlantedFeetPayload::enabled,
        S2CPlantedFeetPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
