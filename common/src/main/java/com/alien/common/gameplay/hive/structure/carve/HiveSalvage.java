package com.alien.common.gameplay.hive.structure.carve;

import com.alien.common.gameplay.block.entity.container.ResinContainerBlockEntity;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Keeps what the hive would otherwise delete: ores and chest contents cleared by carving or stamping go into the resin
 * containers in the queen chamber. Runs on every cleared block, so the first checks are cheap: a tag test and a block
 * entity lookup, which reject almost everything. Nothing is queued or persisted: salvage is deposited at the moment of
 * capture.
 */
public final class HiveSalvage {

    /**
     * A cache, not state: container positions per location, so a dig step doesn't rescan the chamber per ore. Safe to
     * lose. Weak keys: a removed location (or one from a closed world) drops out by itself.
     */
    private static final Map<HiveLocation, CachedContainers> CONTAINER_CACHE = new java.util.WeakHashMap<>();

    /** How long a container list is trusted before it is rebuilt, in game ticks. */
    private static final long CACHE_LIFETIME_TICKS = 200L;

    private HiveSalvage() {}

    /**
     * Offers a block about to be cleared; anything worth keeping moves into the hive's containers. Call this before
     * {@code setBlock(AIR)}: it reads the block entity for chest contents.
     */
    public static void capture(ServerLevel level, HiveLocation location, BlockPos pos, BlockState state) {
        var salvageable = state.is(AlienBlockTags.HIVE_SALVAGE);
        var blockEntity = level.getBlockEntity(pos);
        var isContainer = blockEntity instanceof Container;

        if (!salvageable && !isContainer) {
            return;
        }

        var haul = new ArrayList<ItemStack>();

        if (salvageable) {
            // Store the block's own item, not its loot table (iron ore, not raw iron), which also sidesteps fortune and
            // silk touch.
            var item = state.getBlock().asItem();

            if (item != net.minecraft.world.item.Items.AIR) {
                haul.add(new ItemStack(item));
            }
        }

        if (isContainer) {
            drain((Container) blockEntity, haul);
        }

        if (haul.isEmpty()) {
            return;
        }

        deposit(level, location, haul);
    }

    /**
     * The stamp's salvage pass: {@code placeInWorld} overwrites the whole footprint with no per-block hook, so the box
     * is swept once just before. Bounded and one-shot. It does not clear what it takes (the stamp overwrites it
     * anyway), but containers are drained by {@code capture} so their items cannot spill as well.
     */
    public static void sweepBeforeStamp(ServerLevel level, HiveLocation location, BoundingBox box) {
        sweepBeforeStamp(level, location, box, null);
    }

    /**
     * As {@link #sweepBeforeStamp(ServerLevel, HiveLocation, BoundingBox)}, limited to the cells the stamp writes
     * ({@code written}, packed positions; null means the whole box). A stamp skips structure-void cells, so an ore
     * there was copied into the queen's containers on every re-stamp while staying in place, and a player's chest there
     * was emptied though never touched. Protected blocks (unbreakable, or should-not-be-destroyed) are skipped for the
     * same reason: every stamp leaves them in place (HiveStructurePlacer.KEEP_PROTECTED).
     */
    public static void sweepBeforeStamp(
        ServerLevel level,
        HiveLocation location,
        BoundingBox box,
        it.unimi.dsi.fastutil.longs.@org.jetbrains.annotations.Nullable LongSet written
    ) {
        var pos = new BlockPos.MutableBlockPos();

        for (var x = box.minX(); x <= box.maxX(); x++) {
            for (var y = box.minY(); y <= box.maxY(); y++) {
                for (var z = box.minZ(); z <= box.maxZ(); z++) {
                    pos.set(x, y, z);

                    if (written != null && !written.contains(pos.asLong())) {
                        continue;
                    }

                    var state = level.getBlockState(pos);

                    if (
                        state.isAir()
                            || com.alien.common.gameplay.hive.structure.HiveBlockProtection.isProtected(level, pos, state)
                    ) {
                        continue;
                    }

                    capture(level, location, pos.immutable(), state);
                }
            }
        }
    }

    /** The cells a template placed at {@code placeAt} with {@code settings} writes, as packed positions. */
    public static it.unimi.dsi.fastutil.longs.LongSet writtenCells(
        net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate template,
        net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings settings,
        BlockPos placeAt
    ) {
        var cells = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        var palettes = ((com.alien.mixin.StructureTemplateAccessor) template).avp_alien$palettes();

        if (palettes.isEmpty()) {
            return cells;
        }

        for (var info : settings.getRandomPalette(palettes, placeAt).blocks()) {
            cells.add(
                net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate
                    .calculateRelativePosition(settings, info.pos())
                    .offset(placeAt)
                    .asLong()
            );
        }

        return cells;
    }

    /**
     * Empties the source as it reads it, so a failed deposit cannot also leave the chest to drop its contents
     * (duplication).
     */
    private static void drain(Container container, List<ItemStack> haul) {
        for (var slot = 0; slot < container.getContainerSize(); slot++) {
            var stack = container.getItem(slot);

            if (stack.isEmpty()) {
                continue;
            }

            haul.add(stack.copy());
            container.setItem(slot, ItemStack.EMPTY);
        }
    }

    /**
     * Pushes a haul into the hive's containers in order until it fits or runs out of room. Overflow is voided, not
     * dropped, so carving never litters tunnels with item entities.
     */
    private static void deposit(ServerLevel level, HiveLocation location, List<ItemStack> haul) {
        var containers = containersFor(level, location);

        if (containers.isEmpty()) {
            return; // no chamber, no containers: the haul is voided
        }

        for (var stack : haul) {
            var remainder = stack;

            for (var containerPos : containers) {
                if (remainder.isEmpty()) {
                    break;
                }

                if (level.getBlockEntity(containerPos) instanceof ResinContainerBlockEntity container) {
                    remainder = container.offerSalvage(remainder);
                }
            }
            // Whatever is left over is voided, deliberately.
        }
    }

    /**
     * The location's resin containers, cached. Only loaded chunks are scanned; an unloaded chamber means this salvage
     * is voided rather than forcing a chunk load.
     */
    private static List<BlockPos> containersFor(ServerLevel level, HiveLocation location) {
        var cached = CONTAINER_CACHE.get(location);
        var now = level.getGameTime();

        if (cached != null && now >= cached.builtAtTick && now - cached.builtAtTick < CACHE_LIFETIME_TICKS) {
            return cached.positions;
        }

        var positions = findContainers(level, location);
        CONTAINER_CACHE.put(location, new CachedContainers(positions, now));

        return positions;
    }

    /**
     * The hive's deposit chests: the resin containers in its core chamber only, so a container a player places
     * elsewhere in the hive stays theirs. The slab check is kept because a claim is a column: without it a chest above
     * or below the core would receive the hive's loot.
     */
    private static List<BlockPos> findContainers(ServerLevel level, HiveLocation location) {
        var positions = new ArrayList<BlockPos>();

        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (!entry.getValue().contains("queen_chamber")) {
                continue;
            }

            collectFromChunk(level, entry.getKey(), location, positions);
        }

        return positions;
    }

    private static void collectFromChunk(
        ServerLevel level,
        ChunkPos chunkPos,
        HiveLocation location,
        List<BlockPos> positions
    ) {
        if (!level.hasChunk(chunkPos.x, chunkPos.z)) {
            return;
        }

        var chunk = level.getChunk(chunkPos.x, chunkPos.z);

        for (var blockEntity : chunk.getBlockEntities().values()) {
            if (!(blockEntity instanceof ResinContainerBlockEntity)) {
                continue;
            }

            // Inside the hive's own vertical band only; see findContainers.
            if (!location.withinSlab(blockEntity.getBlockPos().getY())) {
                continue;
            }

            positions.add(blockEntity.getBlockPos());
        }
    }

    /**
     * Drops a location's cached list, so the next salvage rebuilds it. Called when a queen chamber piece is recorded
     * (HiveLocation.assignStructure) and after the founding chamber stamp, so new containers are used at once.
     */
    public static void invalidate(HiveLocation location) {
        CONTAINER_CACHE.remove(location);
    }

    private record CachedContainers(
        List<BlockPos> positions,
        long builtAtTick
    ) {}
}
