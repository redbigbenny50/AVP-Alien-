package com.alien.common.gameplay.hive.lifecycle;

import com.alien.common.gameplay.entity.living.alien.Alien;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * On peaceful, aliens don't exist in the world: every alien in a loaded chunk is saved whole (with any alien riders) to
 * this level's data and removed, then restored with the same UUID once difficulty rises and its chunk loads. Removal
 * uses UNLOADED_TO_CHUNK so the hive treats it as "away", not dead. Everything is stored in one batch after the level
 * tick, so a queen and her egg sack can't see each other vanish mid-tick. Non-alien riders are set down and stay.
 */
public final class PeacefulStasis extends SavedData {

    private static final String DATA_NAME = "avp_alien_peaceful_stasis";

    private static final String NBT_ENTRIES = "Entries";

    private static final String NBT_CHUNK = "Chunk";

    private static final String NBT_ENTITY = "Entity";

    /** How often aliens are put into stasis while peaceful. Peaceful already stops mob damage to players. */
    private static final int STASH_INTERVAL_TICKS = 10;

    /** How often stored aliens are checked for a loaded chunk to return to once peaceful ends. */
    private static final int RESTORE_INTERVAL_TICKS = 20;

    private static final SavedData.Factory<PeacefulStasis> FACTORY = new SavedData.Factory<>(
        PeacefulStasis::new,
        PeacefulStasis::load,
        null
    );

    /** Stored aliens by the chunk they were in, each a full saveAsPassenger tag. */
    private final Map<Long, List<CompoundTag>> byChunk = new HashMap<>();

    private PeacefulStasis() {}

    /**
     * Called after every level tick, both sides; does nothing on the client.
     *
     * @param level the level that just ticked
     */
    public static void tick(Level level) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }

        var time = serverLevel.getGameTime();

        if (isPeaceful(serverLevel)) {
            if (time % STASH_INTERVAL_TICKS == 0L) {
                stash(serverLevel);
            }
        } else if (time % RESTORE_INTERVAL_TICKS == 0L) {
            restore(serverLevel);
        }
    }

    /**
     * Whether the world is on peaceful. Difficulty is world-wide, so any level gives the same answer.
     *
     * @param level any level
     * @return true on peaceful
     */
    public static boolean isPeaceful(Level level) {
        return level.getDifficulty() == Difficulty.PEACEFUL;
    }

    private static PeacefulStasis get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, DATA_NAME);
    }

    private static void stash(ServerLevel level) {
        var aliens = level.getEntities(EntityTypeTest.forClass(Alien.class), alien -> !alien.isRemoved());

        if (aliens.isEmpty()) {
            return;
        }

        var data = get(level);
        var stored = 0;
        var roots = 0;

        for (var alien : List.copyOf(aliens)) {
            // Removed already as a passenger of an earlier root, or stored together with the alien it rides.
            if (alien.isRemoved() || alien.getVehicle() instanceof Alien) {
                continue;
            }

            // Anything that is not an alien stays in the world: set it down first so it is not saved with the alien.
            var riders = new ArrayList<Entity>();

            for (var rider : alien.getIndirectPassengers()) {
                riders.add(rider);
            }

            for (var rider : riders) {
                if (!(rider instanceof Alien)) {
                    rider.stopRiding();
                }
            }

            var tag = new CompoundTag();

            // Vanilla refuses entities it cannot serialise; such an alien is left where it is rather than lost.
            if (!alien.saveAsPassenger(tag)) {
                continue;
            }

            data.byChunk.computeIfAbsent(new ChunkPos(alien.blockPosition()).toLong(), key -> new ArrayList<>()).add(tag);

            var group = alien.getPassengersAndSelf().toList();

            // Passengers first, so each comes off a root that is still there.
            for (var i = group.size() - 1; i >= 0; i--) {
                var entity = group.get(i);

                if (!entity.isRemoved()) {
                    entity.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
                    // Kept in this data, not its chunk: without this BLib took it as gone when that chunk next loaded
                    // and removed it from its hive's factions, so it came back from stasis hiveless.
                    com.blib.api.common.entity.v1.HeldOffWorld.held(entity);
                }
            }

            stored += group.size();
            roots++;
        }

        if (roots > 0) {
            data.setDirty();
            com.alien.Alien.LOGGER.info(
                "Peaceful: {} alien(s) put into stasis in {} - they return where they were when the difficulty goes up",
                stored,
                level.dimension().location()
            );
        }
    }

    private static void restore(ServerLevel level) {
        var data = get(level);

        if (data.byChunk.isEmpty()) {
            return;
        }

        var restored = 0;
        var dropped = 0;
        var iterator = data.byChunk.entrySet().iterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();

            // Only into a chunk whose entities are loaded: elsewhere it waits until the chunk loads.
            if (!level.areEntitiesLoaded(entry.getKey())) {
                continue;
            }

            for (var tag : entry.getValue()) {
                var entity = EntityType.loadEntityRecursive(tag, level, loaded -> loaded);

                if (entity == null) {
                    dropped++;
                    com.alien.Alien.LOGGER.warn(
                        "Peaceful: a stored alien of unknown type {} could not be restored and was dropped",
                        tag.getString("id")
                    );
                    continue;
                }

                // False only if an entity with its UUID is already in the world - never put the same alien back twice.
                if (level.tryAddFreshEntityWithPassengers(entity)) {
                    restored += (int) entity.getPassengersAndSelf().count();
                } else {
                    dropped++;
                    com.alien.Alien.LOGGER.warn(
                        "Peaceful: stored {} {} is already in the world - not restored a second time",
                        tag.getString("id"),
                        entity.getUUID()
                    );
                }
            }

            iterator.remove();
            data.setDirty();
        }

        if (restored > 0 || dropped > 0) {
            com.alien.Alien.LOGGER.info(
                "Peaceful over: {} alien(s) returned in {}{}",
                restored,
                level.dimension().location(),
                data.byChunk.isEmpty() ? "" : " - the rest return as their chunks load"
            );
        }
    }

    private static PeacefulStasis load(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new PeacefulStasis();

        for (var element : tag.getList(NBT_ENTRIES, Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) element;
            data.byChunk.computeIfAbsent(entry.getLong(NBT_CHUNK), key -> new ArrayList<>()).add(entry.getCompound(NBT_ENTITY));
        }

        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var list = new ListTag();

        for (var chunk : byChunk.entrySet()) {
            for (var entity : chunk.getValue()) {
                var entry = new CompoundTag();
                entry.putLong(NBT_CHUNK, chunk.getKey());
                entry.put(NBT_ENTITY, entity);
                list.add(entry);
            }
        }

        tag.put(NBT_ENTRIES, list);
        return tag;
    }

    /**
     * Whether any aliens of this level are held in stasis. A chain (anchor or mob-to-mob) whose mob is missing waits
     * while this is true: the mob may be in here, and comes back when the difficulty rises. Checked by
     * AnchorBlockEntity and MobChainManager, which otherwise released a captured queen after 30 s on peaceful.
     */
    public static boolean holdsAny(ServerLevel level) {
        return !get(level).byChunk.isEmpty();
    }

    /**
     * How many aliens of this level are in stasis, for diagnostics.
     *
     * @param level the level
     * @return stored root aliens (each may carry alien passengers)
     */
    public static int storedCount(ServerLevel level) {
        var count = 0;

        for (var entries : Collections.unmodifiableMap(get(level).byChunk).values()) {
            count += entries.size();
        }

        return count;
    }
}
