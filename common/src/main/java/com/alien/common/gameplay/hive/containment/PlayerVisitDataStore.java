package com.alien.common.gameplay.hive.containment;

import com.blib.api.common.storage.v1.DataStore;
import net.minecraft.nbt.CompoundTag;

/**
 * When a player was last in this chunk: the half of containment detection movement can't see (a zoo is visited, a
 * ravine isn't). Stored on the chunk rather than the entity so it survives the chunk unloading. Game time, so it
 * doesn't advance while the world is closed.
 */
public class PlayerVisitDataStore implements DataStore {

    private static final String NBT_LAST_SEEN = "LastSeenGameTime";

    /**
     * Volatile: written from the server tick, read from the chunk-unload path, which C2ME can run on worker threads.
     */
    private volatile long lastSeenGameTime = Long.MIN_VALUE;

    /** Stamps a visit. Cheap enough to call from a per-tick player sweep. */
    public void stamp(long gameTime) {
        lastSeenGameTime = gameTime;
    }

    /** Whether a player has been here within {@code withinTicks}. Never visited answers false. */
    public boolean visitedWithin(long gameTime, long withinTicks) {
        if (lastSeenGameTime == Long.MIN_VALUE) {
            return false;
        }
        if (gameTime - lastSeenGameTime > withinTicks) {
            // Expire here (the only place with a game time): clearing makes save() write an empty tag, which BLib's
            // chunk store removes from the region file.
            lastSeenGameTime = Long.MIN_VALUE;
            return false;
        }
        return true;
    }

    public long lastSeenGameTime() {
        return lastSeenGameTime;
    }

    @Override
    public void load(CompoundTag compoundTag) {
        lastSeenGameTime = compoundTag.contains(NBT_LAST_SEEN)
            ? compoundTag.getLong(NBT_LAST_SEEN)
            : Long.MIN_VALUE;
    }

    @Override
    public void save(CompoundTag compoundTag) {
        if (lastSeenGameTime != Long.MIN_VALUE) {
            compoundTag.putLong(NBT_LAST_SEEN, lastSeenGameTime);
        }
    }
}
