package com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger;

import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.DamageApplicator;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The front kick: a barrier breaker, not a fighting move. Knocks a 5x5 hole through a wall ahead, but only a real wall:
 * solid for at most {@value #MAX_WALL_DEPTH_IN_BLOCKS} blocks with open space behind it, so it never tunnels into
 * cliffs. The scan uses her cardinal facing, since a diagonal ray reads grid walls as thicker than they are. The stomp
 * lands at tick 6 of the 16-tick {@code attack.frontkick}.
 */
public final class HarbingerFrontKickAttack {

    /** How far ahead she will look for something to kick down. */
    private static final int WALL_SEARCH_DISTANCE_IN_BLOCKS = 3;

    /** Anything thicker than this is terrain, not a wall. */
    private static final int MAX_WALL_DEPTH_IN_BLOCKS = 4;

    /** How much clear space has to sit behind the wall before it counts as having a far side. */
    private static final int REQUIRED_OPEN_DEPTH_IN_BLOCKS = 2;

    /** A 5x5 breach (5 wide by 5 tall), punched through the full depth of the wall. */
    private static final int BREACH_HALF_WIDTH = 2;

    private static final int BREACH_HEIGHT = 5;

    /** Height she sights along when looking for the wall - chest level, not her feet. */
    private static final int SIGHT_HEIGHT_OFFSET = 1;

    private static final int COOLDOWN_IN_TICKS = 30 * 20;

    /** Contact frame: tick 6 of the clip. */
    private static final float DAMAGE_POINT_PERCENT = 6F / HarbingerAnimationRefs.FRONT_KICK_DURATION_TICKS;

    public static final AttackType ATTACK = AttackType.builder("harbinger_front_kick")
        .requiresAllLegs()
        .defaultDurationInTicks(HarbingerAnimationRefs.FRONT_KICK_DURATION_TICKS)
        .damageThresholdPercent(DAMAGE_POINT_PERCENT)
        .cooldownInTicks(COOLDOWN_IN_TICKS)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .activationCondition(HarbingerFrontKickAttack::hasBreakableBarrierAhead)
        .damageApplicator(DamageApplicator.NOOP)
        .executorFactory(Executor::new)
        .build();

    private HarbingerFrontKickAttack() {
        throw new UnsupportedOperationException();
    }

    /**
     * True when something directly ahead is a wall she may knock down. Runs from the GOAP sensor after the cooldown
     * gate, so the block reads are rare.
     */
    private static boolean hasBreakableBarrierAhead(Xenomorph xenomorph) {
        if (!xenomorph.level().getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return false;
        }

        return measureWallDepth(xenomorph) > 0;
    }

    /**
     * Depth of the wall in front of her in blocks, or 0 if what is ahead is not a wall: nothing there, something she
     * may not break, or terrain too thick to have a far side.
     */
    private static int measureWallDepth(Xenomorph xenomorph) {
        var level = xenomorph.level();
        var facing = Direction.fromYRot(xenomorph.getYRot());
        var sightPos = xenomorph.blockPosition().above(SIGHT_HEIGHT_OFFSET);

        var wallStart = 0;

        for (var distance = 1; distance <= WALL_SEARCH_DISTANCE_IN_BLOCKS; distance++) {
            if (isObstruction(level, sightPos.relative(facing, distance))) {
                wallStart = distance;
                break;
            }
        }

        if (wallStart == 0) {
            return 0;
        }

        var depth = 0;

        while (depth < MAX_WALL_DEPTH_IN_BLOCKS && isObstruction(level, sightPos.relative(facing, wallStart + depth))) {
            depth++;
        }

        // Still solid past the maximum depth: terrain, not a barricade.
        if (isObstruction(level, sightPos.relative(facing, wallStart + depth))) {
            return 0;
        }

        // The far side has to actually be somewhere worth breaking through to, at both stride and head height.
        for (var beyond = 0; beyond < REQUIRED_OPEN_DEPTH_IN_BLOCKS; beyond++) {
            var pos = sightPos.relative(facing, wallStart + depth + beyond);

            if (isObstruction(level, pos) || isObstruction(level, pos.above())) {
                return 0;
            }
        }

        // At least one block in the breach must be breakable. A wall with an unbreakable core is still kicked: the rest
        // breaks and the core stays, and the next measurement finds nothing breakable, so she never kicks it again.
        return canShatterAny(level, xenomorph, facing, wallStart, depth) ? depth : 0;
    }

    private static boolean canShatterAny(Level level, Xenomorph xenomorph, Direction facing, int wallStart, int depth) {
        var origin = xenomorph.blockPosition();

        for (var layer = 0; layer < depth; layer++) {
            for (var lateral = -BREACH_HALF_WIDTH; lateral <= BREACH_HALF_WIDTH; lateral++) {
                for (var height = 0; height < BREACH_HEIGHT; height++) {
                    var pos = breachPos(origin, facing, wallStart + layer, lateral, height);

                    if (canShatter(level, pos)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private static BlockPos breachPos(BlockPos origin, Direction facing, int distance, int lateral, int height) {
        return origin
            .relative(facing, distance)
            .relative(facing.getClockWise(), lateral)
            .above(height);
    }

    /** Anything that would stop her walking through - the thing a wall is made of. */
    private static boolean isObstruction(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);

        return !state.isAir() && !state.getCollisionShape(level, pos).isEmpty();
    }

    /**
     * Her own break rule, shorter than {@code XENOMORPH_IMMUNE}: negative hardness is unbreakable,
     * {@link AlienBlockTags#HARBINGER_UNBREAKABLE} covers the rest (a datapack edit), and block entities are always
     * skipped so walled-in storage survives.
     */
    private static boolean canShatter(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);

        if (state.isAir() || state.hasBlockEntity()) {
            return false;
        }

        if (state.getDestroySpeed(level, pos) < 0.0F) {
            return false;
        }

        return !state.is(AlienBlockTags.HARBINGER_UNBREAKABLE);
    }

    private static void breachWall(Xenomorph xenomorph) {
        if (!(xenomorph.level() instanceof ServerLevel level)) {
            return;
        }

        if (!level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return;
        }

        // Re-measured at the contact frame: she may have been shoved, or the wall changed, since the wind-up.
        var depth = measureWallDepth(xenomorph);

        if (depth <= 0) {
            return;
        }

        var facing = Direction.fromYRot(xenomorph.getYRot());
        var origin = xenomorph.blockPosition();
        var wallStart = 0;
        var sightPos = origin.above(SIGHT_HEIGHT_OFFSET);

        for (var distance = 1; distance <= WALL_SEARCH_DISTANCE_IN_BLOCKS; distance++) {
            if (isObstruction(level, sightPos.relative(facing, distance))) {
                wallStart = distance;
                break;
            }
        }

        if (wallStart == 0) {
            return;
        }

        BlockState shattered = null;

        for (var layer = 0; layer < depth; layer++) {
            for (var lateral = -BREACH_HALF_WIDTH; lateral <= BREACH_HALF_WIDTH; lateral++) {
                for (var height = 0; height < BREACH_HEIGHT; height++) {
                    var pos = breachPos(origin, facing, wallStart + layer, lateral, height);

                    if (!canShatter(level, pos)) {
                        continue;
                    }

                    if (shattered == null) {
                        shattered = level.getBlockState(pos);
                    }

                    // No drops: the point is the hole, not a floor full of items.
                    level.destroyBlock(pos, false, xenomorph);
                }
            }
        }

        playBreachEffects(level, xenomorph, facing, wallStart, shattered);
    }

    private static void playBreachEffects(
        ServerLevel level,
        Xenomorph xenomorph,
        Direction facing,
        int wallStart,
        BlockState shattered
    ) {
        var face = xenomorph.blockPosition().above(SIGHT_HEIGHT_OFFSET).relative(facing, wallStart).getCenter();

        level.playSound(null, face.x, face.y, face.z, SoundEvents.WARDEN_ATTACK_IMPACT, SoundSource.HOSTILE, 2.0F, 0.7F);

        if (shattered != null) {
            level.sendParticles(
                new BlockParticleOption(ParticleTypes.BLOCK, shattered),
                face.x,
                face.y,
                face.z,
                90,
                1.4,
                1.4,
                1.4,
                0.35
            );
        }
    }

    /** Counts ticks and punches the hole on the stomp frame. No damage stage - this attack fights masonry. */
    public static class Executor implements com.alien.common.gameplay.entity.living.alien.xenomorph.AttackExecutor {

        private static final int IMPACT_TICK = 6;

        private int elapsedTicks;

        private boolean kicked;

        @Override
        public int totalDurationInTicks(AttackType attack) {
            return HarbingerAnimationRefs.FRONT_KICK_DURATION_TICKS;
        }

        @Override
        public void onStart(
            Xenomorph entity,
            AttackType attack,
            net.minecraft.world.entity.@org.jetbrains.annotations.Nullable LivingEntity target
        ) {
            this.elapsedTicks = 0;
            this.kicked = false;
        }

        @Override
        public boolean onTick(Xenomorph entity, AttackType attack) {
            entity.getNavigation().stop();

            if (!kicked && elapsedTicks >= IMPACT_TICK) {
                breachWall(entity);
                kicked = true;
            }

            elapsedTicks++;

            return elapsedTicks < HarbingerAnimationRefs.FRONT_KICK_DURATION_TICKS;
        }
    }
}
