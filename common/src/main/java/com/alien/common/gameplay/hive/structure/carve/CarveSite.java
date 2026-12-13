package com.alien.common.gameplay.hive.structure.carve;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.FrontierSocket;
import com.alien.common.gameplay.hive.structure.HivePieceRegistry;
import com.alien.common.gameplay.hive.structure.HiveStructurePlacer;
import com.alien.common.gameplay.hive.structure.PieceMatch;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Rotation;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * An in-progress hive build: one structure piece dug out and resined by workers instead of stamped instantly.
 * {@code HiveRouter.commission} creates it and {@link CarveSiteWork} advances it on the loaded tick. Work is per
 * {@code (x,z)} column: a worker reaches the base of the 16-tall slab and the rest collapses (dig) or fills in last
 * (resin). Excavation clears the template's air cells; fill is a bounded {@code placeInWorld} over dug columns, so it
 * matches the final stamp. Saved on the owning {@link HiveLocation} so a mid-build save never wedges the hive.
 */
public final class CarveSite {

    /** Max workers per role. */
    public static final int MAX_DIGGERS = 3;

    public static final int MAX_PLACERS = 2;

    /**
     * How many blocks above the floor a floor-standing worker reaches before the rest of the column collapses (dig) or
     * waits for the roof pass (fill).
     */
    public static final int REACH_HEIGHT = 4;

    // ---- NBT keys (saved on the owning HiveLocation under its ActiveCarveSite tag) ----

    private static final String NBT_PIECE = "Piece";

    private static final String NBT_ROTATION = "Rotation";

    private static final String NBT_ORIGIN_X = "OriginX";

    private static final String NBT_ORIGIN_Z = "OriginZ";

    /** Public: the never-wedge fallback reads the socket straight off a raw tag when the piece itself won't load. */
    public static final String NBT_SOCKET = "Socket";

    private static final String NBT_FLOOR_Y = "FloorY";

    private static final String NBT_CEILING_Y = "CeilingY";

    private static final String NBT_RESIN_OWED = "ResinOwed";

    private static final String NBT_DUG_COLUMNS = "DugColumns";

    private static final String NBT_FILLED_COLUMNS = "FilledColumns";

    /** Saved so a founding core can catch up on time the world wasn't watching; see CarveSiteWork. */
    private static final String NBT_NEXT_DIG_TICK = "NextDigTick";

    private static final String NBT_NEXT_FILL_TICK = "NextFillTick";

    /** Per-column build state: dug out, and resin placed. */
    public static final class ColumnProgress {

        /** The site whose running counts this column keeps up to date. */
        private final CarveSite owner;

        private boolean excavated;

        private boolean filled;

        private ColumnProgress(CarveSite owner) {
            this.owner = owner;
        }

        public boolean isExcavated() {
            return excavated;
        }

        public boolean isFilled() {
            return filled;
        }

        public void markExcavated() {
            if (excavated) {
                return;
            }
            this.excavated = true;
            owner.excavatedCount++;
            if (filled) {
                owner.completeCount++;
            }
        }

        public void markFilled() {
            if (filled) {
                return;
            }
            this.filled = true;
            owner.filledCount++;
            if (excavated) {
                owner.completeCount++;
            }
        }

        /** A column is complete only when dug and resined. */
        public boolean isComplete() {
            return excavated && filled;
        }
    }

    // ---- What/where: captured from the router, unchanged ----

    private final PieceMatch match;

    private final @Nullable FrontierSocket connectedTo;

    /** The slab band this piece occupies vertically: [floorY, ceilingY), captured at commission. */
    private final int floorY;

    private final int ceilingY;

    // ---- Progress: one entry per (x,z) column of the footprint ----

    private final Map<ColumnKey, ColumnProgress> columns;

    /** Resin biomass still owed for this piece. */
    private int resinBiomassOwed;

    // ---- Carve-tick state, rebuilt by CarveSiteWork.hydrate after commission or load (only the dig/fill timers are
    // saved). Package-private: only CarveSiteWork drives these. ----

    /** The resolved template, placement offset and settings, as the stamp uses. Null until hydrated. */
    @Nullable
    HiveStructurePlacer.ResolvedPlacement resolved;

    /** The template's authored air cells (world coords), grouped by column. Null until hydrated. */
    @Nullable
    Map<ColumnKey, List<BlockPos>> airCellsByColumn;

    /** Every footprint column, ordered outward from the connected socket: the dig/fill order. Null until hydrated. */
    @Nullable
    List<ColumnKey> workOrder;

    /**
     * Index into {@link #workOrder} before which every column is dug (dig) or resined (fill). Columns never lose
     * progress, so the fronts only move forward and each tick's front search starts here, not at the list head.
     */
    int digCursor;

    int fillCursor;

    /** Running counts, kept by {@link ColumnProgress}, so progress tests don't scan every column each tick. */
    private int excavatedCount;

    private int filledCount;

    private int completeCount;

    /** Game time of the next dig step / fill step. 0 = not yet scheduled (the first tick schedules them). */
    long nextDigTick;

    /**
     * Seeds the dig clock at commission so an unattended founding core accrues time from creation; see
     * {@code CarveSiteWork.catchUpFoundingDig}, which settles from this value.
     */
    public void startDigClock(long gameTime) {
        if (nextDigTick == 0L) {
            nextDigTick = gameTime;
        }
    }

    long nextFillTick;

    /**
     * True only after a fill patch actually failed to pay, cleared when one succeeds or the site completes. Not saved:
     * a reload retries the fill within seconds.
     */
    boolean starved;

    /**
     * The live crew: worker UUID to role, insertion-ordered. Not saved; workers are re-sourced after a reload. Managed
     * only by {@link CarveWorkers}.
     */
    final Map<UUID, CarveWorkers.Role> workers = new LinkedHashMap<>();

    /**
     * Whether this site has drafted that worker. Public for the idle sensor: a crew member must not read as bored, or
     * its wander would fight this site for the navigator.
     */
    public boolean hasWorker(UUID uuid) {
        return workers.containsKey(uuid);
    }

    /**
     * Workers materialized from reserves (not borrowed loaded drones). They fold back into reserves at completion and
     * are exempt from the working-adult member cap while assigned.
     */
    final Set<UUID> materializedWorkers = new HashSet<>();

    /**
     * Founding-core animation state: whether the queen's stand-dig has started and been stopped after full excavation.
     * Not saved; a reload mid-dig restarts the loop.
     */
    boolean queenDigStarted;

    boolean queenDigStopped;

    /** Game time of the next crew top-up / steering pass, and of the next unstaffed warning. 0 = immediately. */
    long nextCrewTick;

    long nextUnstaffedLogTick;

    /**
     * Builds a site for a piece the router chose: every column starts undug and unfilled. No world reads or changes.
     *
     * @param match       the piece, rotation and origin from the router
     * @param connectedTo the frontier socket it attaches to; null marks the founding core (the queen chamber)
     * @param location    the hive, read only for its floor/ceiling band
     */
    public CarveSite(PieceMatch match, @Nullable FrontierSocket connectedTo, HiveLocation location) {
        this(match, connectedTo, location.hiveFloorY(), location.hiveCeilingY());
    }

    /** Shared by the commission path and the NBT loader: same setup, the band passed explicitly. */
    private CarveSite(PieceMatch match, @Nullable FrontierSocket connectedTo, int floorY, int ceilingY) {
        this.match = match;
        this.connectedTo = connectedTo;
        this.floorY = floorY;
        this.ceilingY = ceilingY;
        this.columns = new LinkedHashMap<>();
        seedColumns();
    }

    /**
     * One ColumnProgress per block column of every occupied chunk, all fresh. The NBT loader re-applies the saved
     * dug/filled sets on top.
     */
    private void seedColumns() {
        for (ChunkPos chunk : match.occupiedChunks()) {
            int minX = chunk.getMinBlockX();
            int minZ = chunk.getMinBlockZ();
            for (int x = minX; x < minX + 16; x++) {
                for (int z = minZ; z < minZ + 16; z++) {
                    columns.put(new ColumnKey(x, z), new ColumnProgress(this));
                }
            }
        }
    }

    // ---- Persistence ----

    /** Saves what/where, the dig/fill timers, resin owed and per-column progress; other tick state isn't saved. */
    public CompoundTag save() {
        var tag = new CompoundTag();
        tag.putString(NBT_PIECE, match.piece().id().toString());
        tag.putString(NBT_ROTATION, match.rotation().name());
        tag.putInt(NBT_ORIGIN_X, match.originChunk().x);
        tag.putInt(NBT_ORIGIN_Z, match.originChunk().z);
        if (connectedTo != null) {
            tag.put(NBT_SOCKET, connectedTo.toTag());
        }
        tag.putInt(NBT_FLOOR_Y, floorY);
        tag.putInt(NBT_CEILING_Y, ceilingY);
        tag.putLong(NBT_NEXT_DIG_TICK, nextDigTick);
        tag.putLong(NBT_NEXT_FILL_TICK, nextFillTick);
        if (resinBiomassOwed > 0) {
            tag.putInt(NBT_RESIN_OWED, resinBiomassOwed);
        }
        var dug = new ArrayList<Long>();
        var filled = new ArrayList<Long>();
        for (var entry : columns.entrySet()) {
            long packed = pack(entry.getKey());
            if (entry.getValue().isExcavated()) {
                dug.add(packed);
            }
            if (entry.getValue().isFilled()) {
                filled.add(packed);
            }
        }
        tag.putLongArray(NBT_DUG_COLUMNS, dug);
        tag.putLongArray(NBT_FILLED_COLUMNS, filled);
        return tag;
    }

    /**
     * Rebuilds a site from NBT. Returns null if the piece no longer exists (datapack changed); the caller must then
     * apply the never-wedge fallback (restore the consumed socket) rather than silently dropping the tag.
     */
    public static @Nullable CarveSite load(CompoundTag tag, HivePieceRegistry registry, HiveLocation location) {
        var pieceId = ResourceLocation.parse(tag.getString(NBT_PIECE));
        var piece = registry.get(pieceId);
        if (piece == null) {
            return null;
        }
        Rotation rotation;
        try {
            rotation = Rotation.valueOf(tag.getString(NBT_ROTATION));
        } catch (IllegalArgumentException e) {
            return null;
        }
        var origin = new ChunkPos(tag.getInt(NBT_ORIGIN_X), tag.getInt(NBT_ORIGIN_Z));
        var socket = tag.contains(NBT_SOCKET) ? FrontierSocket.fromTag(tag.getCompound(NBT_SOCKET)) : null;
        int floor = tag.contains(NBT_FLOOR_Y) ? tag.getInt(NBT_FLOOR_Y) : location.hiveFloorY();
        int ceiling = tag.contains(NBT_CEILING_Y) ? tag.getInt(NBT_CEILING_Y) : location.hiveCeilingY();
        var site = new CarveSite(new PieceMatch(piece, rotation, origin), socket, floor, ceiling);
        site.resinBiomassOwed = tag.getInt(NBT_RESIN_OWED);
        site.nextDigTick = tag.getLong(NBT_NEXT_DIG_TICK);
        site.nextFillTick = tag.getLong(NBT_NEXT_FILL_TICK);
        for (long packed : tag.getLongArray(NBT_DUG_COLUMNS)) {
            var column = site.columns.get(unpack(packed));
            if (column != null) {
                column.markExcavated();
            }
        }
        for (long packed : tag.getLongArray(NBT_FILLED_COLUMNS)) {
            var column = site.columns.get(unpack(packed));
            if (column != null) {
                column.markFilled();
            }
        }
        return site;
    }

    private static long pack(ColumnKey key) {
        return ((long) key.x() << 32) | (key.z() & 0xFFFFFFFFL);
    }

    private static ColumnKey unpack(long packed) {
        return new ColumnKey((int) (packed >> 32), (int) packed);
    }

    public PieceMatch match() {
        return match;
    }

    public @Nullable FrontierSocket connectedTo() {
        return connectedTo;
    }

    /**
     * The founding core: the queen chamber, dug by the queen herself, outward from the centre at a fixed pace. The
     * eggsack waits on {@link #isFullyExcavated()}, and completion runs the founding tail instead of
     * {@code finalizePlacement}.
     */
    public boolean isFoundingCore() {
        return connectedTo == null;
    }

    public int floorY() {
        return floorY;
    }

    public int ceilingY() {
        return ceilingY;
    }

    /** The highest Y a floor-standing worker can reach in this piece: floor + reach, capped at the ceiling. */
    public int reachableCeilingY() {
        return Math.min(ceilingY, floorY + REACH_HEIGHT);
    }

    public Map<ColumnKey, ColumnProgress> columns() {
        return columns;
    }

    public ColumnProgress column(int x, int z) {
        return columns.get(new ColumnKey(x, z));
    }

    public int resinBiomassOwed() {
        return resinBiomassOwed;
    }

    public void setResinBiomassOwed(int owed) {
        this.resinBiomassOwed = owed;
    }

    /** Pays part of the resin debt; never goes negative. */
    public void payResin(int amount) {
        this.resinBiomassOwed = Math.max(0, this.resinBiomassOwed - amount);
    }

    /**
     * Whether the last fill bounced for lack of biomass. While true, the hive's discretionary spends (claims, caste
     * purchases) wait so income finishes this build first.
     */
    public boolean isStarved() {
        return starved;
    }

    /** Reserve-materialized workers currently assigned; exempt from the member cap while digging. */
    public int materializedWorkerCount() {
        return materializedWorkers.size();
    }

    /** Columns not yet resined: the denominator of the pay-as-you-fill price. */
    public int unfilledColumnCount() {
        return columns.size() - filledCount;
    }

    // ---- Progress queries ----

    /** Every column dug out: excavation is done and placers finish the rest. */
    public boolean isFullyExcavated() {
        return excavatedCount >= columns.size();
    }

    /** Fraction of columns excavated, 0..1; gates when resin fill starts trailing in. */
    public float excavatedFraction() {
        if (columns.isEmpty()) {
            return 1.0f;
        }
        return (float) excavatedCount / columns.size();
    }

    /** Every column dug and resined: ready for {@code finalizePlacement}. */
    public boolean isComplete() {
        return completeCount >= columns.size();
    }

    /** Columns dug out but not yet resined: the fill front has work only while this is above zero. */
    int dugUnfilledCount() {
        return excavatedCount - completeCount;
    }

    /** Fraction of columns complete, 0..1, for debug and progress display. */
    public float completionFraction() {
        if (columns.isEmpty()) {
            return 1.0f;
        }
        return (float) completeCount / columns.size();
    }

    /** A column address within the piece. Value-equal so it works as a map key. */
    public record ColumnKey(
        int x,
        int z
    ) {}

    /** One-line debug summary: which piece, where, how far along. */
    public String describe() {
        return "CarveSite[" + match.piece().id() + " @ " + match.originChunk()
            + ", columns=" + columns.size()
            + ", " + String.format("%.0f%%", completionFraction() * 100) + " complete]";
    }
}
