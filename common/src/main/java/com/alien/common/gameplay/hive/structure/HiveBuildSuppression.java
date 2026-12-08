package com.alien.common.gameplay.hive.structure;

/**
 * Suppresses breach flagging while the hive itself is placing blocks. A breach is flagged when resin becomes air
 * (MixinBlockBehaviour_HiveBreachFlag), and a repair re-stamp replaces blocks, so without this every repair flagged a
 * new breach and the crew looped. Server thread only; a plain depth counter unwound in a finally can't leak.
 */
public final class HiveBuildSuppression {

    private static int depth;

    private HiveBuildSuppression() {}

    /** Whether the hive is currently placing blocks itself. */
    public static boolean isSuppressed() {
        return depth > 0;
    }

    /**
     * Runs hive block placement with breach flagging suppressed. Re-entrant (a stamp can nest inside upkeep inside a
     * repair), and unwound in a finally so a throw can't leave flagging off.
     */
    public static <T> T without(java.util.function.Supplier<T> placement) {
        depth++;

        try {
            return placement.get();
        } finally {
            depth--;
        }
    }
}
