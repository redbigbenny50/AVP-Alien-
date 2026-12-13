package com.alien.common.gameplay.hive.vent;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Per-{@link com.alien.common.gameplay.hive.location.HiveLocation} registry of known
 * {@link com.alien.common.gameplay.block.entity.resin.vent.ResinVentBlockEntity} positions in its territory. In memory
 * only; vents re-register on chunk load via the block-entity tick.
 */
public class HiveVentManager {

    private final HiveVentCache hiveVentCache;

    /** What each vent is for. Re-populated from the block entities on chunk load, like the position cache. */
    private final Map<BlockPos, VentKind> kindByVent;

    public HiveVentManager() {
        this.hiveVentCache = new HiveVentCache();
        this.kindByVent = new HashMap<>();
    }

    public void addVent(BlockPos blockPos, VentKind kind) {
        hiveVentCache.add(blockPos, null);
        kindByVent.put(blockPos, kind);
    }

    public void removeVent(BlockPos blockPos) {
        hiveVentCache.removeVent(blockPos);
        kindByVent.remove(blockPos);
    }

    /** What this vent is for, or null if it is not a known vent of this location. */
    public @Nullable VentKind kindOf(BlockPos blockPos) {
        return kindByVent.get(blockPos);
    }

    /** True if this vent is one of the given kinds. Unknown vents match nothing. */
    public boolean isKind(BlockPos blockPos, VentKind... kinds) {
        var kind = kindByVent.get(blockPos);
        if (kind == null) {
            return false;
        }
        for (var candidate : kinds) {
            if (kind == candidate) {
                return true;
            }
        }
        return false;
    }

    /** Every known vent of the given kinds. */
    public Set<BlockPos> ventsOfKind(VentKind... kinds) {
        var wanted = EnumSet.noneOf(VentKind.class);
        for (var kind : kinds) {
            wanted.add(kind);
        }

        var result = new HashSet<BlockPos>();
        for (var entry : kindByVent.entrySet()) {
            if (wanted.contains(entry.getValue())) {
                result.add(entry.getKey());
            }
        }
        return result;
    }

    /** How many vents of this kind the hive has. The dig cap counts frontier vents only; structure vents are free. */
    public int ventCountOfKind(VentKind kind) {
        var count = 0;
        for (var value : kindByVent.values()) {
            if (value == kind) {
                count++;
            }
        }
        return count;
    }

    public Set<BlockPos> getVentsWithinSection(BlockPos blockPos) {
        return hiveVentCache.getVentsForSection(blockPos);
    }

    public Set<BlockPos> getVentsWithinSection(SectionPos sectionPos) {
        return hiveVentCache.getVentsForSection(sectionPos);
    }

    /** All known vent positions in this location's territory, for debug and inspection. */
    public Set<BlockPos> allVents() {
        return hiveVentCache.allVents();
    }

    /**
     * All known vents in the given chunk column, at any Y. Used by {@code SurfacePartyLifecycleTask} for the vent-drop
     * cap; the caller filters by depth.
     */
    public Set<BlockPos> getVentsWithinChunk(net.minecraft.world.level.ChunkPos chunkPos) {
        // From the chunk index (a copy, as before, so callers may change it), not a walk of every vent.
        return new java.util.HashSet<>(hiveVentCache.getVentsForChunk(chunkPos));
    }

    /** Every vent is in both maps (added and removed together), so this is the count without copying the set. */
    public int ventCount() {
        return kindByVent.size();
    }
}
