package com.alien.common.gameplay.hive.war;

import com.alien.Alien;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.party.EggDutyGuard;
import com.alien.common.gameplay.hive.vent.VentKind;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Taking the war to the other hive. Attackers warp vent to vent (hives at war are often far apart vertically with rock
 * between, so there's no walkable route), then each cycle every attacker either fights what is in front of it or
 * marches on the queen's chamber.
 */
public final class WarOffensive {

    /** How often a hive considers sending, and re-orders the force already inside. */
    private static final long INTERVAL_TICKS = 100L;

    /** Ticks between waves leaving. A war is a siege, not a stream. */
    private static final long DISPATCH_COOLDOWN_TICKS = 1200L;

    /** Attackers per wave. Small enough that a defender's garrison is a real answer to it. */
    private static final int STRIKE_FORCE_SIZE = 4;

    /** Home is never emptied to attack - this many stay standing before a wave may leave. */
    private static final int HOME_GARRISON_FLOOR = 4;

    /**
     * How far from the strike's centre a defender still counts as part of the battle. Hive-scale, since a hive is
     * hundreds of blocks of corridor.
     */
    private static final double ENGAGEMENT_RANGE = 96.0;

    /** March speed toward the throne when nothing is in the way. */
    private static final double MARCH_SPEED = 1.15D;

    /** Live strike forces, one per attacking hive. Transient: a reload simply sends a fresh wave. */
    private static final Map<HiveLocation, Strike> STRIKES = Collections.synchronizedMap(new WeakHashMap<>());

    private WarOffensive() {}

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    public static void run(ServerLevel level, HiveLocation location) {
        if (!location.isAtWar() || !location.isAlive()) {
            STRIKES.remove(location);
            return;
        }

        var strike = STRIKES.get(location);
        if (strike != null) {
            var target = liveLocation(strike.targetId);
            if (target == null || !location.isAtWarWith(strike.targetId)) {
                STRIKES.remove(location);
                return;
            }
            commandStrike(level, strike, target);
            if (level.getGameTime() - strike.dispatchedTick < DISPATCH_COOLDOWN_TICKS) {
                return;
            }
            STRIKES.remove(location);
            return;
        }

        var target = pickTarget(level, location);
        if (target == null) {
            return;
        }

        var force = muster(level, location, target);
        if (force.isEmpty()) {
            return;
        }

        STRIKES.put(location, new Strike(target.id().value(), force, level.getGameTime()));
        Alien.LOGGER.info(
            "War: hive {} sent {} attacker(s) into {} — objective, the queen.",
            location.id(),
            force.size(),
            target.id()
        );
    }

    /**
     * Brings survivors home when the fighting stops. Identity-free: any of this hive's members standing on ground that
     * belonged to the enemy goes home, which covers expired strike records, restarts and wanderers.
     */
    public static void recallFrom(ServerLevel level, HiveLocation location, @Nullable HiveLocation enemy) {
        STRIKES.remove(location);
        if (enemy == null) {
            return;
        }

        var home = location.centerPos();
        int recalled = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            for (var uuid : entry.getValue()) {
                if (!(level.getEntity(uuid) instanceof Mob member) || !member.isAlive()) {
                    continue;
                }
                if (com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(member)) {
                    continue; // a captive stays where it is held
                }
                if (!enemy.claimedChunks().contains(member.chunkPosition())) {
                    continue;
                }
                member.setTarget(null);
                member.getNavigation().stop();
                member.teleportTo(home.getX() + 0.5, location.throneFloorY(level) + 1, home.getZ() + 0.5); // throne
                                                                                                           // floor, not
                recalled++;
            }
        }

        if (recalled > 0) {
            Alien.LOGGER.info(
                "War: hive {} recalled {} survivor(s) out of {}'s ground now the war is over.",
                location.id(),
                recalled,
                enemy.id()
            );
        }
    }

    /**
     * The enemy this hive can actually reach. An unloaded target is left to the wargame simulation - warping a strike
     * force into chunks nobody is ticking would just park it in limbo.
     */
    @Nullable
    private static HiveLocation pickTarget(ServerLevel level, HiveLocation location) {
        for (var enemyId : location.warEnemies()) {
            var enemy = liveLocation(enemyId);
            if (
                enemy != null
                    && enemy.dimension().equals(location.dimension())
                    && level.hasChunkAt(enemy.centerPos())
            ) {
                return enemy;
            }
        }
        return null;
    }

    /**
     * Picks the wave and warps it in. Attackers come from the standing garrison, not the bank: the mobilizer refills
     * home behind them, so an offensive costs field strength rather than duplicating bodies.
     */
    private static List<UUID> muster(ServerLevel level, HiveLocation location, HiveLocation target) {
        var available = new ArrayList<Mob>();
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                if (level.getEntity(uuid) instanceof Mob member && isDeployable(member)) {
                    available.add(member);
                }
            }
        }
        if (available.size() <= HOME_GARRISON_FLOOR) {
            return List.of();
        }

        // The wave is taken off the top of the roster, so an assault sends the hive's heaviest hitters.
        available.sort(Comparator.comparingDouble(WarOffensive::power).reversed());

        int sendable = Math.min(STRIKE_FORCE_SIZE, available.size() - HOME_GARRISON_FLOOR);
        var arrival = arrivalPoint(level, target);
        var force = new ArrayList<UUID>(sendable);
        for (var i = 0; i < sendable; i++) {
            var attacker = available.get(i);
            attacker.teleportTo(arrival.getX() + 0.5, arrival.getY(), arrival.getZ() + 0.5);
            force.add(attacker.getUUID());
        }
        return force;
    }

    /**
     * Where a wave lands: a clear spot at an exposed enemy vent if there is one, otherwise the throne floor. Landing at
     * the vent puts attackers where defenders come out.
     */
    private static BlockPos arrivalPoint(ServerLevel level, HiveLocation target) {
        // Land on a clear spot at the vent's mouth, not vent.above(): for a wall vent that block is wall, which buried
        // the
        // attackers in resin where defenders could never reach them. A vent with no clear mouth is skipped.
        var vents = target.ventManager().ventsOfKind(VentKind.values());
        for (var vent : vents) {
            if (!level.hasChunkAt(vent)) {
                continue;
            }

            var mouth = com.alien.common.gameplay.hive.vent.HiveVents.emergencePosNear(level, vent);

            if (mouth != null) {
                return mouth;
            }
        }
        var centre = target.centerPos();
        return new BlockPos(centre.getX(), target.throneFloorY(level) + 1, centre.getZ()); // throne floor, not
                                                                                           // hiveFloorY (rock in
                                                                                           // build-free)
    }

    /**
     * One cycle of orders for a force already inside. Each attacker fights whatever defender is closest - paired
     * heaviest-to-heaviest so the praetorian meets the praetorian - and marches on the queen's chamber when nothing is
     * in reach.
     */
    private static void commandStrike(ServerLevel level, Strike strike, HiveLocation target) {
        var attackers = new ArrayList<Mob>();
        for (var uuid : strike.force) {
            if (level.getEntity(uuid) instanceof Mob attacker && attacker.isAlive()) {
                attackers.add(attacker);
            }
        }
        if (attackers.isEmpty()) {
            return;
        }

        // Measure from the centre of the strike, not the first attacker: the force spreads out, and anchoring on one
        // member
        // missed defenders beside the rest.
        var strikeCentre = strikeCentre(attackers);
        var defenders = defendersNear(level, target, strikeCentre);
        attackers.sort(Comparator.comparingDouble(WarOffensive::power).reversed());
        defenders.sort(Comparator.comparingDouble(WarOffensive::power).reversed());

        var throne = target.centerPos();

        // Every attacker gets a defender while any is standing; the index wraps, so a larger force gangs up in waves.
        for (var i = 0; i < attackers.size(); i++) {
            var attacker = attackers.get(i);
            if (!defenders.isEmpty()) {
                attacker.setTarget(defenders.get(i % defenders.size()));
                continue;
            }
            if (attacker.getTarget() != null && attacker.getTarget().isAlive()) {
                continue; // already busy with something it found itself
            }
            attacker.getNavigation().moveTo(throne.getX(), target.throneFloorY(level) + 1, throne.getZ(), MARCH_SPEED);
        }

        // Command the defence too: defenders inside a hive often never notice intruders on their own. Defenders already
        // fighting are left alone; the rest go for their nearest attacker.
        for (var defender : defenders) {
            if (defender.getTarget() != null && defender.getTarget().isAlive()) {
                continue;
            }
            Mob nearest = null;
            var bestDistance = Double.MAX_VALUE;
            for (var attacker : attackers) {
                if (!attacker.isAlive()) {
                    continue;
                }
                var distance = defender.distanceToSqr(attacker);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    nearest = attacker;
                }
            }
            if (nearest != null) {
                defender.setTarget(nearest);
            }
        }
    }

    /** The middle of the strike force, so the engagement search is not anchored on one arbitrary attacker. */
    private static BlockPos strikeCentre(List<Mob> attackers) {
        var x = 0;
        var y = 0;
        var z = 0;
        for (var attacker : attackers) {
            x += attacker.getBlockX();
            y += attacker.getBlockY();
            z += attacker.getBlockZ();
        }
        return new BlockPos(x / attackers.size(), y / attackers.size(), z / attackers.size());
    }

    /** Enemy members standing between the attackers and the throne. The queen counts - she is the objective. */
    private static List<Mob> defendersNear(ServerLevel level, HiveLocation target, BlockPos from) {
        var defenders = new ArrayList<Mob>();
        for (var entry : target.loadedMembersByType().entrySet()) {
            for (var uuid : entry.getValue()) {
                if (
                    level.getEntity(uuid) instanceof Mob defender
                        && defender.isAlive()
                        && defender.blockPosition().closerThan(from, ENGAGEMENT_RANGE)
                ) {
                    defenders.add(defender);
                }
            }
        }
        return defenders;
    }

    /** A rough weight class: what this member hits for, backed by how much it can take. */
    private static double power(LivingEntity member) {
        var damage = member.getAttribute(Attributes.ATTACK_DAMAGE);
        return (damage == null ? 0.0D : damage.getValue()) * 4.0D + member.getMaxHealth();
    }

    /** Deployable = alive, unburdened, not minding eggs. Members already fighting at home are left to it. */
    private static boolean isDeployable(Mob member) {
        return member.isAlive()
            && member.getTarget() == null
            // A captive (leashed, netted, frozen, chained) is never warped out of its pen.
            && !com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(member)
            && !member.isPassenger()
            && member.getPassengers().isEmpty()
            && !EggDutyGuard.isOnEggDuty(member)
            // Party and convoy members are tracked by their own trip, and a returner is heading for the bank.
            && !(member instanceof com.alien.common.gameplay.entity.living.alien.Alien alien
                && (alien.partyMembership() != null
                    || alien.convoyMembership() != null
                    || alien.isMarkedForReserveReturn()))
            // Royals and harbingers stay home: the queen is what the war is about, and harbingers only defend. Being
            // the heaviest, they topped the list and were warped into the enemy's throne room.
            && !member.getType().is(com.alien.common.registry.tag.AlienEntityTypeTags.QUEENS)
            && !member.getType().is(com.alien.common.registry.tag.AlienEntityTypeTags.EMPRESSES)
            && !member.getType().is(com.alien.common.registry.tag.AlienEntityTypeTags.HARBINGERS);
    }

    @Nullable
    private static HiveLocation liveLocation(net.minecraft.resources.ResourceLocation id) {
        var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(id));
        return location != null && location.isAlive() ? location : null;
    }

    /** One hive's wave: who it is aimed at, who went, and when they left. */
    private record Strike(
        net.minecraft.resources.ResourceLocation targetId,
        List<UUID> force,
        long dispatchedTick
    ) {}
}
