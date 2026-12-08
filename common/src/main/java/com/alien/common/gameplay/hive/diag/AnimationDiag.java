package com.alien.common.gameplay.hive.diag;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/**
 * Logs, tick by tick, which animation branch a xenomorph's animator takes and why. Runs server-side: every animator
 * branches on synced values, so logging them reproduces the client's choice without a packet. A stiff mob shows as IDLE
 * every line (clip or track fault), WALK/IDLE flipping each tick (clips restarting), or a latched ATTACK/AIRBORNE.
 */
public final class AnimationDiag {

    private static volatile UUID watched;

    private static volatile int ticksLeft;

    private static String lastLine = "";

    private static int repeats;

    private AnimationDiag() {}

    /**
     * Set by the client at startup so the same command also starts the client-side track watch. A hook, because this is
     * common code; null on a dedicated server.
     */
    public static volatile java.util.function.BiConsumer<UUID, Integer> clientWatchHook;

    public static void watch(UUID uuid, int ticks) {
        watched = uuid;
        ticksLeft = ticks;
        lastLine = "";
        repeats = 0;

        var hook = clientWatchHook;

        if (hook != null) {
            hook.accept(uuid, ticks);
        }
    }

    public static boolean isWatching() {
        return watched != null && ticksLeft > 0;
    }

    /** Called from the xenomorph's server tick. Cheap and inert unless this exact entity is being watched. */
    public static void record(Xenomorph xenomorph) {
        if (watched == null || ticksLeft <= 0 || !watched.equals(xenomorph.getUUID())) {
            return;
        }

        if (!(xenomorph.level() instanceof ServerLevel)) {
            return;
        }

        ticksLeft--;

        var attackType = xenomorph.attackType.get();
        var crawling = xenomorph.getCrawlingManager().isCrawling();
        var moving = xenomorph.isMovingHorizontally.get();
        var onGround = xenomorph.onGround();
        var quick = xenomorph.isMovingQuickly.get();
        var lunging = xenomorph.isLunging.get();
        var verticalSpeed = Math.abs(xenomorph.getDeltaMovement().y);

        // The animators all share this decision shape, so naming the branch here names the clip they will pick.
        String chose;
        if (!attackType.isNone()) {
            chose = "ATTACK(" + attackType + " id=" + xenomorph.attackId.get() + ")";
        } else if (lunging) {
            chose = "LUNGE";
        } else if (!onGround && verticalSpeed > 0.01D) {
            chose = "AIRBORNE";
        } else if (moving && onGround) {
            chose = crawling ? "CRAWL" : (quick ? "RUN" : "WALK");
        } else {
            chose = crawling ? "CRAWL_IDLE" : "IDLE";
        }

        var line = String.format(
            "chose=%-22s moving=%-5s onGround=%-5s quick=%-5s crawl=%-5s lunge=%-5s dY=%.4f",
            chose,
            moving,
            onGround,
            quick,
            crawling,
            lunging,
            verticalSpeed
        );

        // Collapse repeats so the transitions stand out.
        if (line.equals(lastLine)) {
            repeats++;
        } else {
            if (repeats > 0) {
                Alien.LOGGER.info("[animdiag]   ... same for {} more ticks", repeats);
                repeats = 0;
            }
            Alien.LOGGER.info("[animdiag] {}", line);
            lastLine = line;
        }

        if (ticksLeft <= 0) {
            if (repeats > 0) {
                Alien.LOGGER.info("[animdiag]   ... same for {} more ticks", repeats);
            }
            Alien.LOGGER.info("[animdiag] === watch finished for {} ===", xenomorph.getUUID());
            watched = null;
        }
    }
}
