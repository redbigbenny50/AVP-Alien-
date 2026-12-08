package com.alien.common.network;

import com.alien.Alien;
import com.alien.common.network.payload.S2CHeadAttachmentDataPayload;
import com.alien.common.registry.HeadAttachmentRegistry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

/**
 * Keeps every client's head-attachment cache in step with the server's datapack state. Sent when a player loads into a
 * level (join and dimension change), and to everyone after {@code /reload} via {@link #broadcastToAll()}. The server
 * for that broadcast is captured from lifecycle events; it is null during first boot, when nobody is on.
 */
public final class HeadAttachmentSync {

    private static volatile @Nullable MinecraftServer currentServer;

    private HeadAttachmentSync() {}

    public static void initialize() {
        Alien.MOD.events().onServerStarted().register(server -> {
            currentServer = server;
        });
        Alien.MOD.events().onServerStopped().register(server -> {
            currentServer = null;
        });
        Alien.MOD.events().onEntityLoad().register(HeadAttachmentSync::onEntityLoaded);
    }

    private static void onEntityLoaded(Entity entity) {
        if (entity instanceof ServerPlayer player) {
            sendTo(player);
        }
    }

    public static void sendTo(ServerPlayer player) {
        Alien.MOD.networking().sendToClient(player, new S2CHeadAttachmentDataPayload(HeadAttachmentRegistry.encodeAll()));
    }

    public static void broadcastToAll() {
        var server = currentServer;

        if (server == null) {
            return;
        }

        var payload = new S2CHeadAttachmentDataPayload(HeadAttachmentRegistry.encodeAll());

        for (var player : server.getPlayerList().getPlayers()) {
            Alien.MOD.networking().sendToClient(player, payload);
        }
    }
}
