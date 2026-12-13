package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.vent.VentKind;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Which vents a party may use as a door, by the {@link VentKind} recorded at placement. Host hunts use surface vents
 * only (launch and return); biomass hunts and attack parties use surface or frontier; no outbound party launches from a
 * structure vent (internal ducts). The one exception is the internal host party's single drone, which emerges from a
 * structure vent because it fetches a mob already inside the hive (InternalHostPartyDispatch).
 */
public final class PartyVentUtil {

    private PartyVentUtil() {}

    /**
     * Where a party emerging from {@code vent} should appear: anywhere standable in the vent's chunk, preferring spots
     * near it, since vents are often buried. Null when the chunk has nowhere dry (an ocean vent); callers must not fall
     * back to the vent block.
     */
    public static @Nullable BlockPos surfaceEmergeSpot(ServerLevel level, BlockPos vent) {
        // Every member of a party asks in the same tick; the 256-column scan is done once and shared.
        var now = level.getGameTime();
        if (cachedLevel.get() == level && cachedTick == now && vent.equals(cachedVent)) {
            return pick(level, cachedCandidates);
        }

        var candidates = scanEmergeSpots(level, vent);
        cachedLevel = new java.lang.ref.WeakReference<>(level);
        cachedTick = now;
        cachedVent = vent.immutable();
        cachedCandidates = candidates;
        return pick(level, candidates);
    }

    /** Weak, so a closed world is not held. */
    private static java.lang.ref.WeakReference<ServerLevel> cachedLevel = new java.lang.ref.WeakReference<>(null);

    private static long cachedTick = Long.MIN_VALUE;

    private static @Nullable BlockPos cachedVent;

    private static List<BlockPos> cachedCandidates = List.of();

    private static @Nullable BlockPos pick(ServerLevel level, List<BlockPos> candidates) {
        if (candidates.isEmpty()) {
            return null;
        }
        return candidates.get(level.random.nextInt(Math.min(candidates.size(), 8)));
    }

    /** Standable spots in the vent's chunk, nearest first. */
    private static List<BlockPos> scanEmergeSpots(ServerLevel level, BlockPos vent) {
        var chunk = new ChunkPos(vent);
        var minX = chunk.getMinBlockX();
        var minZ = chunk.getMinBlockZ();

        var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(level);
        var candidates = new ArrayList<BlockPos>();
        for (int x = minX; x < minX + 16; x++) {
            for (int z = minZ; z < minZ + 16; z++) {
                // Ceiled dimensions: emerge on the vent's own cavern shelf, not the bedrock roof the heightmap reports.
                var y = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.surfaceY(level, profile, x, z, vent.getY());
                if (y == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.NO_SURFACE) {
                    continue;
                }
                var pos = new BlockPos(x, y, z);
                if (isStandable(level, pos)) {
                    candidates.add(pos);
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(pos -> pos.distSqr(vent)));
        return List.copyOf(candidates);
    }

    /** Open headroom on solid, dry ground. */
    private static boolean isStandable(ServerLevel level, BlockPos pos) {
        var ground = pos.below();
        var groundState = level.getBlockState(ground);
        if (!groundState.getFluidState().isEmpty()) {
            return false; // never stand a party on water
        }
        if (!groundState.isFaceSturdy(level, ground, Direction.UP)) {
            return false;
        }
        return isFree(level, pos) && isFree(level, pos.above());
    }

    /**
     * Air, or the hive's own resin growth. NOT water: {@code canBeReplaced()} is true for fluids, so accepting it would
     * let a party surface straight into an ocean column.
     */
    private static boolean isFree(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!state.getFluidState().isEmpty()) {
            return false;
        }
        return state.isAir()
            || state.canBeReplaced()
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS)
            || state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS);
    }

    /** The hive's front doors: vents dropped in the open by surface parties. Host hunts use only these. */
    public static List<BlockPos> findSurfaceVents(ServerLevel level, HiveLocation location) {
        return new ArrayList<>(location.ventManager().ventsOfKind(VentKind.SURFACE));
    }

    /** Every vent that opens onto the outside world - the surface doors plus the cave-mouth outposts. */
    public static List<BlockPos> findPartyVents(ServerLevel level, HiveLocation location) {
        // Every party door (VentKind.isPartyDoor), beachhead vents included: they were made as a door for attack
        // parties, but only surface and frontier vents were listed here, so they never served as one.
        return new ArrayList<>(location.ventManager().ventsOfKind(VentKind.SURFACE, VentKind.FRONTIER, VentKind.INVADER));
    }

    /** Vents a defender may safely emerge from. Never frontier: it would strand them in a cave. */
    public static List<BlockPos> findDefenderVents(ServerLevel level, HiveLocation location) {
        return new ArrayList<>(location.ventManager().ventsOfKind(VentKind.STRUCTURE, VentKind.SURFACE));
    }
}
