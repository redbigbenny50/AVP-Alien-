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
 * Nov 9 - aliens do not exist in a peaceful world. [stated] "i would rather all the xenos queen included be stored as
 * data not persist in the world and then when the difficulty updates they would reappear where they were. it doesnt
 * make sense to have them existing in a peaceful world."
 * <p>
 * While the world is on peaceful, every alien in a loaded chunk - queens, empresses, members, wild ones, captives and
 * eggs alike - is written to this level's saved data, whole (health, genes, growth, hive membership, UUID, exact
 * position, and any alien riding it) and removed. When the difficulty goes back up, each one is put back exactly where
 * it was, with the same UUID, as soon as its chunk's entities are loaded.
 * <p>
 * <b>⚠ WHY UNLOADED_TO_CHUNK.</b> To the hive, stasis is "away", not dead: the removal must not run death or loss
 * handling. Alien.remove only treats KILLED as a death, and the hive's unload mixin only fires during a real chunk
 * unload for aliens still present - so neither touches a stasis removal. Vanilla frees the UUID on every removal reason
 * (PersistentEntitySectionManager.Callback.onRemove), so the alien can return with the same id.
 * <p>
 * <b>⚠ ONE BATCH, AFTER THE LEVEL TICK.</b> A queen and her egg sack, or an empress and hers, check on each other every
 * tick. Storing them one by one during their own ticks would let the second see its partner gone and react before it is
 * stored. Here everything goes in one pass with nothing ticking in between.
 * <p>
 * <b>⚠ SAVED LIKE A WORLD SAVE.</b> Each root alien is saved with saveAsPassenger, which carries its alien passengers
 * (an empress's egg sack). Removing the empress then discards the in-world egg sack (Empress.remove, as on any unload),
 * which the stored copy has already captured - so nothing is duplicated, and restoring is the ordinary load path.
 * Anything that is not an alien riding one (a carried host, a player) is set down and stays in the world.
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
