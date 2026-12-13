package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.lifecycle.QueenCaptivity;
import com.alien.common.gameplay.hive.lifecycle.QueenInhibitionService;
import com.alien.common.registry.init.item.AlienItems;
import com.alien.common.util.AlienPredicates;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * When a queen is chained inside her hive's slab, up to {@value #MAX_RESCUERS} same-strain adults within
 * {@value #RECRUIT_RADIUS} blocks (no queens, empresses or juveniles) strike her anchors' chains about once a second,
 * each a {@link QueenCaptivity#RESCUE_CHAIN_BREAK_CHANCE} roll, until she stands free. Outside the slab the rescue
 * campaign on her old hive takes over. Owned and ticked by the bound queen.
 */
public final class QueenRescueManager {

    private static final int RUN_INTERVAL_TICKS = 10;

    private static final int RECRUIT_RADIUS = 48;

    private static final int MAX_RESCUERS = 3;

    /** A rescuer strikes once per this many ticks (the manager itself runs every {@value #RUN_INTERVAL_TICKS}). */
    private static final int STRIKE_INTERVAL_TICKS = 20;

    /** Close enough to the anchor to be hitting it - measured to the block centre, so a wall anchor counts. */
    private static final double BREAK_REACH = 3.0;

    private final Queen queen;

    private final List<UUID> rescuers = new ArrayList<>();

    /**
     * Rescue debt: rescuers remembered after the last chain drops. Lineage-less rescuers become her retinue, joining
     * her location now or escorting her and appearing at her new hive when she founds. Saved with the queen; a missing
     * member counts as unloaded, not dead. Expires {@value #RETINUE_DEADLINE_TICKS} loaded ticks after it formed.
     */
    private final List<UUID> retinue = new ArrayList<>();

    /** Loaded-ticks of debt remaining; counts down only while the queen ticks, so unloaded time costs nothing. */
    private int retinueRemainingTicks;

    private static final int RETINUE_DEADLINE_TICKS = 36000;

    private static final String RETINUE_TAG = "RescueRetinue";

    private static final String RETINUE_TICKS_TAG = "RescueRetinueRemainingTicks";

    private boolean wasChained;

    /**
     * The crew that freed her, waiting out her kin-rescue grace before the reconciliation runs. Transient: after a
     * reload she is simply a free queen, and the rescue campaign on her old hive can still bring her home.
     */
    private final List<UUID> pendingReconcile = new ArrayList<>();

    /** Where each rescuer was last sent (see {@link #steer}). Transient. */
    private final java.util.Map<UUID, BlockPos> steering = new java.util.HashMap<>();

    public QueenRescueManager(Queen queen) {
        this.queen = queen;
    }

    public void tick() {
        if (queen.level().isClientSide || queen.tickCount % RUN_INTERVAL_TICKS != 0) {
            return;
        }
        if (!(queen.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        var bindManager = queen.getBindManager();
        var chained = bindManager.hasAnyChain() && !bindManager.anchors().isEmpty();
        // An inhibited queen with no chains, standing in her kin's slab, is rescued too: they come and tear the device
        // off.
        var looseInhibited = !chained
            && !queen.isIncapacitated()
            && queen.isInhibited()
            && QueenCaptivity.kinSlabLocation(queen) != null;
        var helpless = chained || queen.isIncapacitated() || looseInhibited;
        if (!helpless) {
            if (wasChained) {
                // She just stood free (chains broken, or recovered from a down) with a crew by: settle who belongs to
                // whom once her kin-rescue grace is over.
                wasChained = false;
                beginFreedom(serverLevel);
            }
            tickPendingReconcile(serverLevel);
            tickRetinue(serverLevel);
            steering.clear();
            return;
        }
        wasChained = true;
        pendingReconcile.clear(); // taken again before the crew could settle anything
        // Drop path memory for rescuers that left the crew, or it grows by one entry per lost rescuer.
        if (!steering.isEmpty()) {
            steering.keySet().retainAll(rescuers);
        }

        if (looseInhibited) {
            recruit(serverLevel);
            for (var iterator = rescuers.iterator(); iterator.hasNext();) {
                var rescuer = resolve(serverLevel, iterator, iterator.next());
                if (rescuer == null) {
                    continue;
                }
                if (!QueenCaptivity.canReach(rescuer, queen)) {
                    steer(rescuer, queen.blockPosition());
                    continue;
                }
                rescuer.getNavigation().stop();
                QueenCaptivity.tearOffInhibitor(rescuer, queen);
                break; // it is off; the freedom branch takes over next run
            }
            return;
        }

        if (!chained) {
            // Downed, not chained: no anchor to claw, so kin converge and guard her while she recovers; their combat AI
            // handles whatever downed her. The same reconciliation runs when she stands.
            recruit(serverLevel);
            for (var iterator = rescuers.iterator(); iterator.hasNext();) {
                var guard = resolve(serverLevel, iterator, iterator.next());
                if (guard == null) {
                    continue;
                }
                if (guard.distanceToSqr(queen) > 36) {
                    steer(guard, queen.blockPosition());
                } else {
                    guard.getNavigation().stop();
                }
            }
            return;
        }

        // Only inside her hive's slab; outside it she counts as kidnapped.
        if (QueenCaptivity.kinSlabLocation(queen) == null) {
            rescuers.clear();
            return;
        }

        recruit(serverLevel);

        var strikeNow = queen.tickCount % STRIKE_INTERVAL_TICKS == 0;
        for (var iterator = rescuers.iterator(); iterator.hasNext();) {
            var rescuer = resolve(serverLevel, iterator, iterator.next());
            if (rescuer == null) {
                continue;
            }

            var targetAnchor = nearestAnchorTo(rescuer, bindManager.anchors());
            if (targetAnchor == null) {
                continue;
            }

            if (rescuer.distanceToSqr(targetAnchor.getCenter()) > BREAK_REACH * BREAK_REACH) {
                steer(rescuer, targetAnchor);
                continue;
            }

            rescuer.getNavigation().stop();
            if (strikeNow && QueenCaptivity.strikeChain(rescuer, targetAnchor, QueenCaptivity.RESCUE_CHAIN_BREAK_CHANCE)) {
                com.alien.Alien.LOGGER.info(
                    "Queen rescue: kin broke a capture chain at {} on queen {} ({} chains remain)",
                    targetAnchor,
                    queen.getId(),
                    queen.getBindManager().chainCount()
                );
            }
        }
    }

    /**
     * Paths only when something changed: {@code moveTo} runs a fresh path search, and this runs every
     * {@value #RUN_INTERVAL_TICKS} ticks per rescuer. Re-paths only when navigation is done or the target moved more
     * than two blocks.
     */
    private void steer(Xenomorph rescuer, BlockPos target) {
        var previous = steering.get(rescuer.getUUID());
        var navigation = rescuer.getNavigation();
        if (previous != null && !navigation.isDone() && previous.distSqr(target) <= 4) {
            return;
        }
        if (navigation.moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1.15)) {
            steering.put(rescuer.getUUID(), target.immutable());
        } else {
            steering.remove(rescuer.getUUID());
        }
    }

    /** The anchor in {@code anchors} closest to {@code rescuer}, or null if there are none. */
    private static BlockPos nearestAnchorTo(Xenomorph rescuer, List<BlockPos> anchors) {
        BlockPos best = null;
        var bestDistance = Double.MAX_VALUE;
        for (var anchor : anchors) {
            var distance = rescuer.distanceToSqr(anchor.getCenter());
            if (distance < bestDistance) {
                bestDistance = distance;
                best = anchor;
            }
        }
        return best;
    }

    /**
     * She is free. Strip the inhibitor off her now (so her grace starts), and hold the crew until the grace is over.
     */
    private void beginFreedom(ServerLevel serverLevel) {
        // Her kin tear the inhibitor off as they broke the chains; it drops where she stood so it stays recoverable.
        // Only when kin are here: a player unchaining an inhibited queen to move her must not lose it.
        if (queen.isInhibited() && !rescuers.isEmpty()) {
            queen.markFreedByKin();
            queen.setInhibited(false);
            QueenInhibitionService.onReleased(serverLevel, queen);
            queen.spawnAtLocation(AlienItems.INHIBITOR.get());
        }
        pendingReconcile.clear();
        pendingReconcile.addAll(rescuers);
        rescuers.clear();
    }

    /** Runs the reconciliation once her grace has passed. A queen who just stood up from a down has no grace. */
    private void tickPendingReconcile(ServerLevel serverLevel) {
        if (pendingReconcile.isEmpty() || QueenCaptivity.isGraceActive(queen)) {
            return;
        }
        resolveFreedom(serverLevel);
    }

    /**
     * Settles the rescue the moment she stands free. Rescuers with a lineage: she joins it as a daughter queen (cap
     * enforced); if it is full they go home and she founds her own line. Stray rescuers join her location, or become
     * her retinue and join the hive she founds.
     */
    private void resolveFreedom(ServerLevel serverLevel) {
        var survivors = new ArrayList<Xenomorph>();
        for (var id : pendingReconcile) {
            if (serverLevel.getEntity(id) instanceof Xenomorph xenomorph && xenomorph.isAlive()) {
                survivors.add(xenomorph);
            }
        }
        pendingReconcile.clear();
        if (survivors.isEmpty()) {
            return;
        }

        // Freed by her own hive: capture severed her, so if the slab she stands in is the hive she was taken from and
        // its throne is empty, she goes straight back.
        if (QueenCaptivity.tryRestoreToOriginalHive(queen, QueenCaptivity.kinSlabLocation(queen))) {
            var home = locationOf(queen);
            if (home != null) {
                for (var rescuer : survivors) {
                    if (locationOf(rescuer) == null) {
                        com.alien.common.gameplay.hive.faction.LocationMembership.join(home, rescuer);
                    }
                }
            }
            return;
        }

        // A queen who already holds a hive keeps it - she absorbs stray helpers and thanks lineage-bound ones by
        // letting them go home; adoption is only on the table for a queen with nothing.
        var standingLocation = locationOf(queen);
        if (standingLocation != null) {
            var joined = 0;
            for (var rescuer : survivors) {
                if (locationOf(rescuer) == null) {
                    com.alien.common.gameplay.hive.faction.LocationMembership.join(standingLocation, rescuer);
                    joined++;
                }
            }
            if (joined > 0) {
                com.alien.Alien.LOGGER.info(
                    "Queen rescue: {} stray helper(s) joined queen {}'s standing hive",
                    joined,
                    queen.getId()
                );
            }
            return;
        }

        // Path B: any rescuer with a lineage offers her adoption; first found wins.
        for (var rescuer : survivors) {
            var rescuerLocation = locationOf(rescuer);
            if (rescuerLocation == null) {
                continue;
            }
            if (queen.getLifecyclePhaseManager().tryAdoptIntoLineage(rescuerLocation)) {
                com.alien.Alien.LOGGER.info(
                    "Queen rescue: freed queen {} joins her rescuers' lineage as a daughter queen",
                    queen.getId()
                );
            } else {
                // Lineage cap full: the crew goes home on its own; she founds her own line.
                queen.getLifecyclePhaseManager().beginFreedRelocation();
                com.alien.Alien.LOGGER.info(
                    "Queen rescue: rescuers' lineage is at capacity — freed queen {} strikes out on her own",
                    queen.getId()
                );
            }
            return;
        }

        // Path A: an all-stray crew and a queen with nothing - they become her retinue for the founding ahead.
        for (var rescuer : survivors) {
            retinue.add(rescuer.getUUID());
        }
        retinueRemainingTicks = RETINUE_DEADLINE_TICKS;
        queen.getLifecyclePhaseManager().beginFreedRelocation();
        com.alien.Alien.LOGGER.info(
            "Queen rescue: freed queen {} relocating with a retinue of {} — they will join her founding",
            queen.getId(),
            retinue.size()
        );
    }

    /**
     * Escorts her while she travels, then teleports the retinue in to join the moment she holds a location.
     */
    private void tickRetinue(ServerLevel serverLevel) {
        if (retinue.isEmpty()) {
            return;
        }
        retinueRemainingTicks -= RUN_INTERVAL_TICKS;
        if (retinueRemainingTicks <= 0) {
            com.alien.Alien.LOGGER.info(
                "Queen rescue: retinue of freed queen {} disbanded — the debt expired before her founding",
                queen.getId()
            );
            retinue.clear();
            return;
        }
        var queenLocation = locationOf(queen);
        for (var iterator = retinue.iterator(); iterator.hasNext();) {
            var id = iterator.next();
            // A missing member is unloaded, not dead: the debt survives chunk churn and relogs; only a confirmed
            // death strikes it from the list.
            var entity = serverLevel.getEntity(id);
            if (entity == null) {
                continue;
            }
            if (!(entity instanceof Xenomorph member) || !member.isAlive()) {
                iterator.remove();
                continue;
            }
            if (queenLocation != null) {
                var home = queenLocation.centerPos();
                member.teleportTo(home.getX() + 0.5, home.getY() + 1.0, home.getZ() + 0.5);
                com.alien.common.gameplay.hive.faction.LocationMembership.join(queenLocation, member);
                iterator.remove();
                continue;
            }
            if (member.distanceToSqr(queen) > 64) {
                member.getNavigation().moveTo(queen, 1.1);
            }
        }
        if (queenLocation != null && retinue.isEmpty()) {
            com.alien.Alien.LOGGER.info("Queen rescue: retinue arrived at freed queen {}'s new hive", queen.getId());
        }
    }

    /** The alien's current hive location, resolved the same way the territory war system does. */
    private static com.alien.common.gameplay.hive.location.HiveLocation locationOf(LivingEntity entity) {
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(entity.getUUID())) {
            if (com.alien.common.gameplay.hive.id.HiveLocationIds.isHiveLocationId(factionId)) {
                var location = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE
                    .get(com.alien.common.gameplay.hive.id.HiveLocationId.of(factionId));
                if (location != null) {
                    return location;
                }
            }
        }
        return null;
    }

    public void save(net.minecraft.nbt.CompoundTag tag) {
        if (retinue.isEmpty()) {
            return;
        }
        var list = new net.minecraft.nbt.ListTag();
        for (var id : retinue) {
            list.add(net.minecraft.nbt.NbtUtils.createUUID(id));
        }
        tag.put(RETINUE_TAG, list);
        tag.putInt(RETINUE_TICKS_TAG, retinueRemainingTicks);
    }

    public void load(net.minecraft.nbt.CompoundTag tag) {
        retinue.clear();
        if (!tag.contains(RETINUE_TAG)) {
            return;
        }
        for (var entry : tag.getList(RETINUE_TAG, net.minecraft.nbt.Tag.TAG_INT_ARRAY)) {
            retinue.add(net.minecraft.nbt.NbtUtils.loadUUID(entry));
        }
        retinueRemainingTicks = tag.contains(RETINUE_TICKS_TAG)
            ? tag.getInt(RETINUE_TICKS_TAG)
            : RETINUE_DEADLINE_TICKS;
    }

    private void recruit(ServerLevel serverLevel) {
        rescuers.removeIf(id -> {
            var entity = serverLevel.getEntity(id);
            return !(entity instanceof Xenomorph xenomorph) || !xenomorph.isAlive();
        });
        if (rescuers.size() >= MAX_RESCUERS) {
            return;
        }

        var box = new AABB(queen.blockPosition()).inflate(RECRUIT_RADIUS);
        for (var candidate : serverLevel.getEntitiesOfClass(Xenomorph.class, box, this::isEligibleRescuer)) {
            if (rescuers.size() >= MAX_RESCUERS) {
                break;
            }
            if (!rescuers.contains(candidate.getUUID())) {
                rescuers.add(candidate.getUUID());
            }
        }
    }

    private boolean isEligibleRescuer(Xenomorph candidate) {
        return candidate.isAlive()
            && candidate != queen
            // Queens and empresses hold their thrones; the workers do the freeing.
            && !(candidate instanceof Queen)
            && !(candidate instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress)
            // Juveniles don't mount rescues: they can't claw an anchor open or guard her.
            && !AlienPredicates.isJuvenile(candidate)
            // Her own strain only - rival strains would sooner finish her (and are allowed to).
            && java.util.Objects.equals(candidate.getVariant(), queen.getVariant());
    }

    private Xenomorph resolve(ServerLevel serverLevel, java.util.Iterator<UUID> iterator, UUID id) {
        var entity = serverLevel.getEntity(id);
        if (entity instanceof Xenomorph xenomorph && xenomorph.isAlive()) {
            return xenomorph;
        }
        iterator.remove();
        return null;
    }

}
