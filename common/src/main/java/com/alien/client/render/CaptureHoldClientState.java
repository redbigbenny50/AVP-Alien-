package com.alien.client.render;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side mirror of {@code CaptureHoldManager}: which mobs are currently held, and by whom. Populated from
 * {@code S2CCaptureHoldPayload} (grab/release) and read by the draw-only render inject to draw the capture chain.
 * <p>
 * Keyed by network entity id rather than UUID because that is what the payload ships and what the client level can
 * resolve cheaply. Stale entries are self-healing: a hold that ends sends a release, and {@link #holderOf} only returns
 * a holder that still resolves to a {@code Player}, so a recycled id can never draw a chain to the wrong entity.
 */
public final class CaptureHoldClientState {

    /**
     * Oct 10 - A HOLD IS TIED TO THE MOB IT WAS MADE ON, AND EXPIRES WHEN THE SERVER STOPS VOUCHING FOR IT.
     * <p>
     * [tester screenshot] "somehow at certain angles the capture chain can go past the player holding it" - a second
     * chain ran from the player out to a distant mob. Entries were keyed by NETWORK id only, and the server's release
     * is only sent while the mob is alive and near: a held mob that died, unloaded or wandered out of sync range left
     * its entry behind, and the next entity the client was handed that same id (ids are reused) was drawn chained to
     * the player - visible only when that entity was on screen, hence "at certain angles". The old note said a recycled
     * id could not do this; it only checked the HOLDER, never that the MOB was still the same one.
     * <ul>
     * <li>Each hold now remembers the mob's UUID (bound the first time the mob is seen) and is dropped the moment the
     * id resolves to a different entity.</li>
     * <li>The server re-announces every live hold once a second, so a hold not re-announced for {@link #EXPIRY_MILLIS}
     * is over and is dropped - whatever release packet was missed.</li>
     * </ul>
     */
    private static final long EXPIRY_MILLIS = 3000L;

    private static final class Entry {

        final int holderId;

        @Nullable
        UUID mobUuid;

        long lastSeenMillis;

        Entry(int holderId, @Nullable UUID mobUuid) {
            this.holderId = holderId;
            this.mobUuid = mobUuid;
            this.lastSeenMillis = System.currentTimeMillis();
        }
    }

    /** mob network id -> hold. */
    private static final Map<Integer, Entry> HELD = new ConcurrentHashMap<>();

    private CaptureHoldClientState() {}

    public static void put(int mobId, int holderId) {
        var level = net.minecraft.client.Minecraft.getInstance().level;
        var mob = level == null ? null : level.getEntity(mobId);
        var existing = HELD.get(mobId);

        // A re-announce of the same hold keeps its bound UUID; anything else starts a fresh entry.
        if (
            existing != null && existing.holderId == holderId && (mob == null || existing.mobUuid == null || existing.mobUuid.equals(
                mob.getUUID()
            ))
        ) {
            existing.lastSeenMillis = System.currentTimeMillis();

            if (existing.mobUuid == null && mob != null) {
                existing.mobUuid = mob.getUUID();
            }

            return;
        }

        HELD.put(mobId, new Entry(holderId, mob == null ? null : mob.getUUID()));
    }

    public static void remove(int mobId) {
        HELD.remove(mobId);
        METAL.remove(mobId);
    }

    public static void clear() {
        HELD.clear();
        METAL.clear();
    }

    /** Oct 22 - the metal of the chain on each held mob, so it is drawn in that metal (see CaptureChainMetal). */
    private static final Map<Integer, Integer> METAL = new ConcurrentHashMap<>();

    public static void putMetal(int mobId, int metal) {
        METAL.put(mobId, metal);
    }

    public static int metalOf(Entity mob) {
        return METAL.getOrDefault(mob.getId(), 0);
    }

    /** The player holding {@code mob} right now, resolved in the mob's (client) level, or {@code null} if none. */
    @Nullable
    public static Entity holderOf(Entity mob) {
        var entry = HELD.get(mob.getId());

        if (entry == null) {
            return null;
        }

        if (System.currentTimeMillis() - entry.lastSeenMillis > EXPIRY_MILLIS) {
            HELD.remove(mob.getId(), entry);
            return null;
        }

        if (entry.mobUuid == null) {
            entry.mobUuid = mob.getUUID();
        } else if (!entry.mobUuid.equals(mob.getUUID())) {
            // The id now belongs to a different entity: that hold is long over.
            HELD.remove(mob.getId(), entry);
            return null;
        }

        Entity holder = mob.level().getEntity(entry.holderId);
        return holder instanceof LivingEntity living && living.isAlive() ? holder : null;
    }
}
