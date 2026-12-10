package com.alien.client.render;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Client-side mirror of {@code CaptureHoldManager}: which mobs are held, and by whom. Filled from
 * {@code S2CCaptureHoldPayload} and read by the render inject that draws the capture chain. Keyed by network entity id,
 * which is what the payload ships.
 */
public final class CaptureHoldClientState {

    /**
     * A hold not re-announced for this long is dropped; the server re-announces live holds once a second. Each hold
     * also remembers its mob's UUID and is dropped if the id later resolves to a different entity, since network ids
     * are reused and a missed release would otherwise chain the player to an unrelated mob.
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

    /** The world the holds belong to; a new one (relog, portal) forgets them all, as network ids start over. */
    private static java.lang.ref.WeakReference<net.minecraft.world.level.Level> heldLevel = new java.lang.ref.WeakReference<>(null);

    private CaptureHoldClientState() {}

    private static void forgetOnWorldChange(@Nullable net.minecraft.world.level.Level level) {
        if (level != null && heldLevel.get() != level) {
            heldLevel = new java.lang.ref.WeakReference<>(level);
            HELD.clear();
            METAL.clear();
        }
    }

    public static void put(int mobId, int holderId) {
        var level = net.minecraft.client.Minecraft.getInstance().level;
        forgetOnWorldChange(level);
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

    /** Forgets every hold. Also done by itself when the world changes. */
    public static void clear() {
        HELD.clear();
        METAL.clear();
    }

    /** The chain metal on each held mob, so it is drawn in that metal (see CaptureChainMetal). */
    private static final Map<Integer, Integer> METAL = new ConcurrentHashMap<>();

    public static void putMetal(int mobId, int metal) {
        forgetOnWorldChange(net.minecraft.client.Minecraft.getInstance().level);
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
            METAL.remove(mob.getId());
            return null;
        }

        if (entry.mobUuid == null) {
            entry.mobUuid = mob.getUUID();
        } else if (!entry.mobUuid.equals(mob.getUUID())) {
            // The id now belongs to a different entity: that hold is long over.
            HELD.remove(mob.getId(), entry);
            METAL.remove(mob.getId());
            return null;
        }

        Entity holder = mob.level().getEntity(entry.holderId);
        return holder instanceof LivingEntity living && living.isAlive() ? holder : null;
    }
}
