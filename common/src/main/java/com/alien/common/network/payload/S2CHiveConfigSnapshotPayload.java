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
 * Server to client: the whole live hive config, so the client can draw its screen. The config exists only on the
 * server; a dedicated-server client has none of these values. The payload is {@code HiveConfigSchema.toTag(config)}, so
 * new fields come through automatically.
 */
public record S2CHiveConfigSnapshotPayload(CompoundTag data) implements CustomPacketPayload {

    public static final ResourceLocation PAYLOAD_ID = Alien.MOD.resources().createLocation("hive_config_snapshot");

    public static final Type<S2CHiveConfigSnapshotPayload> TYPE = new Type<>(PAYLOAD_ID);

    public static final StreamCodec<S2CHiveConfigSnapshotPayload> CODEC = RecordStreamCodec.of(
        CompoundTagStreamCodec.INSTANCE,
        S2CHiveConfigSnapshotPayload::data,
        S2CHiveConfigSnapshotPayload::new
    );

    @Override
    public @NotNull Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
