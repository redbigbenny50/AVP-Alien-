package com.alien.common.registry.init;

import com.alien.Alien;
import com.alien.common.gameplay.hive.containment.PlayerVisitDataStore;
import com.blib.api.common.registry.v1.BLibBuiltInRegistries;
import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.registry.v1.BLibRegistry;
import com.blib.api.common.storage.v1.DataStore;
import com.blib.api.common.storage.v1.DataStoreType;

import java.util.function.Supplier;

/** Chunk-scoped persistent stores. Registered through BLib so the data rides the chunk's own save. */
public class AlienDataStoreTypes {

    private static final BLibRegistry<DataStoreType<?>> REGISTRY =
        Alien.MOD.registries().create(BLibBuiltInRegistries.DATA_STORE_TYPES);

    /** When a player was last in this chunk — see {@link PlayerVisitDataStore}. */
    public static final BLibHolder<DataStoreType<PlayerVisitDataStore>> PLAYER_VISIT = register(
        "player_visit",
        () -> new DataStoreType<>(PlayerVisitDataStore::new)
    );

    private AlienDataStoreTypes() {}

    private static <T extends DataStore> BLibHolder<DataStoreType<T>> register(
        String path,
        Supplier<DataStoreType<T>> supplier
    ) {
        return REGISTRY.createHolder(path, supplier);
    }

    /**
     * Must call {@code registerAll()}: {@code createHolder} only declares the holder, and without this the first access
     * to {@link #PLAYER_VISIT} throws "Trying to access unbound value".
     */
    public static void initialize() {
        REGISTRY.registerAll();
    }
}
