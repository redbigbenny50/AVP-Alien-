package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.location_move;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.blib.api.common.goap.v1.action.ActionMasks;
import com.blib.api.common.goap.v1.action.BLibAction;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.condition.expression.Expressions;
import com.just.ai.goap.state.Blackboard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Digs a location-phase queen down to her anchor. First a wind-up ({@link #WINDUP_TICKS}) on the surface, solid and
 * attackable, telegraphing with particles; then a noclip descent, slow ({@link #DESCENT_SPEED}) through blocks so a
 * player can race her down and fast ({@link #AIR_DESCENT_SPEED}) through open air. Velocity-based; navigation is
 * stopped each tick and the action owns her yaw. Combat wins; the negative cost beats idle.
 */
public final class LocationMoveActions {

    /** Hold-in-place telegraph before descending (15s), so the player can react. */
    private static final int WINDUP_TICKS = 15 * 20;

    /** Blocks per tick during descent: deliberately slow (2 blocks/s) so a player can dig down to her. */
    private static final double DESCENT_SPEED = 0.1;

    /**
     * Faster descent (12 blocks/s) while the block ahead is open air, so she drops through gaps and caves instead of
     * hanging; back to dig speed in blocks. Stays noclip.
     */
    private static final double AIR_DESCENT_SPEED = 0.6;

    /** Close enough that the phase manager's arrival handling takes over; avoids jitter on the last fraction. */
    private static final double ARRIVAL_EPSILON = 0.3;

    /** Negative so the planner prefers digging over idle; shallower than combat costs so combat still wins. */
    private static final float COST = -1.0F;

    private static final int WINDUP_PARTICLE_COUNT = 10;

    private static final int DESCENT_PARTICLE_COUNT = 18;

    /** Ticks between dig crunches; the particles run every tick. */
    private static final int DIG_SOUND_INTERVAL_TICKS = 5;

    /** Walking speed for the flat-world walk to a legal founding chunk. */
    private static final double FLAT_WALK_SPEED = 1.0;

    private static final StateKey<Integer> KEY_WINDUP_REMAINING = StateKey.sensed("location_dig_windup_remaining");

    public static final Action<Xenomorph> DIG_TO_ANCHOR = BLibAction.<Xenomorph>builder("DigToLocationAnchorAction")
        .addMasks(ActionMasks.MOVE, ActionMasks.LOOK)
        .addPrecondition(GOAPSensors.HAS_ATTACK_TARGET.key(), Expressions.Boolean.isFalse())
        .addPrecondition(LocationMoveSensors.IS_LOCATING.key(), Expressions.Boolean.isTrue())
        .addPrecondition(LocationMoveSensors.IS_AT_ANCHOR.key(), Expressions.Boolean.isFalse())
        .addEffect(LocationMoveSensors.IS_AT_ANCHOR.key().asDerived(), true)
        .withCost(COST)
        .withPerformCallback(LocationMoveActions::performDig)
        .withFinishCallback(context -> {
            // Digging only lasts while this action runs: clear noclip/no-gravity the moment it stops.
            if (context.getActor() instanceof Queen queen) {
                queen.setDigging(false);
            }
            // Release the flat-world walk's pathing the same way the founding walk does.
            com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction.onFinish(context);
            context.getBlackboard(Blackboard.Scope.ACTION).clear();
        })
        .build();

    private static Action.Signal performDig(Action.Context<? extends Xenomorph> context) {
        var actor = context.getActor();
        var anchor = LocationMoveSensors.locationAnchorOrNull(actor);

        // No longer locating (left LOCATION, became established, behaviour disabled): let GOAP replan.
        if (anchor == null) {
            return Action.Signal.ABORT;
        }

        // anchor != null guarantees a LOCATION-phase queen; defensive cast.
        if (!(actor instanceof Queen queen)) {
            return Action.Signal.ABORT;
        }

        // Flat worlds never dig: the anchor there is on the surface, so she walks to it with ordinary pathing.
        if (
            actor.level() instanceof ServerLevel flatLevel
                && com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.isFlatWorld(flatLevel)
        ) {
            queen.setDigging(false);
            var walkTarget = Vec3.atBottomCenterOf(anchor);
            var walked = com.blib.api.common.goap.v1.action.impl.NeoMoveToPosAction.perform(context, walkTarget, FLAT_WALK_SPEED);
            return switch (walked) {
                case FINISHED, MOVING -> Action.Signal.CONTINUE;
                default -> Action.Signal.ABORT; // No path right now: GOAP replans and she tries again.
            };
        }

        // Stop vanilla pathing so the move control can't fight or spin us.
        actor.getNavigation().stop();

        var blackboard = context.getBlackboard(Blackboard.Scope.ACTION);
        var windupRemaining = blackboard.getOrDefault(KEY_WINDUP_REMAINING, WINDUP_TICKS);

        // Wind-up: hold on the surface, telegraph, stay solid and interruptible.
        if (windupRemaining > 0) {
            blackboard.set(KEY_WINDUP_REMAINING, windupRemaining - 1);
            queen.setDigging(false);
            actor.setDeltaMovement(Vec3.ZERO);
            spawnDigParticles(actor, WINDUP_PARTICLE_COUNT);
            return Action.Signal.CONTINUE;
        }

        // Descent: noclip and sink toward the anchor.
        queen.setDigging(true);

        var target = new Vec3(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5);
        var current = actor.position();
        var delta = target.subtract(current);
        var distance = delta.length();

        // Effectively arrived: hold still. IS_AT_ANCHOR flips next tick and the phase manager takes over.
        if (distance <= ARRIVAL_EPSILON) {
            actor.setDeltaMovement(Vec3.ZERO);
            return Action.Signal.CONTINUE;
        }

        // Air means drop: when unsupported and above her floor, she drops straight down at air speed (still noclip, no
        // gravity) instead of gliding along the diagonal, then resumes it from where she lands. At floor level she can
        // still cross a gap level.
        var feet = BlockPos.containing(current.x, current.y, current.z);
        var floorGuardY = anchor.getY();
        if (
            current.y > floorGuardY + ARRIVAL_EPSILON
                && actor.level().getBlockState(feet).isAir()
                && actor.level().getBlockState(feet.below()).isAir()
        ) {
            var dropStep = Math.min(AIR_DESCENT_SPEED, current.y - floorGuardY);
            actor.setDeltaMovement(0.0, -dropStep, 0.0);
            spawnDigParticles(actor, DESCENT_PARTICLE_COUNT);
            return Action.Signal.CONTINUE;
        }

        // Stop at undiggable terrain one step ahead (xenomorph-immune, unbreakable or a block entity). Her hive's own
        // webs and vents don't stop her: she clips past them.
        var direction = delta.scale(1.0 / distance);
        var lead = BlockPos.containing(
            current.x + direction.x,
            current.y + direction.y,
            current.z + direction.z
        );
        if (!QueenLifecyclePhaseManager.canClipThrough(actor.level(), lead)) {
            actor.setDeltaMovement(Vec3.ZERO);
            queen.getLifecyclePhaseManager().onDigBlocked(lead);
            return Action.Signal.CONTINUE;
        }

        // noPhysics is on, so move() applies this delta straight through blocks: fast through air, slow through blocks.
        var descentSpeed = actor.level().getBlockState(lead).isAir() ? AIR_DESCENT_SPEED : DESCENT_SPEED;
        var velocity = delta.scale(Math.min(descentSpeed, distance) / distance);

        // Void guard: never clip below the anchor Y (gaps in the bedrock layer pass canClipThrough), so cap the step
        // there.
        var floorY = anchor.getY();
        if (current.y + velocity.y < floorY) {
            actor.setDeltaMovement(0.0, floorY - current.y, 0.0);
            actor.setPos(actor.getX(), Math.max(actor.getY(), floorY), actor.getZ());
            spawnDigParticles(actor, DESCENT_PARTICLE_COUNT);
            return Action.Signal.CONTINUE;
        }

        actor.setDeltaMovement(velocity);
        faceHorizontal(actor, delta);
        spawnDigParticles(actor, DESCENT_PARTICLE_COUNT);

        return Action.Signal.CONTINUE;
    }

    /** Owns yaw so nothing else spins her; only turns on meaningful horizontal travel. */
    private static void faceHorizontal(Xenomorph actor, Vec3 delta) {
        var horizontal = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        if (horizontal < 1.0E-3) {
            return;
        }
        var yaw = (float) (Mth.atan2(delta.z, delta.x) * (180.0 / Math.PI)) - 90.0F;
        actor.setYRot(yaw);
        actor.yBodyRot = yaw;
        actor.yHeadRot = yaw;
    }

    private static void spawnDigParticles(Xenomorph actor, int count) {
        if (!(actor.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        // Sample the block she is inside (descent) or standing on (wind-up on the surface).
        var state = serverLevel.getBlockState(actor.blockPosition());
        if (state.isAir()) {
            state = serverLevel.getBlockState(actor.blockPosition().below());
        }
        if (state.isAir()) {
            return;
        }

        // The sampled block's own break sound, throttled since this runs every tick.
        if (actor.tickCount % DIG_SOUND_INTERVAL_TICKS == 0) {
            var breakSound = state.getSoundType().getBreakSound();
            var pitch = 0.7F + actor.getRandom().nextFloat() * 0.3F;
            serverLevel.playSound(
                null,
                actor.getX(),
                actor.getY(),
                actor.getZ(),
                breakSound,
                SoundSource.BLOCKS,
                0.6F,
                pitch
            );
        }

        var particle = new BlockParticleOption(ParticleTypes.BLOCK, state);
        var width = actor.getBbWidth();
        var height = actor.getBbHeight();

        // Body cloud.
        serverLevel.sendParticles(
            particle,
            actor.getX(),
            actor.getY() + height * 0.5,
            actor.getZ(),
            count,
            width * 0.6,
            height * 0.45,
            width * 0.6,
            0.02
        );

        // Heavier burst at her feet, where the displacement reads as digging.
        serverLevel.sendParticles(
            particle,
            actor.getX(),
            actor.getY() + 0.1,
            actor.getZ(),
            Math.max(4, count / 2),
            width * 0.7,
            0.1,
            width * 0.7,
            0.06
        );
    }

    private LocationMoveActions() {
        throw new UnsupportedOperationException();
    }
}
