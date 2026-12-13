package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.vent.action;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.xenomorph.VentBuilder;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.vent.VentKind;
import com.alien.common.gameplay.hive.vent.VentPlacement;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.state.Blackboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Places a frontier vent: the hive's outpost at a cave mouth or opening beyond its structure. The vent goes in an open
 * cell resting against a solid face (floor, wall or ceiling), webbed on every air side, with resin creeping over the
 * rock around it; nothing is dug. See {@link VentPlacement}. Structure vents come with the templates and surface vents
 * from surface parties.
 */
public class CreateVentAction {

    /** How far a builder will look for somewhere to put a vent. */
    private static final int SEARCH_RADIUS = 5;

    /** Path searches one vent attempt may spend, nearest candidate first. */
    private static final int VENT_PATH_PROBES = 4;

    /**
     * Openness test: a frontier vent belongs at a cave mouth, not a crevice, so at least this many of the cell's 26
     * neighbours must be open.
     */
    private static final int MIN_OPEN_NEIGHBOURS = 9;

    private static final StateKey<BlockPos> KEY_VENT_SPOT = StateKey.sensed("vent_spot");

    private static final StateKey<Boolean> KEY_HAS_PLACED = StateKey.sensed("vent_has_placed");

    /**
     * The last spot found per xeno, kept a few seconds. A success used to be thrown away: the sensor re-ran the whole
     * 11x11x11 scan and its path searches every time the planner asked, and the action then ran it once more.
     */
    private record FoundSpot(
        BlockPos spot,
        BlockPos from,
        int tick
    ) {}

    private static final java.util.Map<Xenomorph, FoundSpot> FOUND = new java.util.WeakHashMap<>();

    /** How long a found spot is trusted, as long as the xeno has not wandered off from where it looked. */
    private static final int FOUND_SPOT_TICKS = 100;

    private static @Nullable BlockPos rememberedSpot(Xenomorph xenomorph) {
        var found = FOUND.get(xenomorph);

        if (
            found == null
                || xenomorph.tickCount - found.tick() > FOUND_SPOT_TICKS
                || xenomorph.tickCount < found.tick()
                || found.from().distSqr(xenomorph.blockPosition()) > 4
                || !xenomorph.level().isEmptyBlock(found.spot())
        ) {
            FOUND.remove(xenomorph);
            return null;
        }

        return found.spot();
    }

    private static @Nullable BlockPos findOrRememberVentSpot(Xenomorph xenomorph) {
        var remembered = rememberedSpot(xenomorph);

        if (remembered != null) {
            return remembered;
        }

        var spot = findVentSpot(xenomorph);

        if (spot != null) {
            FOUND.put(xenomorph, new FoundSpot(spot.immutable(), xenomorph.blockPosition(), xenomorph.tickCount));
        }

        return spot;
    }

    public static boolean hasVentTarget(Xenomorph xenomorph) {
        return findOrRememberVentSpot(xenomorph) != null;
    }

    public static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();
        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);

        if (blackboard.getOrDefault(KEY_HAS_PLACED, false)) {
            return Action.Signal.CONTINUE;
        }

        var ventSpot = blackboard.getOrDefault(KEY_VENT_SPOT, (BlockPos) null);
        if (ventSpot == null) {
            ventSpot = findOrRememberVentSpot(xenomorph);
            FOUND.remove(xenomorph); // taken: a later attempt looks afresh
            if (ventSpot == null) {
                recordVentTargetSearchFailure(xenomorph);
                return Action.Signal.ABORT;
            }
            blackboard.set(KEY_VENT_SPOT, ventSpot);
        }

        // Walk to the vent cell itself; it is open ground. ventSpot is reassigned above, so it can't go into a lambda
        // directly.
        var ventSpotFinal = ventSpot;
        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/CreateVentAction",
            () -> NeoMoveToPosAction.perform(context, Vec3.atBottomCenterOf(ventSpotFinal), 0.5)
        );

        return switch (result) {
            case FINISHED -> {
                placeVent(xenomorph, ventSpot);

                if (xenomorph instanceof VentBuilder ventBuilder) {
                    ventBuilder.getVentData().setLastVentCreationTick(xenomorph.tickCount);
                    ventBuilder.getVentData().clearVentTargetSearchFailure();
                }

                blackboard.set(KEY_HAS_PLACED, true);
                yield Action.Signal.CONTINUE;
            }
            case MOVING -> Action.Signal.CONTINUE;
            default -> {
                recordVentTargetSearchFailure(xenomorph);
                yield Action.Signal.ABORT;
            }
        };
    }

    public static void onFinish(Action.Context<? extends Xenomorph> context) {
        NeoMoveToPosAction.onFinish(context);
    }

    private static void placeVent(Xenomorph xenomorph, BlockPos ventSpot) {
        // Resolve the owning hive from the builder's chunk, not the vent spot: a frontier vent often sits in an
        // unclaimed
        // chunk, which would leave it unowned and unregistered (and unable to launch parties). Builders only build
        // inside
        // their own claim (VentSensors), so their chunk resolves.
        var location = HiveLocationRegistry.INSTANCE.getByChunk(
            xenomorph.level().dimension(),
            xenomorph.chunkPosition()
        );
        if (location == null) {
            // Builder somehow not in claimed territory this tick - fall back to the vent spot rather than skip.
            location = HiveLocationRegistry.INSTANCE.getByChunk(
                xenomorph.level().dimension(),
                new net.minecraft.world.level.ChunkPos(ventSpot)
            );
        }
        // Classify by where the vent actually sits, in every dimension (classifyUntagged): STRUCTURE inside the hive's
        // footprint, SURFACE if isNearSurface, FRONTIER otherwise. Hardcoding FRONTIER hid real surface vents from the
        // party
        // system, and classification is write-once and persisted.
        var kind = VentKind.FRONTIER;
        if (location != null) {
            kind = com.alien.common.gameplay.hive.vent.HiveVents.classifyUntagged(
                xenomorph.level(),
                location,
                ventSpot,
                HiveLocationRegistry.INSTANCE.config().surfacePartySurfaceBandBlocks()
            );
        }
        VentPlacement.place(
            xenomorph.level(),
            ventSpot,
            // The vent belongs to the HIVE, so it is stamped in the hive's strain, not the digger's.
            AlienVariantTypes.getForBuild(xenomorph, location),
            kind,
            location
        );
    }

    /**
     * A hallway is not a cave mouth. Corridor cells pass every other filter in {@link #findVentSpot} (open, on a resin
     * face, enough open neighbours along the corridor), so drones littered hallways with webbed vents. Uses the same
     * structure-chunk + slab test as {@code HiveVents.classifyUntagged}; the slab check keeps cave mouths just above or
     * below the hive legal.
     */
    private static boolean isInsideBuiltStructure(Xenomorph xenomorph, BlockPos pos) {
        var location = HiveLocationRegistry.INSTANCE.getByChunk(
            xenomorph.level().dimension(),
            new net.minecraft.world.level.ChunkPos(pos)
        );

        return location != null
            && location.structurePieceByChunk().containsKey(new net.minecraft.world.level.ChunkPos(pos))
            && location.withinSlab(pos.getY());
    }

    /** True outside build-free; inside it, the spot must satisfy {@code BuildFreeVents.allows}. */
    private static boolean buildFreeSpacingAllows(Xenomorph xenomorph, BlockPos pos) {
        var location = HiveLocationRegistry.INSTANCE.getByChunk(
            xenomorph.level().dimension(),
            new net.minecraft.world.level.ChunkPos(pos)
        );
        if (location == null || !com.alien.common.gameplay.hive.vent.BuildFreeVents.applies(location)) {
            return true;
        }
        return com.alien.common.gameplay.hive.vent.BuildFreeVents.allows(location, pos);
    }

    /**
     * An open cell that rests against a solid face, sits in real open space, is reachable, and is not right on top of a
     * vent the hive already has.
     */
    private static @Nullable BlockPos findVentSpot(Xenomorph xenomorph) {
        var level = xenomorph.level();
        var origin = xenomorph.blockPosition();

        BlockPos best = null;
        var viable = new java.util.ArrayList<BlockPos>();

        for (
            var candidate : BlockPos.betweenClosed(
                origin.offset(-SEARCH_RADIUS, -SEARCH_RADIUS, -SEARCH_RADIUS),
                origin.offset(SEARCH_RADIUS, SEARCH_RADIUS, SEARCH_RADIUS)
            )
        ) {
            var pos = candidate.immutable();

            if (!VentPlacement.isOpen(level, pos)) {
                continue; // the vent sits ON a surface, not inside it
            }
            if (!VentPlacement.restsOnSolidFace(level, pos)) {
                continue; // nothing to mount it against
            }
            if (!isOpening(level, pos)) {
                continue; // a crevice, not a cave mouth
            }
            if (hasVentNearby(xenomorph, pos)) {
                continue; // the hive already has a mouth here
            }
            if (isInsideBuiltStructure(xenomorph, pos)) {
                continue; // a corridor is not a cave mouth - see below
            }
            if (!buildFreeSpacingAllows(xenomorph, pos)) {
                continue; // build-free's per-storey / chunk-gap / per-hive rule, see BuildFreeVents
            }

            viable.add(pos.immutable());
        }

        // Nearest first, at most VENT_PATH_PROBES path searches: the first reachable candidate is the nearest.
        viable.sort(java.util.Comparator.comparingDouble(candidate -> candidate.distSqr(origin)));
        for (var i = 0; i < Math.min(viable.size(), VENT_PATH_PROBES); i++) {
            var path = xenomorph.getNavigation().createPath(viable.get(i), 1);
            if (path != null && path.canReach()) {
                return viable.get(i);
            }
        }

        return best;
    }

    /** Real open space around the cell - a cave mouth or an opening, rather than a crack in the rock. */
    private static boolean isOpening(Level level, BlockPos pos) {
        var open = 0;
        for (var dx = -1; dx <= 1; dx++) {
            for (var dy = -1; dy <= 1; dy++) {
                for (var dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    if (VentPlacement.isOpen(level, pos.offset(dx, dy, dz))) {
                        open++;
                    }
                }
            }
        }
        return open >= MIN_OPEN_NEIGHBOURS;
    }

    /**
     * Whether a vent already sits near this spot. placeVent registers a vent with the builder's hive even when the spot
     * is in an unclaimed chunk, so both the builder's hive and the spot's own hive are asked; asking only the spot's
     * chunk let builders stack frontier vents side by side just outside the claim edge.
     */
    private static boolean hasVentNearby(Xenomorph xenomorph, BlockPos pos) {
        var dimension = xenomorph.level().dimension();
        var builderLocation = HiveLocationRegistry.INSTANCE.getByChunk(dimension, xenomorph.chunkPosition());
        if (builderLocation != null && !builderLocation.ventManager().getVentsWithinSection(pos).isEmpty()) {
            return true;
        }
        var spotLocation = HiveLocationRegistry.INSTANCE.getByChunk(dimension, new ChunkPos(pos));
        return spotLocation != null
            && spotLocation != builderLocation
            && !spotLocation.ventManager().getVentsWithinSection(pos).isEmpty();
    }

    private static void recordVentTargetSearchFailure(Xenomorph xenomorph) {
        if (xenomorph instanceof VentBuilder ventBuilder) {
            ventBuilder.getVentData().recordVentTargetSearchFailure(xenomorph.tickCount);
        }
    }

    private CreateVentAction() {
        throw new UnsupportedOperationException();
    }
}
