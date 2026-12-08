package com.alien.common.gameplay.hive.structure;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;

/**
 * An open doorway socket on the hive's frontier, where the hive can attach a new piece. Records the owning chunk, the
 * direction the doorway faces and the door type label, so the planner only connects matching sockets.
 *
 * @param chunk       the chunk on whose edge this doorway sits
 * @param facing      the direction the doorway faces (toward the chunk a new attached piece would occupy)
 * @param doorType    the door type label this socket matches against (only same-label sockets connect)
 * @param cornerRun   how many corner pieces chain in a row up to this socket (for the corner-run cap; 0 to reset)
 * @param straightRun how many straight pieces chain in a row up to this socket (for the straight-run cap; 0 resets)
 */
public record FrontierSocket(
    ChunkPos chunk,
    Direction facing,
    String doorType,
    int cornerRun,
    int straightRun
) {

    private static final String NBT_X = "X";

    private static final String NBT_Z = "Z";

    private static final String NBT_FACING = "Facing";

    private static final String NBT_DOOR_TYPE = "DoorType";

    private static final String NBT_CORNER_RUN = "CornerRun";

    private static final String NBT_STRAIGHT_RUN = "StraightRun";

    public CompoundTag toTag() {
        var tag = new CompoundTag();
        tag.putInt(NBT_X, chunk.x);
        tag.putInt(NBT_Z, chunk.z);
        tag.putString(NBT_FACING, facing.getName());
        tag.putString(NBT_DOOR_TYPE, doorType);
        tag.putInt(NBT_CORNER_RUN, cornerRun);
        tag.putInt(NBT_STRAIGHT_RUN, straightRun);
        return tag;
    }

    public static FrontierSocket fromTag(CompoundTag tag) {
        var chunk = new ChunkPos(tag.getInt(NBT_X), tag.getInt(NBT_Z));
        var facing = Direction.byName(tag.getString(NBT_FACING));
        if (facing == null) {
            facing = Direction.NORTH;
        }
        return new FrontierSocket(
            chunk,
            facing,
            tag.getString(NBT_DOOR_TYPE),
            tag.getInt(NBT_CORNER_RUN),
            tag.getInt(NBT_STRAIGHT_RUN)
        );
    }
}
