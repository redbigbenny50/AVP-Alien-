package com.alien.client.animation;

import com.alien.Alien;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import net.minecraft.world.entity.Entity;

import java.util.UUID;

/**
 * Logs, on the client, which clip a watched entity's animation track is actually playing, frame by frame.
 * <p>
 * The server's {@code AnimationDiag} shows which clip the animator chose; this shows whether that clip then runs.
 * {@code playing=idle state=PLAYING} on a frozen model points at bone application or rendering, {@code playing=null} or
 * {@code STOPPED} at the dispatch, and any other clip at a clip holding the track. Costs one UUID check per frame.
 */
public final class ClientTrackDiag {

    private static volatile UUID watched;

    private static volatile int framesLeft;

    private static String lastLine = "";

    private static int repeats;

    private ClientTrackDiag() {}

    public static void watch(UUID uuid, int frames) {
        watched = uuid;
        framesLeft = frames;
        lastLine = "";
        repeats = 0;
    }

    /**
     * Called from an animator after it has dispatched, with the track it dispatched onto.
     *
     * @param chose what the animator decided this frame, so the log lines up with the server diagnostic.
     */
    public static void record(Entity entity, AzEntityAnimator<?> animator, String trackName, String chose) {
        if (watched == null || framesLeft <= 0 || !watched.equals(entity.getUUID())) {
            return;
        }

        framesLeft--;

        var playing = "none";
        var state = "unknown";
        var behavior = "-";

        try {
            var track = animator.getAnimationTrackContainer().getOrNull(trackName);

            if (track == null) {
                state = "NO SUCH TRACK";
            } else {
                var current = track.currentAnimation();

                if (current != null) {
                    playing = current.animation().name();
                    behavior = String.valueOf(current.playBehavior());
                }

                var machine = track.stateMachine();
                state = machine.isPlaying()
                    ? "PLAYING"
                    : machine.isTransitioning()
                        ? "TRANSITIONING"
                        : machine.isPaused() ? "PAUSED" : machine.isStopped() ? "STOPPED" : "?";
            }
        } catch (Throwable throwable) {
            // A diagnostic must never crash the render thread; report the error and carry on.
            state = "ERROR " + throwable.getClass().getSimpleName();
        }

        var line = String.format("chose=%-10s playing=%-24s state=%-14s behavior=%s", chose, playing, state, behavior);

        if (line.equals(lastLine)) {
            repeats++;
        } else {
            if (repeats > 0) {
                Alien.LOGGER.info("[trackdiag]   ... same for {} more frames", repeats);
                repeats = 0;
            }
            Alien.LOGGER.info("[trackdiag] {}", line);
            lastLine = line;
        }

        if (framesLeft <= 0) {
            if (repeats > 0) {
                Alien.LOGGER.info("[trackdiag]   ... same for {} more frames", repeats);
            }
            Alien.LOGGER.info("[trackdiag] === finished ===");
            watched = null;
        }
    }
}
