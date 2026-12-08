package com.alien.common.gameplay.hive.structure;

import net.minecraft.core.BlockPos;

import java.util.List;

/**
 * The functional (non-connection) positions in a hive structure piece, found by the loader in one pass, which drive the
 * systems that populate a placed room. Piece-relative (unrotated template coordinates); the assembler converts them to
 * world positions on placement. Vent facing is derived at runtime from the room centre, so isn't stored.
 *
 * @param eggBeds     floor-row {@code resin_tendril} positions; eggs sit on top (up to the per-room cap)
 * @param royalVats   royal-jelly vat positions (filled from the hive's royal jelly bank)
 * @param scourgeVats scourge-jelly vat positions (filled from the scourge bank)
 * @param vents       {@code resin_vent} positions: emergence and travel nodes
 */
public record FunctionalPositions(
    List<BlockPos> eggBeds,
    List<BlockPos> royalVats,
    List<BlockPos> scourgeVats,
    List<BlockPos> vents
) {

    public static FunctionalPositions empty() {
        return new FunctionalPositions(List.of(), List.of(), List.of(), List.of());
    }

    public int eggCapacity(int perRoomCap) {
        return Math.min(eggBeds.size(), perRoomCap);
    }
}
