package com.alien.common.gameplay.hive.defense;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.economy.CasteResolver;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.gameplay.hive.tick.HiveTerritoryAggroTask;
import com.alien.common.gameplay.hive.vent.HiveVents;
import com.alien.common.gameplay.hive.vent.VentKind;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * The hive's vent-defense response: when intruders are in the territory and too few defenders are fighting them, the
 * hive pulls reserve adults up through the nearest vents and points them at the intruder. Surface intruders get 2/3
 * strength unless they're in an active retribution campaign. Guarded by a per-hive wave cooldown, a per-intruder
 * emergence budget and a hive-wide field cap; defenders are banked again when they can't reach or the fight ends.
 */
public final class VentDefenseTask {

    private static final long INTERVAL_TICKS = 100L; // check cadence while the hive ticks

    /**
     * How many defenders the hive wants actually fighting an interior intruder. Counts only xenomorphs that have taken
     * the intruder as a target ({@link #countDefendersEngaged}), not bodies standing nearby.
     */
    private static final int DEFENDER_TARGET = 8;

    private static final int VENT_RANGE_CHUNKS = 3; // vents this close to the intruder can be used

    private static final long WAVE_COOLDOWN_TICKS = 120L; // min ticks between emergence waves per hive

    /**
     * Defenders any one intruder may pull out of the vents per {@link #INCIDENT_WINDOW_TICKS}. A refreshing budget caps
     * the spawn rate without letting the hive go quiet while someone is still standing in it.
     */
    private static final int INCIDENT_EMERGE_CAP = 8;

    /** The budget above refreshes this often (30 s), so a siege pays a steady toll. */
    private static final long INCIDENT_WINDOW_TICKS = 600L;

    /**
     * Who answers an intrusion, in order: the elites (praetorians and crushers, rationed by
     * {@link #ELITE_DEFENDER_CAP}), then spitters and the line, and workers last.
     */
    private static final List<net.minecraft.tags.TagKey<EntityType<?>>> DRAW_ORDER = List.of(
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.CRUSHERS,
        // Predaliens draw ahead of the line but aren't in ELITE_CASTES: their own purchase cap already limits them.
        AlienEntityTypeTags.PREDALIENS,
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.SPITTERS,
        AlienEntityTypeTags.RUNNERS,
        AlienEntityTypeTags.DRONES
    );

    /** Only a few of the guard answer any one incident - they are too rare to spend on every intruder. */
    private static final int ELITE_DEFENDER_CAP = 2;

    private static final List<net.minecraft.tags.TagKey<EntityType<?>>> ELITE_CASTES = List.of(
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.CRUSHERS
    );

    /**
     * When this hive first failed to field anything, or absent while it can still deploy. A bank that can't get out
     * would otherwise keep the hive alive forever. Cleared as soon as a defender spawns. Weakly keyed so a dead hive is
     * freed.
     */
    private static final Map<HiveLocation, Long> FAILED_TO_FIELD_SINCE =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** True when this hive has been unable to field a single defender for at least {@code ticks}. */
    public static boolean hasFailedToFieldSince(HiveLocation location, long now, long ticks) {
        var since = FAILED_TO_FIELD_SINCE.get(location);
        return since != null && now - since >= ticks;
    }

    private static final Map<HiveLocation, Long> LAST_WAVE =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** Defenders emerged per intruder (by UUID) in the current budget window; cleared when the intruder is gone. */
    private static final Map<HiveLocation, Map<UUID, EmergeTally>> EMERGED =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** How many defenders one intruder has drawn, and when the window that budget belongs to opened. */
    private record EmergeTally(
        int count,
        long windowStartTick
    ) {}

    /** Defenders this hive called up out of its bank, per location. Only these are tracked for recall. */
    private static final Map<HiveLocation, Set<UUID>> RECALLABLE =
        Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Which intruder each fielded defender was called up for (defender id to intruder id), per location, so a defender
     * that never found a quarry still writes its intruder off. Pruned to the live fielded set every wave
     * ({@link #fieldedAlive}).
     */
    private static final Map<HiveLocation, Map<UUID, UUID>> CALLED_FOR =
        Collections.synchronizedMap(new WeakHashMap<>());

    /** When the territory last became free of intruders, per location. */
    private static final Map<HiveLocation, Long> QUIET_SINCE =
        Collections.synchronizedMap(new WeakHashMap<>());

    /** How long the territory must be clear before defenders stand down: a minute, the same as the harbinger. */
    private static final long RECALL_QUIET_TICKS = 20L * 60L;

    /** Public alias so combat targeting uses the SAME caste list - two copies would drift. */
    public static boolean isDefenderCasteType(net.minecraft.world.entity.EntityType<?> type) {
        return isDefenderCaste(type);
    }

    /**
     * Castes the hive fields as defenders. Workers aren't on the list: banking them would stall construction.
     */
    private static boolean isDefenderCaste(net.minecraft.world.entity.EntityType<?> type) {
        return type.is(AlienEntityTypeTags.XENOMORPHS)
            && !type.is(AlienEntityTypeTags.DRONES)
            && !type.is(AlienEntityTypeTags.RUNNERS)
            && !type.is(AlienEntityTypeTags.QUEENS)
            && !type.is(AlienEntityTypeTags.EMPRESSES)
            && !type.is(AlienEntityTypeTags.HARBINGERS);
    }

    /**
     * Banks idle defenders once the incident is over. Sweeps the location's loaded defender castes inside the hive, not
     * only the tracked ones. Skips named, leashed or riding defenders (banking would destroy them), party members,
     * those already returning, captives, and any still chasing something reachable.
     */
    private static void recallDefenders(ServerLevel level, HiveLocation location) {
        // No early-out on an empty tracked set: untracked defenders (e.g. from before a restart) still need clearing.
        var recallable = RECALLABLE.get(location);

        var since = QUIET_SINCE.putIfAbsent(location, level.getGameTime());
        if (since == null || level.getGameTime() - since < RECALL_QUIET_TICKS) {
            return;
        }

        QUIET_SINCE.remove(location);

        // The tracked set is only a hint: it is drained first, then the location's loaded members are swept for
        // defender castes idling inside the hive.
        var candidates = new HashSet<UUID>();
        if (recallable != null) {
            candidates.addAll(recallable);
            recallable.clear();
        }

        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!isDefenderCaste(entry.getKey())) {
                continue;
            }
            candidates.addAll(entry.getValue());
        }

        var recalled = 0;
        var now = level.getGameTime();

        for (var uuid : candidates) {
            if (!(level.getEntity(uuid) instanceof Xenomorph defender) || !defender.isAlive()) {
                continue;
            }

            // Inside the hive only; a defender out on a party, convoy or hunt is not this task's to bank.
            if (
                !location.withinSlab(defender.blockPosition().getY())
                    || !location.claimedChunks().contains(new net.minecraft.world.level.ChunkPos(defender.blockPosition()))
            ) {
                continue;
            }

            if (defender.hasCustomName() || defender.isPassenger() || defender.isLeashed()) {
                continue;
            }

            // A party member is on a job even standing still (a raid mustering in the throne room). A worker already
            // heading into the bank would be double-counted, and so would a raider: its convoy refunds it when the raid
            // goes home (a raid fought inside its own hive's claim puts raiders among the loaded members).
            if (
                defender.partyMembership() != null
                    || defender.convoyMembership() != null
                    || defender.isMarkedForReserveReturn()
            ) {
                continue;
            }

            // A defender that has made no progress toward its target for UNREACHABLE_TARGET_TICKS gives up and is
            // banked.
            if (isChasingSomethingReachable(defender, now)) {
                continue; // still fighting something it can actually get to
            }

            if (com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(defender)) {
                continue; // frozen, netted or captured: stays where it is
            }

            // A growth-suppressed or caged xeno is a player's specimen, never the hive's to bank (as in the brood
            // bank). The cage test is the costly one, so it goes last.
            if (
                defender.isPoisoned()
                    || com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(level, defender)
            ) {
                continue;
            }
            bank(location, defender);
            recalled++;
        }

        if (recalled > 0) {
            com.alien.Alien.LOGGER.info(
                "Hive at {}: stood down {} vent defender(s) - the intruders are gone, banked back into reserves.",
                location.centerPos(),
                recalled
            );
        }
    }

    /** Back into the reserve it came from, and out of the world. */
    private static void bank(HiveLocation location, Xenomorph defender) {
        // Whole when it carries its own genes (host-born); kept in the world if the hive refuses it outright.
        if (location.localReserves().bankLiveMember(defender)) {
            defender.discard();
        }
    }

    /**
     * Hive-wide cap on live vent defenders, so an unreachable intruder can't drain the whole reserve into the world.
     * With it: fielded defenders older than {@link #STAND_DOWN_AGE_TICKS} chasing nothing reachable are banked
     * mid-incident, and an intruder they gave up on is written off until it moves {@link #WRITE_OFF_RESET_BLOCKS}
     * blocks.
     */
    private static final int FIELD_CAP = DEFENDER_TARGET * 2;

    private static final long STAND_DOWN_AGE_TICKS = 20L * 30L;

    private static final int WRITE_OFF_RESET_BLOCKS = 8;

    private static final Map<HiveLocation, Map<UUID, BlockPos>> WRITTEN_OFF =
        Collections.synchronizedMap(new WeakHashMap<>());

    /** Live vent defenders this hive has fielded; drops the dead and the unloaded from the record as it counts. */
    private static int fieldedAlive(ServerLevel level, HiveLocation location) {
        var fielded = RECALLABLE.get(location);
        if (fielded == null) {
            return 0;
        }
        fielded.removeIf(id -> !(level.getEntity(id) instanceof Xenomorph defender) || !defender.isAlive());
        var calledFor = CALLED_FOR.get(location);
        if (calledFor != null) {
            calledFor.keySet().retainAll(fielded); // banked, dead or unloaded defenders drop out of the record
        }
        return fielded.size();
    }

    /** Bank fielded defenders that have been out long enough and are chasing nothing they can reach. */
    private static void standDownStranded(ServerLevel level, HiveLocation location, long now) {
        var fielded = RECALLABLE.get(location);
        if (fielded == null || fielded.isEmpty()) {
            return;
        }
        var writtenOff = WRITTEN_OFF.computeIfAbsent(location, $ -> new java.util.concurrent.ConcurrentHashMap<>());
        var stood = 0;
        for (var id : new java.util.ArrayList<>(fielded)) {
            if (!(level.getEntity(id) instanceof Xenomorph defender) || !defender.isAlive()) {
                fielded.remove(id);
                continue;
            }
            if (defender.tickCount < STAND_DOWN_AGE_TICKS || defender.hasCustomName() || defender.isPassenger() || defender.isLeashed()) {
                continue;
            }
            var quarry = defender.getHiveIntruderTargetOrNull() != null ? defender.getHiveIntruderTargetOrNull() : defender.getTarget();
            if (isChasingSomethingReachable(defender, now)) {
                continue;
            }
            if (quarry != null) {
                writtenOff.put(quarry.getUUID(), quarry.blockPosition());
            } else {
                // It never took a quarry: write off the intruder it was called up for, or the next wave repeats this.
                var calledFor = CALLED_FOR.get(location);
                var intruderId = calledFor != null ? calledFor.get(id) : null;
                if (intruderId != null && level.getEntity(intruderId) instanceof LivingEntity intruder) {
                    writtenOff.put(intruderId, intruder.blockPosition());
                }
            }
            fielded.remove(id);
            bank(location, defender);
            stood++;
        }
        if (stood > 0) {
            com.alien.Alien.LOGGER.info(
                "Hive at {}: banked {} vent defender(s) that could not reach the intruders.",
                location.centerPos(),
                stood
            );
        }
    }

    /** True while this intruder is written off and has not moved far from where the defenders gave up on it. */
    private static boolean isWrittenOff(HiveLocation location, LivingEntity intruder) {
        var writtenOff = WRITTEN_OFF.get(location);
        if (writtenOff == null) {
            return false;
        }
        var at = writtenOff.get(intruder.getUUID());
        if (at == null) {
            return false;
        }
        if (at.distSqr(intruder.blockPosition()) > WRITE_OFF_RESET_BLOCKS * WRITE_OFF_RESET_BLOCKS) {
            writtenOff.remove(intruder.getUUID());
            return false;
        }
        return true;
    }

    /**
     * A hive that hasn't fielded anyone for {@link #RESCUE_AFTER_TICKS}: if it is in an empress network and has nothing
     * loaded, its whole bank is adopted by the smallest same-strain network hive. Otherwise nothing is done (no new
     * vents); the stuck flag stays set for the dormancy task. One attempt per hive per {@link #RESCUE_AFTER_TICKS}.
     */
    private static void rescueStrandedBank(ServerLevel level, HiveLocation location, List<LivingEntity> intruders, long now) {
        var last = LAST_RESCUE.get(location);
        if (last != null && now - last < RESCUE_AFTER_TICKS) {
            return;
        }
        LAST_RESCUE.put(location, now);

        if (loadedXenomorphs(location) == 0 && adoptIntoNetwork(location) != null) {
            FAILED_TO_FIELD_SINCE.remove(location);
            return;
        }

        // No new vents: the bank keeps trying the hive's own vents every wave, and the stuck flag stays set so the
        // dormancy task can settle a hive whose bank truly can't get out.
    }

    private static int loadedXenomorphs(HiveLocation location) {
        var total = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                total += entry.getValue().size();
            }
        }
        return total;
    }

    /** Moves the whole bank to the smallest same-strain hive in this hive's empress network. Null if not networked. */
    private static @Nullable HiveLocation adoptIntoNetwork(HiveLocation location) {
        var empressId = empressOf(location);
        if (empressId == null) {
            return null;
        }
        HiveLocation smallest = null;
        var smallestPopulation = Integer.MAX_VALUE;
        for (var other : HiveLocationRegistry.INSTANCE.all()) {
            if (other == location || !other.isAlive() || !empressId.equals(empressOf(other))) {
                continue;
            }
            if (!java.util.Objects.equals(other.lineageVariantOrNull(), location.lineageVariantOrNull())) {
                continue; // a reserve only accepts its own strain
            }
            var population = com.alien.common.gameplay.hive.economy.CastePopulation.totalReliableXenomorphPopulation(other);
            if (population < smallestPopulation) {
                smallestPopulation = population;
                smallest = other;
            }
        }
        if (smallest == null) {
            return null;
        }

        var from = location.localReserves();
        var to = smallest.localReserves();
        var moved = 0;
        for (var type : from.identity().getAvailableEntityTypes()) {
            for (var entry = from.removeIdentity(type); entry != null; entry = from.removeIdentity(type)) {
                to.restoreIdentity(entry);
                moved++;
            }
        }
        for (var type : from.getAvailableEntityTypes()) {
            while (from.getCount(type) > 0 && from.trySpawn(type)) {
                if (to.addReturningMember(type, 1)) {
                    moved++;
                } else {
                    from.addReturningMember(type, 1); // refused after all - put it back and stop
                    break;
                }
            }
        }
        if (moved == 0) {
            return null;
        }
        markLineageDirty(location);
        markLineageDirty(smallest);
        Alien.LOGGER.info(
            "Hive at {}: could not deploy its bank, so {} member(s) were adopted by the empress network hive at {}.",
            location.centerPos(),
            moved,
            smallest.centerPos()
        );
        return smallest;
    }

    private static @Nullable UUID empressOf(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        return faction != null && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
            ? lineage.empressId()
            : null;
    }

    /** These mutations run off the defence task, so the lineages must be marked dirty or BLib won't save them. */
    private static void markLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage) {
            lineage.markDirty();
        }
    }

    /** How long a hive must fail to field anyone before it is rescued. Two minutes. */
    private static final long RESCUE_AFTER_TICKS = 20L * 120L;

    private static final Map<HiveLocation, Long> LAST_RESCUE = Collections.synchronizedMap(new WeakHashMap<>());

    private VentDefenseTask() {}

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    public static void run(ServerLevel level, HiveLocation location) {
        var intruders = HiveTerritoryAggroTask.intrudersInTerritory(level, location);
        if (intruders.isEmpty()) {
            EMERGED.remove(location); // incident over - forget the per-intruder tallies
            WRITTEN_OFF.remove(location);
            recallDefenders(level, location);
            return;
        }

        // Something hostile is here, so the quiet clock restarts.
        QUIET_SINCE.remove(location);

        long now = level.getGameTime();
        Long lastWave = LAST_WAVE.get(location);
        if (lastWave != null && now - lastWave < WAVE_COOLDOWN_TICKS) {
            return;
        }

        var emerged = EMERGED.computeIfAbsent(location, $ -> new HashMap<>());
        var presentIds = new HashSet<UUID>();
        for (var intruder : intruders) {
            presentIds.add(intruder.getUUID());
        }
        emerged.keySet().retainAll(presentIds); // an intruder who left/died resets their tally

        withdrawWorkersNearIntruders(level, location, intruders);

        standDownStranded(level, location, now);
        int budget = FIELD_CAP - fieldedAlive(level, location);

        int spawnedThisWave = 0;
        int wantedThisWave = 0;
        for (var intruder : intruders) {
            int target = defenderTarget(level, location, intruder);
            int engaged = countDefendersEngaged(level, location, intruder);
            int already = alreadyEmerged(emerged, intruder.getUUID(), now);
            int need = Math.min(target - engaged, INCIDENT_EMERGE_CAP - already);
            need = Math.min(need, budget - spawnedThisWave); // hive-wide: never more than FIELD_CAP out at once
            if (need <= 0 || isWrittenOff(location, intruder)) {
                continue;
            }
            wantedThisWave += need;

            // Structure or surface vents only: a defender out of a frontier vent pops out in a cave far from the
            // intruder.
            var vents = HiveVents.ventsNear(
                location.ventManager(),
                intruder.blockPosition(),
                VENT_RANGE_CHUNKS,
                v -> location.ventManager().isKind(v, VentKind.STRUCTURE, VentKind.SURFACE)
            );
            if (vents.isEmpty()) {
                continue; // no duct mouth near this intruder - the loaded defenders will have to walk
            }

            // Only the nearest vents, preferring those at the intruder's depth; otherwise a wave deep in the hive came
            // out of surface vents it couldn't get down from.
            vents = nearestUsableVents(vents, intruder.blockPosition());

            int ventIndex = 0;
            int elitesSent = 0; // the guard answers, but does not empty itself for one intruder
            for (int i = 0; i < need; i++) {
                var type = pickReserveType(location, elitesSent);
                if (type == null) {
                    break; // reserves hold no combat-capable adults
                }
                BlockPos emergence = null;
                for (int attempt = 0; attempt < vents.size() && emergence == null; attempt++) {
                    emergence = HiveVents.emergencePosNear(level, vents.get(ventIndex++ % vents.size()));
                }
                if (emergence == null) {
                    break; // every nearby vent mouth is blocked
                }
                var defender = HiveLoadedSpawner.trySpawnFromReserves(level, location, type, emergence);
                if (defender == null) {
                    continue;
                }
                // Point it at its intruder; the aggro sweep only reaches members already on the location's roster.
                if (
                    defender instanceof Xenomorph freshDefender
                        && AlienPredicates.canAcquireTarget(freshDefender, intruder)
                ) {
                    freshDefender.setHiveIntruderTarget(intruder);
                }

                // Remember who was called up so they can be banked again when the incident ends.
                RECALLABLE
                    .computeIfAbsent(location, $ -> Collections.synchronizedSet(new HashSet<>()))
                    .add(defender.getUUID());
                // And who it was called up for, so a defender that never finds a quarry still writes one off.
                CALLED_FOR
                    .computeIfAbsent(location, $ -> new java.util.concurrent.ConcurrentHashMap<>())
                    .put(defender.getUUID(), intruder.getUUID());
                if (isElite(type)) {
                    elitesSent++;
                }
                level.playSound(null, emergence, AlienSoundEvents.BLOCK_RESIN_SPREAD.get(), SoundSource.HOSTILE, 1.0F, 0.8F);
                recordEmergence(emerged, intruder.getUUID(), now);
                spawnedThisWave++;
                // It can still deploy; cleared on the first success so even one defender getting out resets it.
                FAILED_TO_FIELD_SINCE.remove(location);
            }
        }

        // An empty bank isn't a failure to field: nothing is flagged, rescued or logged, but the cooldown is still
        // stamped.
        if (spawnedThisWave == 0 && wantedThisWave > 0 && pickReserveType(location, 0) == null) {
            FAILED_TO_FIELD_SINCE.remove(location);
            LAST_WAVE.put(location, now);
        } else if (spawnedThisWave == 0 && wantedThisWave > 0) {
            // Start the failure clock.
            FAILED_TO_FIELD_SINCE.putIfAbsent(location, now);
            if (hasFailedToFieldSince(location, now, RESCUE_AFTER_TICKS)) {
                rescueStrandedBank(level, location, intruders, now);
            }
            // Stamp the cooldown on failure too, or this logs every tick.
            LAST_WAVE.put(location, now);
            Alien.LOGGER.info(
                // Report the bank count rather than guessing at causes.
                "Hive at {}: wanted {} defender(s) against intruders and could field NONE"
                    + " (bank {} - check reserve contents, vent kinds, and mouth clearance).",
                location.centerPos(),
                wantedThisWave,
                location.localReserves().getReliableCount()
            );
        }

        if (spawnedThisWave > 0) {
            LAST_WAVE.put(location, now);
            // Name the intruders (the first few), so the log says what each wave was for.
            Alien.LOGGER.info(
                "Hive at {}: {} defender(s) emerged from the vents against intruders ({}).",
                location.centerPos(),
                spawnedThisWave,
                describeIntruders(intruders)
            );
        }
    }

    /** Vents within this many blocks of the intruder's height count as being at its depth. */
    private static final int VENT_SAME_DEPTH_BLOCKS = 16;

    /** A wave is dealt across at most this many of the nearest vents. */
    private static final int VENTS_PER_WAVE = 3;

    /** {@code vents} is sorted nearest first; keeps the nearest few, preferring those at the intruder's depth. */
    private static List<BlockPos> nearestUsableVents(List<BlockPos> vents, BlockPos intruderPos) {
        var sameDepth = new java.util.ArrayList<BlockPos>(VENTS_PER_WAVE);

        for (var vent : vents) {
            if (Math.abs(vent.getY() - intruderPos.getY()) <= VENT_SAME_DEPTH_BLOCKS) {
                sameDepth.add(vent);

                if (sameDepth.size() == VENTS_PER_WAVE) {
                    break;
                }
            }
        }

        if (!sameDepth.isEmpty()) {
            return sameDepth;
        }

        return vents.subList(0, Math.min(VENTS_PER_WAVE, vents.size()));
    }

    /** How many intruders the emergence line names before it says "and N more". */
    private static final int INTRUDERS_NAMED_IN_LOG = 3;

    /** {@return the intruders as "type at x, y, z", the first few} For the log only. */
    private static String describeIntruders(List<LivingEntity> intruders) {
        var text = new StringBuilder();
        var named = 0;

        for (var intruder : intruders) {
            if (named >= INTRUDERS_NAMED_IN_LOG) {
                break;
            }

            if (named > 0) {
                text.append("; ");
            }

            text.append(EntityType.getKey(intruder.getType())).append(" at ").append(intruder.blockPosition().toShortString());
            named++;
        }

        if (intruders.size() > named) {
            text.append("; and ").append(intruders.size() - named).append(" more");
        }

        return text.toString();
    }

    /**
     * Full strength for interior intruders; 2/3 for surface intruders unless they're in an active retribution campaign.
     */
    private static int defenderTarget(ServerLevel level, HiveLocation location, LivingEntity intruder) {
        int band = HiveLocationRegistry.INSTANCE.config().surfacePartySurfaceBandBlocks();
        int surfaceY = level.getHeight(
            Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
            intruder.getBlockX(),
            intruder.getBlockZ()
        );
        boolean onSurface = intruder.getY() >= surfaceY - band;
        boolean escalated = intruder instanceof Player player
            && location.attackCampaigns().containsKey(player.getUUID());
        if (onSurface && !escalated) {
            return (DEFENDER_TARGET * 2 + 2) / 3; // 2/3 strength, rounded up
        }
        return DEFENDER_TARGET;
    }

    /**
     * Whether this defender is in a fight it can finish. Measured as progress: a defender that hasn't closed the
     * distance for UNREACHABLE_TARGET_TICKS (and isn't engaged) has its target cleared.
     */
    private static boolean isChasingSomethingReachable(Xenomorph defender, long now) {
        var target = defender.getTarget();

        if (target == null && defender.getHiveIntruderTargetOrNull() == null) {
            return false;
        }

        if (target == null) {
            return true; // Hive intruder duty without a live target - leave that to its own bookkeeping.
        }

        var distanceSqr = defender.distanceToSqr(target);
        var progress = CHASE_PROGRESS.get(defender.getUUID());

        // Already in the fight counts as reachable: a defender in melee (ChaseGiveUp#isEngaged) can't get closer, so it
        // restarts the clock instead.
        if (
            defender instanceof com.alien.common.gameplay.entity.living.alien.Alien alien
                && com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseGiveUp.isEngaged(alien, target)
        ) {
            CHASE_PROGRESS.put(defender.getUUID(), new ChaseProgress(distanceSqr, now));
            return true;
        }

        if (progress == null || distanceSqr < progress.bestDistanceSqr() - CHASE_PROGRESS_EPSILON) {
            CHASE_PROGRESS.put(defender.getUUID(), new ChaseProgress(distanceSqr, now));
            return true;
        }

        if (now - progress.sinceTick() < UNREACHABLE_TARGET_TICKS) {
            return true;
        }

        CHASE_PROGRESS.remove(defender.getUUID());
        defender.setTarget(null);

        return false;
    }

    /** Closest approach a defender has managed to its target, and when it managed it. */
    private record ChaseProgress(
        double bestDistanceSqr,
        long sinceTick
    ) {}

    /** Per-defender chase progress. Weakly held - a dead defender takes its entry with it. */
    private static final java.util.Map<java.util.UUID, ChaseProgress> CHASE_PROGRESS =
        new java.util.WeakHashMap<>();

    /** How long a defender may fail to close on its target before it gives up and banks itself. */
    private static final long UNREACHABLE_TARGET_TICKS = 20L * 30L;

    /** Squared-distance improvement that counts as real progress rather than jitter. */
    private static final double CHASE_PROGRESS_EPSILON = 1.0D;

    /**
     * Workers near an intruder stop working and go into the vents; workers elsewhere carry on. Not when the hive is
     * down to fewer than MIN_DEFENDERS_BEFORE_CONSCRIPTION fighters: then the workers are the defence.
     */
    private static void withdrawWorkersNearIntruders(
        ServerLevel level,
        HiveLocation location,
        List<LivingEntity> intruders
    ) {
        if (intruders.isEmpty() || countFreeDefenders(level, location) < MIN_DEFENDERS_BEFORE_CONSCRIPTION) {
            return;
        }

        for (var entry : location.loadedMembersByType().entrySet()) {
            // Workers only (drones and runners, as the brood bank counts them). Queens, empresses and harbingers are
            // neither defenders nor workers and must keep their targets.
            var type = entry.getKey();
            if (!type.is(AlienEntityTypeTags.DRONES) && !type.is(AlienEntityTypeTags.RUNNERS)) {
                continue;
            }

            for (var uuid : new java.util.ArrayList<>(entry.getValue())) {
                if (
                    !(level.getEntity(uuid) instanceof Xenomorph worker)
                        || !worker.isAlive()
                        || worker.isMarkedForReserveReturn()
                        || worker.partyMembership() != null
                ) {
                    continue;
                }

                if (!isNearAnyIntruder(worker, intruders)) {
                    continue; // Far from the trouble - keep working.
                }

                // A marked returner skips the brood bank's specimen gate, so the player's own are left out here: named,
                // leashed or ridden, held in the world, growth-suppressed or caged (as in recallDefenders). The cage
                // test is the costly one, so it goes last.
                if (
                    worker.hasCustomName()
                        || worker.isPassenger()
                        || worker.isLeashed()
                        || com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(worker)
                        || worker.isPoisoned()
                        || com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(level, worker)
                ) {
                    continue;
                }

                var vent = com.alien.common.gameplay.hive.economy.BroodBankTask
                    .nearestVent(location, worker.blockPosition());

                if (vent == null) {
                    continue;
                }

                worker.setTarget(null);
                worker.markForReserveReturn(level.getGameTime());
                worker.getNavigation().moveTo(vent.getX() + 0.5, vent.getY(), vent.getZ() + 0.5, 1.0);
            }
        }
    }

    private static boolean isNearAnyIntruder(Xenomorph worker, List<LivingEntity> intruders) {
        for (var intruder : intruders) {
            if (worker.distanceToSqr(intruder) <= WORKER_WITHDRAW_RANGE_SQUARED) {
                return true;
            }
        }

        return false;
    }

    /** Fighting-caste members of this hive that are loaded and alive. */
    private static int countFreeDefenders(ServerLevel level, HiveLocation location) {
        var count = 0;

        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!isDefenderCaste(entry.getKey())) {
                continue;
            }

            for (var uuid : entry.getValue()) {
                if (level.getEntity(uuid) instanceof Xenomorph member && member.isAlive()) {
                    count++;
                }
            }
        }

        return count;
    }

    /** How close an intruder must be before a worker abandons its job and heads for a vent. */
    private static final double WORKER_WITHDRAW_RANGE_SQUARED = 16.0D * 16.0D;

    /** Below this many live fighting castes, workers stay out and fight instead of withdrawing. */
    public static final int MIN_DEFENDERS_BEFORE_CONSCRIPTION = 3;

    /**
     * Defenders actually fighting this intruder: members whose {@code getTarget} or {@code getHiveIntruderTargetOrNull}
     * names it. No distance term: a committed defender still running down a corridor shouldn't be replaced.
     */
    private static int countDefendersEngaged(ServerLevel level, HiveLocation location, LivingEntity intruder) {
        int count = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                if (!(level.getEntity(uuid) instanceof net.minecraft.world.entity.Mob member) || !member.isAlive()) {
                    continue;
                }
                if (member.getTarget() == intruder) {
                    count++;
                    continue;
                }
                if (
                    member instanceof Xenomorph xenomorph
                        && xenomorph.getHiveIntruderTargetOrNull() == intruder
                ) {
                    count++;
                }
            }
        }
        return count;
    }

    /** Defenders this intruder has already drawn inside the CURRENT budget window; a stale window reads as zero. */
    private static int alreadyEmerged(Map<UUID, EmergeTally> emerged, UUID intruderId, long now) {
        var tally = emerged.get(intruderId);
        if (tally == null || now - tally.windowStartTick() >= INCIDENT_WINDOW_TICKS) {
            return 0;
        }
        return tally.count();
    }

    /** Charges one defender to this intruder's budget, opening a fresh window if the last one has run out. */
    private static void recordEmergence(Map<UUID, EmergeTally> emerged, UUID intruderId, long now) {
        var tally = emerged.get(intruderId);
        if (tally == null || now - tally.windowStartTick() >= INCIDENT_WINDOW_TICKS) {
            emerged.put(intruderId, new EmergeTally(1, now));
            return;
        }
        emerged.put(intruderId, new EmergeTally(tally.count() + 1, tally.windowStartTick()));
    }

    /**
     * The best combat-capable reserve type the hive can field: the queen's guard first, then the line, then workers.
     * {@code elitesAlreadySent} caps how much of the guard any single incident can consume.
     */
    @Nullable
    private static EntityType<?> pickReserveType(HiveLocation location, int elitesAlreadySent) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            return null;
        }
        for (var caste : DRAW_ORDER) {
            // Praetorians and crushers are rare: a couple answer the alarm, not the whole guard.
            if (ELITE_CASTES.contains(caste) && elitesAlreadySent >= ELITE_DEFENDER_CAP) {
                continue;
            }
            var type = CasteResolver.entityTypeForCaste(variant, caste);
            // getReliableCount, not getCount: getCount is the abstract bank only and misses the identity list.
            if (type != null && location.localReserves().getReliableCount(type) > 0) {
                return type;
            }
        }
        return null;
    }

    /** Is this entity type one of the queen's guard? */
    private static boolean isElite(EntityType<?> type) {
        for (var caste : ELITE_CASTES) {
            if (type.is(caste)) {
                return true;
            }
        }
        return false;
    }
}
