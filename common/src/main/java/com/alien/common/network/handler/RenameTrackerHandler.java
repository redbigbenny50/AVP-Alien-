package com.alien.common.network.handler;

import com.alien.common.gameplay.level.saveddata.TrackedQueenRegistry;
import com.alien.common.network.payload.C2SRenameTrackerPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * Server-side handler for {@link C2SRenameTrackerPayload}. Updates the tracked queen's label in the registry. Empty or
 * over-long names are ignored; the change shows up on the next PDA refresh.
 */
public final class RenameTrackerHandler {

    private static final int MAX_NAME_LENGTH = 32;

    private RenameTrackerHandler() {}

    public static void handle(C2SRenameTrackerPayload payload, Player player) {
        if (!(player instanceof ServerPlayer sp)) {
            return;
        }
        // Only someone carrying a Tracking PDA: a modified client could send this without one, and the tracker list is
        // shared
        // by everyone on the server.
        if (!TrackedQueensRequestHandler.carriesPda(sp)) {
            return;
        }
        // Stripped of anything chat refuses (the section sign): the name is shared to chat, and the server kicks a
        // player whose message holds one.
        String name = net.minecraft.util.StringUtil.filterText(payload.newName()).trim();
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            return;
        }
        TrackedQueenRegistry.getOrCreate(sp.server).ifSome(registry -> registry.rename(payload.queenId(), name));
    }
}
