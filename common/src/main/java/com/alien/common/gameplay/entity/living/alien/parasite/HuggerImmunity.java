package com.alien.common.gameplay.entity.living.alien.parasite;

import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * After a host tears a hugger off: huggers leave it alone for {@link #IMMUNITY_TICKS} (checked in
 * {@code AlienPredicates.isFreeHost} and egg carrying), and each escape makes the next struggle need more mashes. The
 * escalation drops one step per {@link #ESCALATION_DECAY_TICKS} without an escape. Both maps are in memory and weakly
 * keyed, so a respawned player starts clean.
 */
public final class HuggerImmunity {

    private HuggerImmunity() {}

    /** How long a host that fought a hugger off is left alone: 30 seconds. */
    public static final int IMMUNITY_TICKS = 30 * 20;

    /** One escalation step is shed for every five minutes without another escape. */
    public static final int ESCALATION_DECAY_TICKS = 5 * 60 * 20;

    private static final Map<Entity, Long> IMMUNE_UNTIL = new WeakHashMap<>();

    private static final Map<Entity, Escalation> ESCALATIONS = new WeakHashMap<>();

    /** True if huggers must currently leave this host alone. */
    public static boolean isImmune(Entity host) {
        // Server only: these maps are filled on the server, and in singleplayer the client thread reading them at the
        // same time could corrupt them. Attaching is decided on the server anyway.
        if (host.level().isClientSide) {
            return false;
        }

        var until = IMMUNE_UNTIL.get(host);
        if (until == null) {
            return false;
        }
        if (host.level().getGameTime() >= until) {
            IMMUNE_UNTIL.remove(host);
            return false;
        }
        return true;
    }

    /** A host tore a hugger off: grant the window and make the next one harder. */
    public static void onEscape(Entity host) {
        var now = host.level().getGameTime();
        IMMUNE_UNTIL.put(host, now + IMMUNITY_TICKS);

        var escalation = ESCALATIONS.computeIfAbsent(host, ignored -> new Escalation());
        decay(escalation, now);
        escalation.escapes++;
        escalation.lastEscapeTick = now;
    }

    /** How many escapes currently count against this host, after decay. */
    public static int escapeCount(Entity host) {
        var escalation = ESCALATIONS.get(host);
        if (escalation == null) {
            return 0;
        }

        decay(escalation, host.level().getGameTime());

        if (escalation.escapes <= 0) {
            ESCALATIONS.remove(host);
            return 0;
        }
        return escalation.escapes;
    }

    /** Clear both the immunity and the escalation (used on death). */
    public static void reset(Entity host) {
        IMMUNE_UNTIL.remove(host);
        ESCALATIONS.remove(host);
    }

    /** Shed one escalation step per {@link #ESCALATION_DECAY_TICKS} elapsed. */
    private static void decay(Escalation escalation, long now) {
        if (escalation.escapes <= 0) {
            return;
        }

        var elapsed = now - escalation.lastEscapeTick;
        if (elapsed < ESCALATION_DECAY_TICKS) {
            return;
        }

        var steps = (int) (elapsed / ESCALATION_DECAY_TICKS);
        escalation.escapes = Math.max(0, escalation.escapes - steps);
        escalation.lastEscapeTick = now;
    }

    private static final class Escalation {

        private int escapes;

        private long lastEscapeTick;
    }
}
