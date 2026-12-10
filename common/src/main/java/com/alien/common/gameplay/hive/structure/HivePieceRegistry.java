package com.alien.common.gameplay.hive.structure;

import com.alien.Alien;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Parsed hive structure pieces (footprint, typed sockets, functional positions) loaded from the .nbt templates, so the
 * planner can ask which pieces attach to a socket. Loaded at server start (and lazily by {@link #get(MinecraftServer)}
 * if asked earlier), read again after a data pack reload, and cleared on server stop.
 */
public final class HivePieceRegistry {

    public static final HivePieceRegistry INSTANCE = new HivePieceRegistry();

    private final Map<ResourceLocation, HivePiece> pieces = new HashMap<>();

    private boolean loaded;

    private HivePieceRegistry() {}

    /** The registry, loaded from the server's structure templates on first call. */
    public static HivePieceRegistry get(MinecraftServer server) {
        if (!INSTANCE.loaded) {
            INSTANCE.load(server);
        }
        return INSTANCE;
    }

    /**
     * Parses every catalog piece into a {@link HivePiece}. Missing or unreadable templates are logged and skipped, so
     * one bad piece never breaks the catalog.
     */
    public void load(MinecraftServer server) {
        pieces.clear();
        var manager = server.getStructureManager();
        int ok = 0;
        int missing = 0;
        for (var id : HivePieceCatalog.all()) {
            var templateOpt = manager.get(id);
            if (templateOpt.isEmpty()) {
                Alien.LOGGER.warn("Hive piece template not found: {}", id);
                missing++;
                continue;
            }
            try {
                StructureTemplate template = templateOpt.get();
                CompoundTag nbt = template.save(new CompoundTag());
                HivePiece piece = HivePieceParser.parse(id, nbt);
                pieces.put(id, piece);
                ok++;
            } catch (Exception e) {
                Alien.LOGGER.error("Failed to parse hive piece {}: {}", id, e.toString());
            }
        }
        loaded = true;
        Alien.LOGGER.info("Hive piece registry loaded: {} pieces ({} missing)", ok, missing);
    }

    /** The parsed piece for an id, or null if it wasn't loaded. */
    public HivePiece get(ResourceLocation id) {
        return pieces.get(id);
    }

    /** All loaded pieces (read-only). */
    public Map<ResourceLocation, HivePiece> all() {
        return Collections.unmodifiableMap(pieces);
    }

    /** Normal-set pieces with the given door type. Prefer the variant overload: growth is strain-scoped. */
    public List<HivePiece> piecesWithDoorType(String doorType) {
        return piecesWithDoorType(doorType, null);
    }

    /**
     * Pieces of the variant's strain set (normal, aberrant, nether or irradiated) exposing a socket of the given door
     * type in their authored orientation. Strain hives grow from their own architecture.
     */
    public List<HivePiece> piecesWithDoorType(
        String doorType,
        @org.jetbrains.annotations.Nullable com.alien.common.model.alien.variant.AlienVariant variant
    ) {
        return pieces.values()
            .stream()
            // Any strain's queen chamber is the founding seed only, never a growth piece.
            .filter(p -> !HivePieceCatalog.isQueenChamber(p.id()))
            .filter(p -> HivePieceCatalog.belongsToStrain(p.id(), variant))
            .filter(p -> p.hasSocketType(doorType))
            .toList();
    }

    public boolean isLoaded() {
        return loaded;
    }

    /**
     * The templates may have changed (a data pack reload): the next {@link #get(MinecraftServer)} reads them again. The
     * current pieces stay until then.
     */
    public void markStale() {
        loaded = false;
    }

    /** Drops all loaded pieces. Call on server stop; the next {@link #get(MinecraftServer)} reloads. */
    public void clear() {
        pieces.clear();
        loaded = false;
    }
}
