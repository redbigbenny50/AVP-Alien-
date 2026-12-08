package com.alien.common.network.payload;

import com.alien.Alien;
import com.alien.common.network.codec.CompoundTagStreamCodec;
import com.just.codec.stream.StreamCodec;
import com.just.codec.stream.schema.StreamCodecSchema;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * Server to client: every facehugger head-attachment profile, from
 * {@link com.alien.common.registry.HeadAttachmentRegistry#encodeAll()}. Sent on login and re-broadcast after a datapack
 * reload; {@code AlienClientPacketListener#handleHeadAttachmentData} rebuilds the client cache wholesale (the set is
 * small).
 */
public record S2CHeadAttachmentDataPayload(
    CompoundTag data
) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = Alien.MOD.resources().createLocation("head_attachment_data");

    public static final Type<S2CHeadAttachmentDataPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CHeadAttachmentDataPayload> CODEC = new StreamCodec<>() {

        @Override
        public <T> void encode(
            @NotNull StreamCodecSchema<T> schema,
            @NotNull T input,
            @NotNull S2CHeadAttachmentDataPayload value
        ) {
            CompoundTagStreamCodec.INSTANCE.encode(schema, input, value.data());
        }

        @Override
        public @NotNull <T> S2CHeadAttachmentDataPayload decode(@NotNull StreamCodecSchema<T> schema, @NotNull T input) {
            return new S2CHeadAttachmentDataPayload(CompoundTagStreamCodec.INSTANCE.decode(schema, input));
        }
    };

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
