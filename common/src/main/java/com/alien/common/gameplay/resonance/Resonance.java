package com.alien.common.gameplay.resonance;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger.Harbinger;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.spawning.HiveLocationSpawnGate;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.util.AlienFrozenSolid;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * [stated] Oct 20 - the resonator's field (avp_human's block drives it; everything the xenos DO is here).
 * <ul>
 * <li>A powered resonator pulses once a second ({@link #pulse}). Every alien inside its 32-block sphere is exposed:
 * Slowness III at once, and after 15 seconds of unbroken exposure it falls asleep - AI off, lying on its side in its
 * molt pose. Eggs in the field cannot open.</li>
 * <li>Sleep ends when exposure stops (power cut, out of range, resonator broken - no pulse for 2 seconds), or when
 * something attacks it: it wakes and fights, still slowed, and sleeps again after another 15 seconds.</li>
 * <li>Unaffected: queens, empresses and harbingers; any xeno within 16 blocks of a queen or 32 of an empress; frenzied
 * xenos (who go for the resonator instead - see Xenomorph); cocooning / molting xenos and royal cocoons; anything
 * netted or frozen solid; and anything inside a hive's SLAB (its built chunks, floor to 16 above).</li>
 * <li>Overlapping fields do nothing extra.</li>
 * </ul>
 * ⚡ Cost: one pulse per powered resonator per second - one box query for aliens, one for royals; per alien a few field
 * reads. Sleep and waking are timestamps on the alien, checked once a second; a sleeping xeno runs no AI.
 */
public final class Resonance {

    public static final int RADIUS = 32;

    public static final int QUEEN_SHELTER = 16;

    public static final int EMPRESS_SHELTER = 32;

    /** 15 seconds of continuous exposure puts a xeno to sleep. */
    public static final int SLEEP_AFTER_TICKS = 15 * 20;

    /** No pulse for this long and the exposure is over (2 pulses missed). */
    public static final int EXPOSURE_LAPSE_TICKS = 45;

    /** How long one pulse's slowness lasts; re-applied only once it runs low, to keep effect packets rare. */
    private static final int SLOW_TICKS = 60;

    private static final int SLOW_REFRESH_BELOW = 30;

    /** Live fields per dimension: resonator position -> last pulse game time. Read by frenzied xenos and eggs. */
    private static final Map<ResourceKey<Level>, Map<BlockPos, Long>> FIELDS = new HashMap<>();

    private Resonance() {}

    /** Called once a second by a powered resonator at {@code center}. */
    public static void pulse(ServerLevel level, BlockPos center) {
        var now = level.getGameTime();
        FIELDS.computeIfAbsent(level.dimension(), key -> new HashMap<>()).put(center.immutable(), now);

        var origin = Vec3.atCenterOf(center);
        var box = new AABB(center).inflate(RADIUS);
        var rulers = level.getEntitiesOfClass(
            Xenomorph.class,
            new AABB(center).inflate(RADIUS + EMPRESS_SHELTER),
            xeno -> xeno.isAlive() && (xeno instanceof Queen || xeno instanceof Empress)
        );
        var sheltering = new ArrayList<Xenomorph>(rulers);

        for (var alien : level.getEntitiesOfClass(Alien.class, box, Alien::isAlive)) {
            if (alien.position().distanceToSqr(origin) > (double) RADIUS * RADIUS) {
                continue;
            }

            if (alien instanceof Ovomorph egg) {
                egg.setResonatedAt(now);
                continue;
            }

            if (isImmune(level, alien, sheltering)) {
                alien.clearResonance();
                continue;
            }

            expose(alien, now);
        }
    }

    private static void expose(Alien alien, long now) {
        var slow = alien.getEffect(MobEffects.MOVEMENT_SLOWDOWN);

        if (slow == null || slow.getAmplifier() < 2 || slow.getDuration() < SLOW_REFRESH_BELOW) {
            alien.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, SLOW_TICKS, 2, false, true, true));
        }

        alien.exposeToResonance(now);
    }

    private static boolean isImmune(ServerLevel level, Alien alien, List<Xenomorph> sheltering) {
        // Already held still by something else (a command, another mod) - leave its noAi alone; ours is the sleep's.
        if (alien.isNoAi() && !alien.isResonanceAsleep()) {
            return true;
        }

        // A chestburster in its cocoon (and the predalien one) - it finishes its change.
        if (
            alien instanceof com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon.Holder holder
                && holder.getCocoonClock().isCocooning()
        ) {
            return true;
        }

        if (alien instanceof Queen || alien instanceof Empress || alien instanceof Harbinger) {
            return true;
        }

        if (alien.hasEffect(AlienMobEffects.getFrenzyHolder())) {
            return true;
        }

        if (
            alien instanceof Xenomorph xeno && xeno.getCocoonManager()
                .getState() != com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState.NONE
        ) {
            return true;
        }

        if (AlienFrozenSolid.isFrozen(alien) || com.alien.compatibility.avp_predator.PredatorNetServerProxy.isNetted(alien)) {
            return true;
        }

        for (var royal : sheltering) {
            var reach = royal instanceof Empress ? EMPRESS_SHELTER : QUEEN_SHELTER;

            if (royal != alien && royal.distanceToSqr(alien) <= (double) reach * reach) {
                return true;
            }
        }

        return isInHiveSlab(level, alien.blockPosition());
    }

    /** Inside a hive's SLAB: a chunk the hive has built on, at a height inside the hive's own slab band. */
    public static boolean isInHiveSlab(ServerLevel level, BlockPos pos) {
        var location = HiveLocationSpawnGate.locationContaining(level, pos);

        if (location == null || !location.structureRoleByChunk().containsKey(new ChunkPos(pos))) {
            return false;
        }

        // [stated] Oct 21 - "same test": the hive's own slab test (HiveLocation.withinSlab), not a copy of it, so the
        // resonator and the hive can never disagree about where the slab is.
        return location.withinSlab(pos.getY());
    }

    /** The nearest live field's resonator within reach of {@code from}, or null. For frenzied xenos. */
    public static @Nullable BlockPos nearestLiveResonator(ServerLevel level, BlockPos from) {
        var fields = FIELDS.get(level.dimension());

        if (fields == null || fields.isEmpty()) {
            return null;
        }

        var now = level.getGameTime();
        BlockPos best = null;
        var bestDistance = Double.MAX_VALUE;
        var iterator = fields.entrySet().iterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();

            if (now - entry.getValue() > EXPOSURE_LAPSE_TICKS) {
                iterator.remove();
                continue;
            }

            var distance = entry.getKey().distSqr(from);

            if (distance <= (double) RADIUS * RADIUS && distance < bestDistance) {
                bestDistance = distance;
                best = entry.getKey();
            }
        }

        return best;
    }

    /** Progress a frenzied xeno puts into a block per strike - the frenzy breakout's own rate. */
    private static final float FRENZY_STRIKE = 50.0F;

    private static final double STRIKE_REACH_SQR = 2.75D * 2.75D;

    /**
     * [stated] Oct 20 - "Xenos will target it in frenzy if they can path to it ... fight it like a block to break; when
     * frenzied, pathing should count blocks they can break". A frenzied xeno with nobody to fight, inside a live field,
     * goes for the resonator: walks to it if it can, otherwise digs straight at it through anything frenzy can break
     * (xenomorph_frenzy_breakable), and once in reach strikes the resonator itself until it breaks. Twice a second, and
     * only for a frenzied xeno that is inside a field - everything else returns at the first check.
     */
    public static void frenzyTick(Xenomorph xeno) {
        if (!(xeno.level() instanceof ServerLevel level) || xeno.tickCount % 10 != 0) {
            return;
        }

        if (!xeno.hasEffect(AlienMobEffects.getFrenzyHolder()) || (xeno.getTarget() != null && xeno.getTarget().isAlive())) {
            return;
        }

        var resonator = nearestLiveResonator(level, xeno.blockPosition());

        if (resonator == null || !level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_MOBGRIEFING)) {
            return;
        }

        var centre = Vec3.atCenterOf(resonator);

        if (xeno.position().add(0, xeno.getBbHeight() / 2, 0).distanceToSqr(centre) <= STRIKE_REACH_SQR) {
            xeno.getNavigation().stop();
            xeno.getLookControl().setLookAt(centre);
            xeno.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            com.blib.api.common.block.v1.BlockBreakProgressManager.damage(level, resonator, FRENZY_STRIKE);
            return;
        }

        var navigation = xeno.getNavigation();

        if (navigation.isDone() && !navigation.moveTo(centre.x, centre.y, centre.z, 1.0D)) {
            digToward(level, xeno, resonator, centre);
        } else if (navigation.isStuck()) {
            digToward(level, xeno, resonator, centre);
        }
    }

    /** No walkable way: break the first frenzy-breakable block on the straight line to the resonator. */
    private static void digToward(ServerLevel level, Xenomorph xeno, BlockPos resonator, Vec3 centre) {
        var hit = level.clip(
            new net.minecraft.world.level.ClipContext(
                xeno.getEyePosition(),
                centre,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,
                xeno
            )
        );

        if (hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS) {
            return;
        }

        var pos = hit.getBlockPos();

        if (pos.equals(resonator)) {
            // Clear line: walk straight at it.
            xeno.getMoveControl().setWantedPosition(centre.x, centre.y, centre.z, 1.0D);
            return;
        }

        var state = level.getBlockState(pos);

        if (
            !state.isAir() && !state.hasBlockEntity() && state.getDestroySpeed(level, pos) >= 0.0F
                && state.is(com.alien.common.registry.tag.AlienBlockTags.XENOMORPH_FRENZY_BREAKABLE)
                && xeno.distanceToSqr(Vec3.atCenterOf(pos)) <= STRIKE_REACH_SQR * 2
        ) {
            xeno.getLookControl().setLookAt(Vec3.atCenterOf(pos));
            xeno.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            com.blib.api.common.block.v1.BlockBreakProgressManager.damage(level, pos, FRENZY_STRIKE);
        } else {
            xeno.getMoveControl().setWantedPosition(centre.x, centre.y, centre.z, 1.0D);
        }
    }

    /** Whether a live pulse reached it recently. */
    public static boolean isFresh(long now, long lastPulse) {
        return lastPulse > 0 && now - lastPulse <= EXPOSURE_LAPSE_TICKS;
    }

    /** True for any creature currently asleep in a field (client and server; the flag is synced). */
    public static boolean isAsleep(LivingEntity entity) {
        return entity instanceof Alien alien && alien.isResonanceAsleep();
    }
}
