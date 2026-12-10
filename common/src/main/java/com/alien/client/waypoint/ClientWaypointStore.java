package com.alien.client.waypoint;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Client-only registry of pinned tracked queens, keyed by UUID. The tracking PDA writes here; the beacon renderer and
 * map-mod bridges (Xaero's / JourneyMap) read from here. Not saved: pins last for the connection.
 */
public final class ClientWaypointStore {

    /** A single pinned waypoint. Carries enough to draw a beam and to hand off to a map mod. */
    public record Waypoint(
        UUID id,
        String name,
        ResourceKey<Level> dimension,
        BlockPos pos
    ) {}

    private static final Map<UUID, Waypoint> PINNED = new LinkedHashMap<>();

    /**
     * The server connection the current pins belong to. A static store would otherwise carry pins into every world
     * opened later in the same game session.
     * <p>
     * Keyed to the connection rather than a logout event so it needs no loader wiring: each join builds a new
     * {@code ClientPacketListener}, so the first read after a join drops the old pins. Changing dimension keeps them.
     */
    /** Weakly held: a strong static reference kept the last connection, and its whole client world, after leaving. */
    private static java.lang.ref.WeakReference<Object> owner = new java.lang.ref.WeakReference<>(null);

    private ClientWaypointStore() {}

    /** Drops every pin (and the lost-queen alert list) the moment they belong to a connection that is gone. */
    private static void validateOwner() {
        var connection = net.minecraft.client.Minecraft.getInstance().getConnection();
        if (connection != owner.get()) {
            PINNED.clear();
            com.alien.client.gui.ClientTrackerAlerts.clear();
            owner = new java.lang.ref.WeakReference<>(connection);
        }
    }

    public static boolean isPinned(UUID id) {
        validateOwner();
        return id != null && PINNED.containsKey(id);
    }

    public static void pin(Waypoint waypoint) {
        validateOwner();
        if (waypoint != null && waypoint.id() != null) {
            PINNED.put(waypoint.id(), waypoint);
        }
    }

    public static void unpin(UUID id) {
        validateOwner();
        if (id != null) {
            PINNED.remove(id);
        }
    }

    /** Snapshot of all current pins, safe to iterate while the store mutates. */
    public static Collection<Waypoint> all() {
        validateOwner();
        return List.copyOf(PINNED.values());
    }

    public static void clear() {
        PINNED.clear();
    }
}
