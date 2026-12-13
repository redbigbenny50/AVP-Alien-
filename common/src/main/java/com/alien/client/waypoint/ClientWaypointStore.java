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
 * Client-only registry of pinned tracked queens, keyed by UUID. The tracking PDA writes here; the beacon renderer reads
 * from here. Every tracker reply from the server moves the pins to the queens' new positions. While any pin exists the
 * beam renderer asks the server for a fresh list every couple of seconds ({@link #pollServer}), so beams follow their
 * queens with the PDA closed. Not saved: pins last for the connection.
 */
public final class ClientWaypointStore {

    /** A single pinned waypoint. Carries enough to draw a beam. */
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
     * <p>
     * Weakly held: a strong static reference kept the last connection, and its whole client world, after leaving.
     */
    private static java.lang.ref.WeakReference<Object> owner = new java.lang.ref.WeakReference<>(null);

    /** Game ticks between background tracker requests while pins exist and the PDA screen is closed. */
    private static final long POLL_TICKS = 40L;

    /** Game time of the last background request; reset when the clock goes backwards (new world). */
    private static long lastPoll = -POLL_TICKS;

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

    /**
     * Moves every pin to where the server now places its queen, and drops pins whose tracker has gone dark or no longer
     * exists. The server always sends the full tracker list, so a pin missing from it has nothing left to follow.
     */
    public static void refresh(
        List<com.alien.common.gameplay.level.saveddata.TrackedQueenRow> rows
    ) {
        validateOwner();
        if (PINNED.isEmpty()) {
            return;
        }

        var byId = new java.util.HashMap<UUID, com.alien.common.gameplay.level.saveddata.TrackedQueenRow>();
        for (var row : rows) {
            byId.put(row.id(), row);
        }

        var it = PINNED.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var row = byId.get(entry.getKey());
            if (row == null) {
                it.remove();
            } else {
                entry.setValue(new Waypoint(row.id(), row.name(), row.dimension(), row.pos()));
            }
        }
    }

    /**
     * Asks the server for the tracker list about every two seconds while pins exist, so pinned beams keep following
     * their queens after the PDA is closed. The open PDA screen polls on its own, so this stays quiet then. The server
     * only answers players carrying a PDA.
     */
    public static void pollServer(long gameTime) {
        validateOwner();
        if (PINNED.isEmpty()) {
            return;
        }
        if (net.minecraft.client.Minecraft.getInstance().screen instanceof com.alien.client.gui.TrackingPdaScreen) {
            return;
        }
        if (gameTime < lastPoll || gameTime - lastPoll >= POLL_TICKS) {
            lastPoll = gameTime;
            com.alien.Alien.MOD.networking()
                .sendToServer(
                    com.alien.common.network.payload.C2SRequestTrackedQueensPayload.INSTANCE
                );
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
