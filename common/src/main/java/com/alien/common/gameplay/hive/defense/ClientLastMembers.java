package com.alien.common.gameplay.hive.defense;

import java.util.HashSet;
import java.util.Set;

/**
 * Client copy of the last-members outline list, read per frame by the glow mixin. The server resends it every second
 * while it applies; it lapses {@link #LAPSE_MILLIS} after the last one, so leaving or logging out clears it.
 */
public final class ClientLastMembers {

    private static final long LAPSE_MILLIS = 3000L;

    private static volatile Set<Integer> ids = Set.of();

    private static volatile long receivedAt;

    private ClientLastMembers() {}

    public static void accept(String text) {
        receivedAt = System.currentTimeMillis();
        if (text.isEmpty()) {
            ids = Set.of();
            return;
        }
        var set = new HashSet<Integer>();
        for (var part : text.split(",")) {
            try {
                set.add(Integer.parseInt(part));
            } catch (NumberFormatException ignored) {}
        }
        ids = Set.copyOf(set);
    }

    public static boolean isHighlighted(int entityId) {
        var current = ids;
        return !current.isEmpty() && System.currentTimeMillis() - receivedAt < LAPSE_MILLIS && current.contains(entityId);
    }
}
