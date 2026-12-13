package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.Facehugger;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Molt feeding and spent-remains cleanup. A molting chestburster or adolescent next to a spent egg (hatched) or spent
 * facehugger (already implanted) eats it and completes one molt phase. Remains nothing eats despawn after
 * {@link #REMAINS_LIFETIME_TICKS}, so host chambers never fill with corpses. Live eggs and fertile huggers are never
 * eaten.
 */
public final class MoltFeeding {

    private MoltFeeding() {}

    /** Spent remains left uneaten disappear after one Minecraft day. */
    public static final int REMAINS_LIFETIME_TICKS = 24000;

    /** How close a young alien must be to eat a spent remain. */
    private static final double FEED_RADIUS = 2.0;

    /** How often feeding and remains age are checked, in ticks. */
    private static final int FEED_CHECK_INTERVAL_TICKS = 20;

    /** Game time each remain was first seen spent. Not saved: a reload restarts the cleanup clock. */
    private static final Map<Entity, Long> SPENT_SINCE = new WeakHashMap<>();

    /** Called from a chestburster's or adolescent's tick: eats one reachable spent remain and advances a molt phase. */
    public static void tickFeeding(Alien alien) {
        if (alien.level().isClientSide || alien.tickCount % FEED_CHECK_INTERVAL_TICKS != 0) {
            return;
        }
        if (alien.getMoltingManager().hasReachedTargetScale()) {
            return; // fully grown
        }
        var meal = findSpentRemain(alien);
        if (meal == null) {
            return;
        }
        if (!alien.getMoltingManager().advancePhase()) {
            return;
        }

        // Eating also advances growth toward the next form (feedOnMeal), separate from the molt phase above.
        // Only Xenomorphs have that growth manager; chestbursters and adolescents are Xenomorphs, so they get it too.
        if (alien instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xenomorph) {
            xenomorph.getGrowthManager().feedOnMeal();
        }

        consume(alien, meal);
    }

    /**
     * Called from a spent egg's or hugger's tick: removes it after a Minecraft day. Age is held in memory only, which
     * is fine for a cleanup backstop.
     */
    public static void tickRemainsLifetime(Entity remain) {
        if (remain.level().isClientSide || remain.tickCount % FEED_CHECK_INTERVAL_TICKS != 0) {
            return;
        }
        if (!isSpentEgg(remain) && !isSpentHugger(remain)) {
            SPENT_SINCE.remove(remain); // still live
            return;
        }
        long now = remain.level().getGameTime();
        long since = SPENT_SINCE.computeIfAbsent(remain, key -> now);
        if (now - since >= REMAINS_LIFETIME_TICKS) {
            SPENT_SINCE.remove(remain);
            remain.discard();
        }
    }

    /** True if this ovomorph is a spent shell: already hatched, its facehugger long gone. */
    public static boolean isSpentEgg(Entity entity) {
        return entity instanceof Ovomorph ovomorph
            && ovomorph.isAlive()
            && ovomorph.getHatchManager().isHatched();
    }

    /** True if this facehugger has already implanted its embryo and has nothing left to give. */
    public static boolean isSpentHugger(Entity entity) {
        return entity instanceof Facehugger facehugger
            && facehugger.isAlive()
            && !facehugger.isFertile.get()
            && !facehugger.isPassenger();
    }

    /**
     * The nearest spent remain in line of sight. The line-of-sight check stops it eating through walls, since the
     * search box ignores blocks.
     */
    private static Entity findSpentRemain(Alien alien) {
        var box = alien.getBoundingBox().inflate(FEED_RADIUS);
        Entity closest = null;
        var closestDistance = Double.MAX_VALUE;

        for (var candidate : alien.level().getEntities(alien, box)) {
            if (!isSpentEgg(candidate) && !isSpentHugger(candidate)) {
                continue;
            }
            if (!alien.hasLineOfSight(candidate)) {
                continue;
            }

            var distance = alien.distanceToSqr(candidate);
            if (distance < closestDistance) {
                closestDistance = distance;
                closest = candidate;
            }
        }

        return closest;
    }

    private static void consume(Alien alien, Entity meal) {
        var level = alien.level();

        // Adolescents reuse their bite clip. This runs on the server, so use startAttack (synced fields the client
        // animator reads), never the animation dispatcher, which is client-only. A null target deals no damage.
        // Chestbursters have no attack set, so they eat with the sound and particles only.
        alien.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, meal.position());
        if (alien instanceof com.alien.common.gameplay.entity.living.alien.adolescent.Adolescent adolescent) {
            adolescent.startAttack(
                com.alien.common.gameplay.entity.living.alien.adolescent.Adolescent.BITE,
                null
            );
        } else if (
            alien instanceof com.alien.common.gameplay.entity.living.alien.predalien_adolescent.PredalienAdolescent predalienAdolescent
        ) {
            predalienAdolescent.startAttack(
                com.alien.common.gameplay.entity.living.alien.predalien_adolescent.PredalienAdolescent.BITE,
                null
            );
        }
        level.playSound(
            null,
            alien.getX(),
            alien.getY(),
            alien.getZ(),
            SoundEvents.GENERIC_EAT,
            SoundSource.HOSTILE,
            1.0F,
            0.7F
        );
        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(
                ParticleTypes.ITEM_SLIME,
                meal.getX(),
                meal.getY() + 0.4,
                meal.getZ(),
                12,
                0.2,
                0.2,
                0.2,
                0.01
            );
        }
        meal.discard();
    }
}
