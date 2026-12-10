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
        var loaded = false;
        for (var level : sp.server.getAllLevels()) {
            Entity entity = level.getEntity(queenId);
            if (entity instanceof Queen queen) {
                queen.setTracked(false);
                loaded = true;
                break;
            }
        }

        // Drop her from the registry, and queue the tag clear only for a tracked queen who is unloaded: the queue is
        // saved, so an id that isn't tracked (a stale screen, a modified client) must never be added to it.
        var wasLoaded = loaded;
        TrackedQueenRegistry.getOrCreate(sp.server).ifSome(registry -> {
            if (!registry.isTracked(queenId)) {
                return;
            }
            registry.untrack(queenId);
            if (!wasLoaded) {
                registry.markPendingDestroy(queenId);
            }
        });
    }
}
