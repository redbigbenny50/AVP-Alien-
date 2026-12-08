package com.alien.common.gameplay.hive.vent;

import com.alien.common.gameplay.block.entity.resin.vent.ResinVentBlockEntity;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.model.alien.variant.AlienVariantType;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * How a vent gets built: in an open cell resting against a solid face (floor, wall or ceiling), with resin web on every
 * side that touches air and resin spread over the rock around it. Nothing is bored into the wall; ducting is a
 * teleport, so the vent never needs to be a hole, and it stays reachable on foot.
 */
public final class VentPlacement {

    private VentPlacement() {}

    /** How far the resin creeps over the rock around a new vent. */
    private static final int RESIN_RADIUS = 2;

    /**
     * Does this position sit inside a different live hive's claim? Compared by location id, not lineage, so a daughter
     * venting into her mother's hive still counts.
     */
    public static boolean isInsideForeignTerritory(Level level, BlockPos pos, HiveLocation placer) {
        var occupant = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE
            .getByChunk(level.dimension(), new net.minecraft.world.level.ChunkPos(pos));
        return occupant != null && occupant.isAlive() && !occupant.id().equals(placer.id());
    }

    /**
     * Builds a vent at {@code ventPos}, stamps its role and registers it with the owning hive at once, so the party
     * system sees it immediately rather than after a block-entity bind tick.
     *
     * @param ventPos  an open cell resting against at least one solid face; see {@link #restsOnSolidFace}
     * @param location the hive location that owns this vent
     */
    public static void place(Level level, BlockPos ventPos, AlienVariantType variant, VentKind kind, HiveLocation location) {
        var resin = variant.resin().get();
        var resinWeb = variant.resinWeb().get();
        var resinVent = variant.resinVent().get();

        level.setBlock(ventPos, resinVent.defaultBlockState(), Block.UPDATE_ALL);

        // A vent dug into another live hive's claim is an invader's door, whoever placed it. Decided here because every
        // vent is placed through this method; venting inside its own claim is ordinary.
        var effectiveKind = isInsideForeignTerritory(level, ventPos, location) ? VentKind.INVADER : kind;

        if (level.getBlockEntity(ventPos) instanceof ResinVentBlockEntity vent) {
            vent.setKind(effectiveKind);
            vent.markKindCurrent();
            // Bind to the owning hive at birth, so a vent on unclaimed frontier ground keeps its owner across reloads
            // (getByChunk only knows claimed chunks).
            if (location != null) {
                vent.setBoundLocation(location.id());
            }
        }

        // Register now; the vent manager is what the party system queries (findSurfaceVents / findPartyVents).
        if (location != null) {
            location.ventManager().addVent(ventPos.immutable(), effectiveKind);
        }

        // Web every side that touches air. Xenomorphs pass through web freely; nothing else does.
        for (var direction : Direction.values()) {
            var neighbour = ventPos.relative(direction);
            if (isOpen(level, neighbour)) {
                level.setBlock(neighbour, resinWeb.defaultBlockState(), Block.UPDATE_ALL);
            }
        }

        // Creep resin over the rock around the mouth, the same way the hive resins ground it claims.
        for (
            var offset : BlockPos.betweenClosed(
                ventPos.offset(-RESIN_RADIUS, -RESIN_RADIUS, -RESIN_RADIUS),
                ventPos.offset(RESIN_RADIUS, RESIN_RADIUS, RESIN_RADIUS)
            )
        ) {
            var pos = offset.immutable();
            if (pos.equals(ventPos)) {
                continue;
            }
            if (isResinnableRock(level, pos, variant)) {
                level.setBlock(pos, resin.defaultBlockState(), Block.UPDATE_ALL);
            }
        }
    }

    /**
     * True if {@code pos} is in a chunk holding one of this hive's built pieces, inside its slab. Vents don't belong
     * there: room upkeep clears them as debris and leaves their webbing floating. Same test as
     * CreateVentAction.isInsideBuiltStructure.
     */
    public static boolean isInsideBuiltStructure(HiveLocation location, BlockPos pos) {
        return location != null
            && location.structurePieceByChunk().containsKey(new net.minecraft.world.level.ChunkPos(pos))
            && location.withinSlab(pos.getY());
    }

    /** True if this cell is open (air, or something the hive may grow through) rather than solid rock. */
    public static boolean isOpen(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.isAir() || state.canBeReplaced();
    }

    /**
     * True if this OPEN cell rests against at least one solid face - the block whose surface the vent will sit on. Any
     * face counts: a vent may sit on the floor, cling to a wall, or hang from a ceiling.
     */
    public static boolean restsOnSolidFace(Level level, BlockPos pos) {
        for (var direction : Direction.values()) {
            var neighbour = pos.relative(direction);
            if (level.getBlockState(neighbour).isFaceSturdy(level, neighbour, direction.getOpposite())) {
                return true;
            }
        }
        return false;
    }

    /** Solid rock the hive is allowed to resin over. Never touches blocks the xenomorphs cannot work. */
    private static boolean isResinnableRock(Level level, BlockPos pos, AlienVariantType variant) {
        var state = level.getBlockState(pos);
        if (state.isAir() || state.canBeReplaced()) {
            return false; // not rock - leave the open space open
        }
        if (state.is(AlienBlockTags.XENOMORPH_IMMUNE)) {
            return false;
        }
        if (state.is(variant.resin().get()) || state.is(variant.resinVent().get())) {
            return false; // already ours
        }
        return state.is(variant.resinReplaceableTag());
    }
}
