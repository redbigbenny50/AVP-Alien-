package com.alien.common.gameplay.hive.lifecycle;

import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhase;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps daughters out of limbo. A daughter walking to her site often stops in a chunk that is still loaded but no
 * longer simulated (past the simulation distance), and would stand frozen there until the chunk unloads. Every daughter
 * on her way is noted here as she walks; a periodic check hands a frozen one to a founder convoy, the same hand-off as
 * when her chunk unloads ({@link com.alien.common.gameplay.hive.location.HiveIdentityReserveUnloadHandler}).
 */
public final class TravellingDaughters {

    /** How often each dimension is checked, in ticks. */
    private static final int CHECK_INTERVAL_TICKS = 100;

    private static final Map<UUID, ResourceKey<Level>> WALKING = new HashMap<>();

    private TravellingDaughters() {}

    /** Called from her LOCATION-phase tick. Cheap: one map write. */
    public static void note(Queen queen) {
        WALKING.put(queen.getUUID(), queen.level().dimension());
    }

    public static void tick(Level level) {
        if (
            !(level instanceof ServerLevel serverLevel)
                || WALKING.isEmpty()
                || serverLevel.getGameTime() % CHECK_INTERVAL_TICKS != 0
        ) {
            return;
        }

        var iterator = WALKING.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (!entry.getValue().equals(serverLevel.dimension())) {
                continue;
            }

            // Not found: unloaded (the unload hand-off had its turn), dead or gone.
            if (
                !(serverLevel.getEntity(entry.getKey()) instanceof Queen queen)
                    || !queen.isAlive()
                    || queen.getLifecyclePhaseManager().getPhase() != QueenLifecyclePhase.LOCATION
            ) {
                iterator.remove();
                continue;
            }

            // Still simulated: she is walking. Frozen in a chunk that no longer ticks: send her on.
            if (serverLevel.isPositionEntityTicking(queen.blockPosition())) {
                continue;
            }

            if (com.alien.common.gameplay.hive.location.HiveIdentityReserveUnloadHandler.handOffFrozenDaughter(queen)) {
                iterator.remove();
            }
        }
    }

    /** Forgets everything when the server stops. */
    public static void clear() {
        WALKING.clear();
    }
}
