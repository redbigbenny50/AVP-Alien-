package com.alien.common.gameplay.block.entity.resin.node;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import com.mojang.serialization.Dynamic;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelAccessor;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class ResinSpreader implements NBTSerializable {

    private static final Logger LOGGER = LoggerFactory.getLogger(ResinSpreader.class);

    private static final String CURSORS_KEY = "cursors";

    // The maximum number of cursors that can be controlled by a resin spreader at any given time.
    private static final int CURSOR_LIMIT = 32;

    // The maximum charge value that a cursor can maintain.
    private static final int MAX_CHARGE = 1000;

    public static ResinSpreader create() {
        return new ResinSpreader();
    }

    private final int chargeDecayRate;

    private List<ChargeCursor> cursors;

    private ResinSpreader() {
        this.chargeDecayRate = 10;
        this.cursors = new ArrayList<>();
    }

    /** Whether any spread is under way (cursors to save). */
    public boolean hasCursors() {
        return !cursors.isEmpty();
    }

    public int chargeDecayRate() {
        return this.chargeDecayRate;
    }

    public void addCursors(BlockPos blockPos, int totalCharge) {
        addCursors(blockPos, totalCharge, null);
    }

    public void addCursors(BlockPos blockPos, int totalCharge, @Nullable ChargeCursor.SpreadCost spreadCost) {
        var pendingSpreadCost = spreadCost;
        while (totalCharge > 0) {
            var chargeForCursor = Math.min(totalCharge, MAX_CHARGE);
            addCursor(new ChargeCursor(blockPos, chargeForCursor, pendingSpreadCost));
            pendingSpreadCost = null;
            totalCharge -= chargeForCursor;
        }
    }

    private void addCursor(ChargeCursor chargeCursor) {
        if (cursors.size() < CURSOR_LIMIT) {
            cursors.add(chargeCursor);
        }
    }

    public void updateCursors(LevelAccessor levelAccessor, BlockPos nodePos, RandomSource randomSource) {
        if (this.cursors.isEmpty()) {
            return;
        }

        // Cursors that get retained/kept will be added to this list.
        var retainedCursors = new ArrayList<ChargeCursor>();
        // Caches low-charge cursors by block position, preferring the one with the smallest charge when multiple
        // cursors occupy the same position.
        var cursorsByPos = new HashMap<BlockPos, ChargeCursor>();

        for (var cursor : cursors) {
            cursor.update(levelAccessor, nodePos, randomSource, this);

            if (cursor.charge > 0) {
                // The cursor still has charge left to it after updating.
                var cursorPos = cursor.getPos();
                var cachedCursor = cursorsByPos.get(cursorPos);

                if (cachedCursor == null) {
                    // If there is no cursor at this position yet, then add the cursor under this position and continue.
                    cursorsByPos.put(cursorPos, cursor);
                    retainedCursors.add(cursor);
                } else if (
                    cursor.getSpreadCost() == null
                        && cachedCursor.getSpreadCost() == null
                        && cursor.charge + cachedCursor.charge <= MAX_CHARGE
                ) {
                    // Overlapping cursors whose combined charge is under the maximum merge into one.
                    cachedCursor.mergeWith(cursor);
                } else {
                    // The current cursor could not be combined with the cached cursor, so retain it.
                    retainedCursors.add(cursor);

                    if (cursor.charge < cachedCursor.charge) {
                        // Keep the weaker cursor in the map: the map exists to merge low-charge cursors.
                        cursorsByPos.put(cursorPos, cursor);
                    }
                }
            }
        }

        this.cursors = retainedCursors;
    }

    public void recordSuccessfulConversion(ChargeCursor chargeCursor) {
        var spreadCost = chargeCursor.consumeSpreadCost();
        if (spreadCost == null || spreadCost.biomassCost() <= 0) {
            return;
        }

        var location = HiveLocationRegistry.INSTANCE.get(new HiveLocationId(spreadCost.locationId()));
        if (location == null || !location.isAlive()) {
            return;
        }

        location.setBiomass(location.biomass() - spreadCost.biomassCost());
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            lineage.markDirty();
        }
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(CURSORS_KEY, 9)) {
            cursors.clear();
            var list = ChargeCursor.CODEC
                .listOf()
                .parse(new Dynamic<>(NbtOps.INSTANCE, compoundTag.getList(CURSORS_KEY, 10)))
                .resultOrPartial(LOGGER::error)
                .orElseGet(ArrayList::new);

            var cursorCount = Math.min(list.size(), CURSOR_LIMIT);

            for (var i = 0; i < cursorCount; i++) {
                addCursor(list.get(i));
            }
        }
    }

    @Override
    public void save(CompoundTag compoundTag) {
        ChargeCursor.CODEC
            .listOf()
            .encodeStart(NbtOps.INSTANCE, cursors)
            .resultOrPartial(LOGGER::error)
            .ifPresent(tag -> compoundTag.put(CURSORS_KEY, tag));
    }
}
