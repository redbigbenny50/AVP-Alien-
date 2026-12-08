package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.action;

import com.alien.common.gameplay.entity.living.alien.EggCarrier;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.vent.HiveVents;
import com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.state.Blackboard;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

public class PickUpEggAction {

    private static final double PICKUP_RANGE_SQUARED = 2.0 * 2.0;

    // Vent duct leg (mirrors the drop-off leg): a worker fetching a far-away egg ducts most of the way through an
    // interior vent instead of walking.
    private static final StateKey<Boolean> KEY_VENT_PLANNED = StateKey.sensed("egg_pickup_vent_planned");

    private static final StateKey<BlockPos> KEY_VENT_ENTRY = StateKey.sensed("egg_pickup_vent_entry");

    private static final StateKey<BlockPos> KEY_VENT_EXIT = StateKey.sensed("egg_pickup_vent_exit");

    private static final double VENT_REACH_SQUARED = 2.5 * 2.5; // close enough to slip into a vent

    private static final double VENT_WORTHWHILE_DIST_SQUARED = 32.0 * 32.0; // shorter fetches just walk

    private static final int VENT_SEARCH_RADIUS_CHUNKS = 1;

    public static Action.Signal perform(Action.Context<? extends Xenomorph> context) {
        var xenomorph = context.getActor();

        if (!(xenomorph instanceof EggCarrier eggCarrier)) {
            return Action.Signal.ABORT;
        }

        var targetOvomorph = eggCarrier.getEggPickupManager().getTargetOvomorphOrNull();

        if (targetOvomorph == null || !targetOvomorph.wantsPickup || targetOvomorph.isPassenger()) {
            eggCarrier.getEggPickupManager().setTargetOvomorph(null);
            return Action.Signal.ABORT;
        }
        // One egg per hauler: xenomorphs allow several passengers (for host carrying), so nothing else stops a second
        // egg being mounted. Already loaded: this plan is done and drop-off takes over.
        if (isCarryingAnEgg(xenomorph)) {
            eggCarrier.getEggPickupManager().setTargetOvomorph(null);
            return Action.Signal.ABORT;
        }

        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);

        // Plan the duct leg once per fetch.
        if (!blackboard.getOrDefault(KEY_VENT_PLANNED, false)) {
            blackboard.set(KEY_VENT_PLANNED, true);
            planVentLeg(xenomorph, targetOvomorph.blockPosition(), blackboard);
        }

        // Duct leg: walk beside the entry vent, duct to the exit vent near the egg, then walk. Any pathing trouble
        // abandons the duct and walks the whole way.
        var ventEntry = blackboard.getOrDefault(KEY_VENT_ENTRY, (BlockPos) null);
        if (ventEntry != null) {
            // Approach a standable spot beside the vent, not the vent block: vents sit in walls, often 2-3 up.
            var ventApproach = HiveVents.emergencePosNear(xenomorph.level(), ventEntry);
            var ventTarget = ventApproach != null ? Vec3.atBottomCenterOf(ventApproach) : Vec3.atCenterOf(ventEntry);
            var ventResult = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
                "path/PickUpEggAction",
                () -> NeoMoveToPosAction.perform(context, ventTarget, 0.5)
            );
            if (xenomorph.distanceToSqr(ventTarget) <= VENT_REACH_SQUARED) {
                var ventExit = blackboard.getOrDefault(KEY_VENT_EXIT, (BlockPos) null);
                blackboard.set(KEY_VENT_ENTRY, (BlockPos) null);
                blackboard.set(KEY_VENT_EXIT, (BlockPos) null);
                NeoMoveToPosAction.onFinish(context);
                if (ventExit != null) {
                    HiveVents.ductTravel(xenomorph, ventEntry, ventExit);
                }
                return Action.Signal.CONTINUE;
            }
            switch (ventResult) {
                case MOVING -> {
                    return Action.Signal.CONTINUE;
                }
                default -> {
                    blackboard.set(KEY_VENT_ENTRY, (BlockPos) null);
                    blackboard.set(KEY_VENT_EXIT, (BlockPos) null);
                    NeoMoveToPosAction.onFinish(context);
                }
            }
        }

        // targetOvomorph is reassigned above, so copy it for the lambda.
        var targetOvomorphFinal = targetOvomorph;
        var result = com.alien.common.gameplay.hive.diag.DiagProfiler.timed(
            "path/PickUpEggAction",
            () -> NeoMoveToPosAction.perform(context, targetOvomorphFinal.position(), 0.5)
        );

        var arrived = xenomorph.distanceToSqr(targetOvomorph) <= PICKUP_RANGE_SQUARED;

        return switch (result) {
            case MOVING -> {
                if (arrived && !isCarryingAnEgg(xenomorph)) {
                    targetOvomorph.startRiding(xenomorph);
                    // Egg duty: a loaded carrier must not vanilla-despawn mid-haul (the egg would drop).
                    xenomorph.setPersistenceRequired();
                    eggCarrier.getEggPickupManager().setTargetOvomorph(null);
                }
                yield Action.Signal.CONTINUE;
            }
            case FINISHED -> {
                if (arrived && !isCarryingAnEgg(xenomorph)) {
                    targetOvomorph.startRiding(xenomorph);
                    // Egg duty: a loaded carrier must not vanilla-despawn mid-haul (the egg would drop).
                    xenomorph.setPersistenceRequired();
                    eggCarrier.getEggPickupManager().setTargetOvomorph(null);
                    yield Action.Signal.CONTINUE;
                }
                // Finished navigating but still short of the egg: remember it as unreachable and abort so the planner
                // re-plans.
                eggCarrier.getEggPickupManager().noteUnreachable(targetOvomorph);
                yield Action.Signal.ABORT;
            }
            case NO_PATH -> {
                eggCarrier.getEggPickupManager().noteUnreachable(targetOvomorph);
                yield Action.Signal.ABORT;
            }
            default -> Action.Signal.ABORT;
        };
    }

    /**
     * Plans an interior entry/exit vent pair when the egg is far enough away; delegates to HiveVents.planInteriorLeg.
     */
    private static void planVentLeg(Xenomorph xenomorph, BlockPos egg, Blackboard blackboard) {
        HiveVents.planInteriorLeg(xenomorph, egg, false).ifPresent(leg -> {
            blackboard.set(KEY_VENT_ENTRY, leg.entry());
            blackboard.set(KEY_VENT_EXIT, leg.exit());
        });
    }

    public static void onFinish(Action.Context<? extends Xenomorph> context) {
        if (context.getActor() instanceof EggCarrier eggCarrier) {
            eggCarrier.getEggPickupManager().setTargetOvomorph(null);
        }

        NeoMoveToPosAction.onFinish(context);
    }

    private PickUpEggAction() {
        throw new UnsupportedOperationException();
    }

    /** True when any passenger is an ovomorph (the hauler's hands are full). */
    private static boolean isCarryingAnEgg(Xenomorph xenomorph) {
        for (var passenger : xenomorph.getPassengers()) {
            if (passenger instanceof com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph) {
                return true;
            }
        }
        return false;
    }
}
