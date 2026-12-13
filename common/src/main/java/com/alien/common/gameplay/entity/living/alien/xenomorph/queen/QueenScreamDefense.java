package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian.Praetorian;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.init.AlienSoundEvents;
import com.blib.api.common.data_sync.v1.DataAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;

/**
 * The queen's defensive scream: fires at 75% and 25% health, stuns attackers for its duration and summons praetorians
 * about 12 blocks from the players (split between them), with a 180-second cooldown.
 * <p>
 * Not an AttackType: it triggers off health with no target or reach. Per-threshold latches stop one threshold re-firing
 * while she stays below it; the cooldown stops a heal, re-wound, scream loop and back-to-back screams.
 */
public final class QueenScreamDefense {

    /**
     * What a screaming royal provides. The empress screams too (summoning five) but extends {@code Xenomorph}, not
     * {@code Queen}, so both share the behaviour through this.
     */
    public interface ScreamingRoyal {

        DataAccessor<Integer> screamCooldownTicks();

        DataAccessor<Boolean> screamedAtFirstThreshold();

        DataAccessor<Boolean> screamedAtSecondThreshold();

        /** The queen calls three, the empress five. */
        int praetoriansSummoned();
    }

    /** Lost a quarter of her health, then down to a quarter. */
    private static final float FIRST_THRESHOLD = 0.75F;

    private static final float SECOND_THRESHOLD = 0.25F;

    public static final int SCREAM_COOLDOWN_TICKS = 180 * 20;

    /**
     * How long the scream holds (the stun and the pose): the length of scream.ogg, 49 ticks. If the audio is re-cut,
     * re-stretch special.attack.scream in queen.animation.json and empress.animation.json and update this.
     */
    public static final int SCREAM_DURATION_TICKS = 49;

    /** Praetorians spawn about this far from the player. */
    private static final int SUMMON_DISTANCE = 12;

    /** How far out she looks for who to stun and who to answer. */
    private static final double SCREAM_RADIUS = 32.0;

    /** Louder than the chat-message use of the same sound. */
    private static final float SCREAM_VOLUME = 3.0F;

    private QueenScreamDefense() {}

    /**
     * Runs the scream thresholds for this tick.
     *
     * @return true if she screamed this tick, so the caller can drive the animation
     */
    public static <T extends Xenomorph & ScreamingRoyal> boolean tick(T queen) {
        if (!(queen.level() instanceof ServerLevel level) || !queen.isAlive()) {
            return false;
        }

        var cooldown = queen.screamCooldownTicks().get();

        if (cooldown > 0) {
            queen.screamCooldownTicks().set(cooldown - 1);
        }

        var fraction = queen.getHealth() / queen.getMaxHealth();

        // Latches clear on the way back up, so a healed queen can scream at that threshold again.
        if (fraction > FIRST_THRESHOLD) {
            queen.screamedAtFirstThreshold().set(false);
        }

        if (fraction > SECOND_THRESHOLD) {
            queen.screamedAtSecondThreshold().set(false);
        }

        // Never from the floor: while she is down her health rides the recovery bar under both thresholds, and a
        // scream would stun the players finishing or chaining her and call praetorians onto them. The cooldown and the
        // latches above still run, so a royal back on her feet screams by the normal rules.
        if (
            queen instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal royal
                && royal.isIncapacitated()
        ) {
            return false;
        }

        if (queen.screamCooldownTicks().get() > 0) {
            return false;
        }

        if (fraction <= SECOND_THRESHOLD && !queen.screamedAtSecondThreshold().get()) {
            queen.screamedAtSecondThreshold().set(true);
            // Set the first latch too: crossing both in one hit must not queue a second scream.
            queen.screamedAtFirstThreshold().set(true);
            scream(level, queen);
            return true;
        }

        if (fraction <= FIRST_THRESHOLD && !queen.screamedAtFirstThreshold().get()) {
            queen.screamedAtFirstThreshold().set(true);
            scream(level, queen);
            return true;
        }

        return false;
    }

    private static <T extends Xenomorph & ScreamingRoyal> void scream(ServerLevel level, T queen) {
        queen.screamCooldownTicks().set(SCREAM_COOLDOWN_TICKS);

        level.playSound(
            null,
            queen.getX(),
            queen.getY(),
            queen.getZ(),
            AlienSoundEvents.ENTITY_QUEEN_SCREAM.get(),
            SoundSource.HOSTILE,
            SCREAM_VOLUME,
            1.0F
        );

        var players = stunEveryoneAgainstHer(level, queen);
        summonDefenders(level, queen, players);
    }

    /**
     * Stuns everything hostile to her within earshot and reports the players among them.
     *
     * @return the players stunned, which is also the list the summon splits across
     */
    private static <T extends Xenomorph & ScreamingRoyal> List<Player> stunEveryoneAgainstHer(ServerLevel level, T queen) {
        var players = new ArrayList<Player>();
        var box = new AABB(queen.blockPosition()).inflate(SCREAM_RADIUS);

        for (var victim : level.getEntitiesOfClass(LivingEntity.class, box)) {
            // Her own kind are never stunned, including the praetorians she just summoned.
            if (victim instanceof Alien) {
                continue;
            }

            if (victim instanceof Player player) {
                if (player.isCreative() || player.isSpectator()) {
                    continue;
                }

                players.add(player);
            } else if (!isAttackingHer(victim, queen)) {
                // Only attackers are stunned; a passing cow isn't one.
                continue;
            }

            victim.addEffect(
                new MobEffectInstance(AlienMobEffects.getStunnedHolder(), SCREAM_DURATION_TICKS, 0, false, false, true)
            );
        }

        return players;
    }

    private static boolean isAttackingHer(LivingEntity victim, Xenomorph queen) {
        if (victim.getLastHurtMob() == queen) {
            return true;
        }

        return victim instanceof Mob mob && mob.getTarget() == queen;
    }

    /**
     * Summons her praetorians near the players (round-robin), not near her, to cut off their retreat. With no players
     * present they spawn around her.
     */
    private static <T extends Xenomorph & ScreamingRoyal> void summonDefenders(ServerLevel level, T queen, List<Player> players) {
        var praetorianType = Praetorian.getType(queen.getVariant());

        if (praetorianType == null) {
            return;
        }

        for (var index = 0; index < queen.praetoriansSummoned(); index++) {
            // Round-robin across players, so 3 among 2 gives 2/1.
            var anchor = players.isEmpty() ? queen : players.get(index % players.size());
            var spawnPos = findSpawnNear(level, anchor.blockPosition(), queen);

            if (spawnPos == null) {
                continue;
            }

            var praetorian = praetorianType.create(level);

            if (praetorian == null) {
                continue;
            }

            praetorian.moveTo(spawnPos.getX() + 0.5, spawnPos.getY(), spawnPos.getZ() + 0.5, queen.getYRot(), 0.0F);

            if (praetorian instanceof Mob mob) {
                mob.finalizeSpawn(level, level.getCurrentDifficultyAt(spawnPos), MobSpawnType.MOB_SUMMONED, null);

                if (anchor != queen) {
                    mob.setTarget(anchor);
                }
            }

            level.addFreshEntity(praetorian);
        }
    }

    /**
     * A standable spot roughly {@link #SUMMON_DISTANCE} out from the anchor: a random bearing, then a vertical search
     * so they don't stack or land in walls.
     */
    private static BlockPos findSpawnNear(ServerLevel level, BlockPos anchor, Xenomorph queen) {
        var random = queen.getRandom();

        for (var attempt = 0; attempt < 12; attempt++) {
            var angle = random.nextDouble() * Math.PI * 2.0;
            var x = anchor.getX() + (int) Math.round(Math.cos(angle) * SUMMON_DISTANCE);
            var z = anchor.getZ() + (int) Math.round(Math.sin(angle) * SUMMON_DISTANCE);

            for (var dy = 4; dy >= -8; dy--) {
                var candidate = new BlockPos(x, anchor.getY() + dy, z);

                if (
                    level.getBlockState(candidate.below()).isSolid()
                        && level.getBlockState(candidate).isAir()
                        && level.getBlockState(candidate.above()).isAir()
                        && level.getBlockState(candidate.above(2)).isAir()
                ) {
                    return candidate;
                }
            }
        }

        return null;
    }
}
