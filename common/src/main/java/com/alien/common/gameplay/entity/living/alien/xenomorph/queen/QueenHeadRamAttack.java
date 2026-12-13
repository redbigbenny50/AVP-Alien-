package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ScaledDamage;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/**
 * The queen's head ram: medium damage and knockback to everything in front of her, and it breaks a 5 wide, 5 tall, 3
 * deep hole in breakable walls. It ignores the aimed target and scans its own area, and the shove and the wall break
 * are independent, so she can open a wall even when nothing is hit.
 */
public final class QueenHeadRamAttack {

    /** The 5 wide x 5 tall x 3 deep area in front of her. */
    private static final int RAM_HALF_WIDTH = 2;

    private static final int RAM_HEIGHT = 5;

    private static final int RAM_DEPTH = 3;

    /** Medium damage, below her downward swipe; the shove matters more than the number. */
    private static final float RAM_DAMAGE_FRACTION = 0.65F;

    private static final double RAM_KNOCKBACK_STRENGTH = 1.15;

    /** Just enough lift to break ground friction: a shove, not a throw. */
    private static final double RAM_VERTICAL_BOOST = 0.34;

    private QueenHeadRamAttack() {}

    public static AttackType create(String id, int cooldownInTicks, int durationInTicks) {
        return AttackType.builder(id)
            .requiresHead()
            .defaultDurationInTicks(durationInTicks)
            .cooldownInTicks(cooldownInTicks)
            .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
            .damageApplicator((xenomorph, target) -> apply(xenomorph, target))
            .build();
    }

    private static void apply(Xenomorph xenomorph, @Nullable LivingEntity ignoredTarget) {
        xenomorph.swing(InteractionHand.MAIN_HAND);

        shoveEveryoneInFront(xenomorph);
        breachWall(xenomorph);
    }

    private static void shoveEveryoneInFront(Xenomorph xenomorph) {
        var facing = Direction.fromYRot(xenomorph.getYRot());
        var origin = xenomorph.blockPosition();

        // Box from one to three blocks out, inflated by RAM_HALF_WIDTH on both horizontal axes (so it also reaches
        // two blocks further along her facing each way).
        var near = origin.relative(facing);
        var far = origin.relative(facing, RAM_DEPTH);
        var box = new AABB(near).minmax(new AABB(far))
            .inflate(RAM_HALF_WIDTH, 0.0, RAM_HALF_WIDTH)
            .setMinY(origin.getY())
            .setMaxY(origin.getY() + RAM_HEIGHT);

        for (var victim : xenomorph.level().getEntitiesOfClass(LivingEntity.class, box)) {
            // Her own kind aren't shoved, or opening a wall would scatter her escort.
            // Nor anything else of the hive (eggs, facehuggers, captive and embryo-carrying hosts).
            if (
                victim == xenomorph
                    || xenomorph.isAlliedTo(victim)
                    || victim instanceof Xenomorph
                    || com.alien.common.util.AlienPredicates.isSparedBySweep(xenomorph, victim)
            ) {
                continue;
            }

            // No hit, no shove: blocked, immune or invulnerable targets aren't thrown.
            if (!ScaledDamage.hurtScaled(xenomorph, victim, RAM_DAMAGE_FRACTION)) {
                continue;
            }

            var dx = victim.getX() - xenomorph.getX();
            var dz = victim.getZ() - xenomorph.getZ();
            var length = Math.sqrt(dx * dx + dz * dz);

            if (length < 1.0E-4) {
                // Exactly overlapping: shove along her facing instead of dividing by zero.
                dx = facing.getStepX();
                dz = facing.getStepZ();
                length = 1.0;
            }

            // knockback() pushes opposite to the direction given, so negate the away-vector to throw outward.
            victim.knockback(RAM_KNOCKBACK_STRENGTH, -(dx / length), -(dz / length));

            // The lift obeys knockback resistance like the shove does; a fully resistant victim is not lifted.
            var lift = RAM_VERTICAL_BOOST * com.alien.common.gameplay.entity.living.alien.xenomorph.BackhandAttack.knockbackScale(victim);
            if (lift > 0.0) {
                var motion = victim.getDeltaMovement();
                victim.setDeltaMovement(motion.x, Math.max(motion.y, 0.0) + lift, motion.z);
            }
            victim.hurtMarked = true; // server-side shove; makes the client see the movement
        }
    }

    /**
     * Breaks the same 5x5x3 in front of her (mob griefing on). Uses the harbinger's blacklist
     * ({@code AlienBlockTags.HARBINGER_UNBREAKABLE}) so there is one list of what big xenos can't smash.
     */
    private static void breachWall(Xenomorph xenomorph) {
        if (!(xenomorph.level() instanceof ServerLevel level)) {
            return;
        }

        if (!level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return;
        }

        var facing = Direction.fromYRot(xenomorph.getYRot());
        var origin = xenomorph.blockPosition();

        for (var depth = 1; depth <= RAM_DEPTH; depth++) {
            for (var lateral = -RAM_HALF_WIDTH; lateral <= RAM_HALF_WIDTH; lateral++) {
                for (var height = 0; height < RAM_HEIGHT; height++) {
                    var pos = origin.relative(facing, depth)
                        .relative(facing.getClockWise(), lateral)
                        .above(height);

                    if (!canShatter(level, pos)) {
                        continue;
                    }

                    // No drops: the point is the hole, not a carpet of items.
                    level.destroyBlock(pos, false, xenomorph);
                }
            }
        }
    }

    private static boolean canShatter(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);

        if (state.isAir() || state.hasBlockEntity()) {
            return false;
        }

        // Negative destroy speed (bedrock and the like): never breakable.
        if (state.getDestroySpeed(level, pos) < 0.0F) {
            return false;
        }

        return !state.is(AlienBlockTags.HARBINGER_UNBREAKABLE);
    }
}
