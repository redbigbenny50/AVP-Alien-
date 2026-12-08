package com.alien.common.network.payload;

import com.alien.Alien;
import com.alien.common.network.codec.CompoundTagStreamCodec;
import com.just.codec.stream.RecordStreamCodec;
import com.just.codec.stream.StreamCodec;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * Server to client: data for the {@code /avp hive debug render} wireframe overlay (slab floor/ceiling Y and claimed
 * chunks for each nearby hive), packed into one {@link CompoundTag} by {@code HiveRenderDataBuilder}. Sent by
 * {@code HiveRenderToggleHandler} while the overlay is on; read by {@code ClientHiveRenderCache}.
 */
public record S2CHiveRenderDataPayload(
    CompoundTag data
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = Alien.MOD.resources().createLocation("hive_render_data");

    public static final Type<S2CHiveRenderDataPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CHiveRenderDataPayload> CODEC = RecordStreamCodec.of(
        CompoundTagStreamCodec.INSTANCE,
        S2CHiveRenderDataPayload::data,
        S2CHiveRenderDataPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
