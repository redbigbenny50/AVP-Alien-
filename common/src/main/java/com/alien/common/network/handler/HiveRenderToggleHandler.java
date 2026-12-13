package com.alien.common.network.handler;

import com.alien.Alien;
import com.alien.common.gameplay.hive.render.HiveRenderDataBuilder;
import com.alien.common.network.payload.S2CHiveRenderDataPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-side coordinator for the hive render overlay. The op-only debug command turns it on and off through
 * {@link #setEnabled}, which pushes data at once on enable; {@link #tick} re-pushes to opted-in players. Opt-in state
 * is in memory only; players who log out are pruned.
 */
public final class HiveRenderToggleHandler {

    /** How often (ticks) to re-push render data to opted-in players. */
    private static final int PUSH_INTERVAL_TICKS = 20;

    private static final Set<UUID> ENABLED_PLAYERS = ConcurrentHashMap.newKeySet();

    private static int tickCounter;

    private HiveRenderToggleHandler() {}

    public static void tick(MinecraftServer server) {
        if (ENABLED_PLAYERS.isEmpty()) {
            return;
        }
        if (++tickCounter < PUSH_INTERVAL_TICKS) {
            return;
        }
        tickCounter = 0;

        // Players who logged out are dropped (as the class comment always said); a relog starts with it off, as the
        // client does.
        ENABLED_PLAYERS.removeIf(id -> server.getPlayerList().getPlayer(id) == null);

        // The overlay is turned on by an op-only command: a player deopped since then stops receiving hive data.
        for (var sp : server.getPlayerList().getPlayers()) {
            if (ENABLED_PLAYERS.contains(sp.getUUID()) && !sp.hasPermissions(net.minecraft.commands.Commands.LEVEL_GAMEMASTERS)) {
                setEnabled(sp, false);
            }
        }

        for (var sp : server.getPlayerList().getPlayers()) {
            if (ENABLED_PLAYERS.contains(sp.getUUID())) {
                push(sp);
            }
        }
    }

    /** Server stop: nobody has it on in the next world. */
    public static void clearAll() {
        ENABLED_PLAYERS.clear();
        tickCounter = 0;
    }

    /** Whether the given player currently has the overlay enabled (server-authoritative). */
    public static boolean isEnabled(UUID playerId) {
        return ENABLED_PLAYERS.contains(playerId);
    }

    /**
     * Enable/disable the overlay for a player directly (used by the {@code render} command, which already runs
     * server-side so it needs no C2S packet). On enable, pushes data immediately.
     */
    public static void setEnabled(ServerPlayer player, boolean enabled) {
        if (enabled) {
            ENABLED_PLAYERS.add(player.getUUID());
            push(player);
        } else {
            ENABLED_PLAYERS.remove(player.getUUID());
            clear(player);
        }
    }

    private static void push(ServerPlayer player) {
        var data = HiveRenderDataBuilder.build(player);
        Alien.MOD.networking().sendToClient(player, new S2CHiveRenderDataPayload(data));
    }

    private static void clear(ServerPlayer player) {
        Alien.MOD.networking().sendToClient(player, new S2CHiveRenderDataPayload(HiveRenderDataBuilder.empty()));
    }
}
