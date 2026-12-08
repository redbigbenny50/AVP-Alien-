package com.alien.common.network.handler;

import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.level.saveddata.TrackedQueenRegistry;
import com.alien.common.network.payload.C2SDestroyTrackerPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.UUID;

/**
 * Server side of {@link C2SDestroyTrackerPayload}: clears the queen's tracker tag and removes her from the
 * tracked-queen registry. If she is unloaded the clear is queued so she doesn't re-register on reload. A deliberate
 * removal, so no "tracker lost" warning.
 */
public final class DestroyTrackerHandler {

    private DestroyTrackerHandler() {}

    public static void handle(C2SDestroyTrackerPayload payload, Player player) {
        if (!(player instanceof ServerPlayer sp)) {
            return;
        }

        // Only someone carrying a Tracking PDA: a modified client could send this without one, and the tracker list is
        // shared by everyone on the server.
        if (!TrackedQueensRequestHandler.carriesPda(sp)) {
            return;
        }

        UUID queenId = payload.queenId();

        // Clear the tag on the live entity if she's loaded anywhere.
        for (var level : sp.server.getAllLevels()) {
            Entity entity = level.getEntity(queenId);
            if (entity instanceof Queen queen) {
                queen.setTracked(false);
                break;
            }
        }

        // Drop her from the registry and queue the tag clear in case she's unloaded.
        TrackedQueenRegistry.getOrCreate(sp.server).ifSome(registry -> {
            registry.untrack(queenId);
            registry.markPendingDestroy(queenId);
        });
    }
}
