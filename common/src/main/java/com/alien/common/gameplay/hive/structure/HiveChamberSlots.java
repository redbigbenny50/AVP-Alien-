package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.init.block.AlienBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Slot reader for functional chambers: the resin-tendril floor row the templates carry, where egg chambers bed their
 * ovomorphs and jelly vaults grow vats. Only read for a chunk whose recorded piece is the right chamber. Deterministic
 * per chunk, spaced, kept off the wall ring; positions are the standing space one block above the tendril.
 */
public final class HiveChamberSlots {

    /** Ovomorph beds per egg chamber. */
    public static final int EGG_BEDS_PER_CHAMBER = 6;

    /** Jelly vats generated per vault. */
    public static final int VATS_PER_VAULT = 10;

    /** Jelly vats per build-free jelly or scourge cluster. */
    public static final int VATS_PER_CLUSTER = 6;

    private static final int PREFERRED_SPACING = 3; // aim for this spread first...

    private static final int EGG_FLOOR_SPACING = 2; // ...eggs keep at least one clear block between them

    private static final int VAT_FLOOR_SPACING = 1; // ...vats may touch as a last resort (guarantees the full 10)

    private static final int WALL_MARGIN = 2; // keep slots off the chunk edge (doorways stay clear)

    private HiveChamberSlots() {}

    /** The egg-bed standing positions for an egg-chamber chunk. */
    public static List<BlockPos> eggBedSlots(ServerLevel level, HiveLocation location, ChunkPos chamber) {
        // Build-free honours buildFreeEggClusterSize (max 6, the same as a chamber).
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()) {
            var size = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.config().buildFreeEggClusterSize();
            return slots(level, location, chamber, Math.max(1, Math.min(EGG_BEDS_PER_CHAMBER, size)), EGG_FLOOR_SPACING);
        }
        return slots(level, location, chamber, EGG_BEDS_PER_CHAMBER, EGG_FLOOR_SPACING);
    }

    /** The vat positions for a jelly-vault chunk. */
    public static List<BlockPos> vatSlots(ServerLevel level, HiveLocation location, ChunkPos chamber) {
        // A build-free jelly cluster holds 6 vats, as specced; a built vault holds 10.
        var count = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()
            ? VATS_PER_CLUSTER
            : VATS_PER_VAULT;
        return slots(level, location, chamber, count, VAT_FLOOR_SPACING);
    }

    /** Air, or the hive's own resin growth (veins/webs) - neither blocks an egg bed or a jelly vat. */
    private static boolean isEmptyForSlot(net.minecraft.world.level.block.state.BlockState state) {
        return state.isAir()
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS)
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS);
    }

    /**
     * Picks up to {@code count} spaced slots from the chamber's tendril floor, inside the wall margin. Deterministic
     * per chunk, so the same chamber always yields the same slots.
     */
    private static List<BlockPos> slots(ServerLevel level, HiveLocation location, ChunkPos chamber, int count, int floorSpacing) {
        // In build-free, hiveFloorY() is the bottom of the band, so a cluster's floor is measured where it really is.
        boolean buildFree = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive();
        int floorY = buildFree
            ? com.alien.common.gameplay.hive.config.BuildFreeClusters.clusterFloorY(level, location, chamber)
            : location.hiveFloorY();
        if (floorY == HiveLocation.NO_GROUND) {
            return List.of();
        }
        var candidates = new ArrayList<BlockPos>();
        var pos = new BlockPos.MutableBlockPos();
        for (int x = chamber.getMinBlockX() + WALL_MARGIN; x <= chamber.getMaxBlockX() - WALL_MARGIN; x++) {
            for (int z = chamber.getMinBlockZ() + WALL_MARGIN; z <= chamber.getMaxBlockZ() - WALL_MARGIN; z++) {
                pos.set(x, floorY, z);
                // Match the tendril tag, not the normal strain's block, so every strain's floors count.
                if (!level.getBlockState(pos).is(com.alien.common.registry.tag.AlienBlockTags.RESIN_TENDRILS)) {
                    continue;
                }
                // A spot already holding a vat is still a slot, so placed vats don't shift the pick or multiply on
                // regrow.
                var above = level.getBlockState(pos.move(0, 1, 0));
                boolean occupiedByVat = above.is(AlienBlocks.JELLY_VAT.get());
                if (buildFree) {
                    // Room for tall aliens and hosts; see BuildFreeClusters.CLUSTER_HEADROOM.
                    if (occupiedByVat || com.alien.common.gameplay.hive.config.BuildFreeClusters.hasHeadroom(level, x, floorY + 1, z)) {
                        candidates.add(new BlockPos(x, floorY + 1, z));
                    }
                    continue;
                }
                // Resin growth (veins, webs) on a tendril must not disqualify a slot, or haulers find no free bed.
                if (
                    !occupiedByVat
                        && (!isEmptyForSlot(above) || !isEmptyForSlot(level.getBlockState(pos.move(0, 1, 0))))
                ) {
                    continue;
                }
                candidates.add(new BlockPos(x, floorY + 1, z));
            }
        }
        // Deterministic shuffle, then fill at PREFERRED_SPACING and re-sweep at tighter spacing (down to floorSpacing)
        // until the count is met.
        var random = RandomSource.create(chamber.toLong() ^ 0x51075L);
        for (int i = candidates.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            var tmp = candidates.get(i);
            candidates.set(i, candidates.get(j));
            candidates.set(j, tmp);
        }
        var chosen = new ArrayList<BlockPos>(count);
        for (int spacing = PREFERRED_SPACING; spacing >= floorSpacing && chosen.size() < count; spacing--) {
            for (BlockPos candidate : candidates) {
                if (chosen.size() >= count) {
                    break;
                }
                if (chosen.contains(candidate)) {
                    continue;
                }
                boolean spaced = true;
                for (BlockPos existing : chosen) {
                    if (
                        Math.max(
                            Math.abs(candidate.getX() - existing.getX()),
                            Math.abs(candidate.getZ() - existing.getZ())
                        ) < spacing
                    ) {
                        spaced = false;
                        break;
                    }
                }
                if (spaced) {
                    chosen.add(candidate);
                }
            }
        }
        return chosen;
    }
}
