package com.alien.common.gameplay.hive.war;

import com.alien.Alien;
import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.config.BuildFreeMode;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.economy.CasteResolver;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.gameplay.hive.vent.HiveVents;
import com.alien.common.gameplay.hive.vent.VentKind;
import com.alien.common.gameplay.hive.vent.VentPlacement;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Build-free invasions, per the owner's spec: a hive sends a party of warriors, prowlers, spitters and runners (at most
 * {@link #MAX_PARTY}) at a rival hive of about its own size. The runners open an INVADER vent in a chunk on the rival's
 * border nearest the invader; that buys the chunk (a beachhead, paid in the invader's biomass) and starts the war. The
 * fighting itself is the ordinary hive war ({@link AlienTerritoryWarSystem}).
 * <ul>
 * <li>Who: two build-free hives of different lineages, centres at most {@code buildFreeInvasionReachChunks} apart.</li>
 * <li>When: the target has 80% to 115% of the invader's members (not a new hive it would crush, not one that would wipe
 * it out), neither is at war, the pair has had no invasion for 3 days (either way), and the invader holds fewer than
 * {@code buildFreeInvasionBeachheadChunks} beachheads in that rival's ground (0 turns invasions off).</li>
 * <li>Counter-invasion: a defender that wins the war takes its beachheads back and may then invade the attacker without
 * the size check.</li>
 * </ul>
 * The party travels on paper and lands when its beachhead chunk is loaded, since a vent can only be opened in a loaded
 * chunk. One that can't land within 3 days of arriving is called off and its members stay in the bank. Nothing is taken
 * from the bank until it lands.
 */
public final class InvasionDispatch {

    private InvasionDispatch() {}

    /** Each hive considers invading once per this many ticks (staggered by hive). */
    private static final long CHECK_INTERVAL_TICKS = 1200L;

    /** How often {@link #tick} is called; each hive's check falls inside one such window per interval. */
    private static final long CALL_INTERVAL_TICKS = 100L;

    /** 3 Minecraft days between invasions of the same pair, either way. */
    public static final long PAIR_COOLDOWN_TICKS = 3L * 24000L;

    /** Most members one invasion sends. */
    public static final int MAX_PARTY = 20;

    /** Runners sent first: they open the vent. */
    private static final int RUNNERS = 2;

    /** Fewest fighters (warriors, prowlers, spitters) worth sending. */
    private static final int MIN_FIGHTERS = 3;

    /** A hive smaller than this doesn't invade. */
    private static final int MIN_MEMBERS = 10;

    /** Travel time per chunk of distance, and the least any trip takes. */
    private static final long TICKS_PER_CHUNK = 200L;

    private static final long MIN_TRAVEL_TICKS = 600L;

    /** How long an arrived party may wait for its beachhead to load before it is called off. */
    private static final long LANDING_WINDOW_TICKS = 3L * 24000L;

    private static final List<TagKey<EntityType<?>>> FIGHTERS = List.of(
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.SPITTERS
    );

    /** Runs on the registry's dispatch cadence ({@link #CALL_INTERVAL_TICKS}). */
    public static void tick(MinecraftServer server) {
        var now = server.overworld().getGameTime();
        for (var location : new ArrayList<>(HiveLocationRegistry.INSTANCE.all())) {
            if (!location.isAlive() || !BuildFreeMode.isEnabled(location) || location.isEndStyleHive()) {
                continue;
            }
            var state = location.invasion();
            pruneLostBeachheads(location, state);
            if (state.pending() != null) {
                tryLand(server, location, state, now);
                continue;
            }
            var phase = Math.floorMod(now + location.id().value().hashCode(), CHECK_INTERVAL_TICKS);
            if (phase < CALL_INTERVAL_TICKS) {
                tryDispatch(server, location, state, now);
            }
        }
    }

    // ---- Dispatch ----

    private static void tryDispatch(MinecraftServer server, HiveLocation invader, InvasionState state, long now) {
        var config = HiveLocationRegistry.INSTANCE.config();
        var beachheadCap = BuildFreeMode.invasionBeachheadChunks();
        if (beachheadCap <= 0 || invader.isAtWar() || !invader.reproductiveEstablished()) {
            return;
        }
        var level = server.getLevel(invader.dimension());
        if (level == null) {
            return;
        }
        var ours = CastePopulation.totalTrackedPopulation(invader);
        if (ours < MIN_MEMBERS) {
            return;
        }
        var reach = Math.max(0, config.buildFreeInvasionReachChunks());
        var cost = Math.max(0, config.buildFreeInvasionClaimBiomassCost());
        if (invader.biomass() < cost) {
            return;
        }

        var centre = new ChunkPos(invader.centerPos());
        HiveLocation target = null;
        var targetDistance = Integer.MAX_VALUE;
        var counter = false;
        for (var candidate : HiveLocationRegistry.INSTANCE.all()) {
            if (
                candidate == invader
                    || !candidate.isAlive()
                    || !candidate.dimension().equals(invader.dimension())
                    || !BuildFreeMode.isEnabled(candidate)
                    || candidate.isEndStyleHive()
                    || candidate.lineageFactionId().equals(invader.lineageFactionId())
                    || candidate.isAtWar()
                    || invader.pendingWars().containsKey(candidate.id().value())
            ) {
                continue;
            }
            var distance = chebyshev(centre, new ChunkPos(candidate.centerPos()));
            if (distance > reach || distance >= targetDistance) {
                continue;
            }
            var otherId = candidate.id().value();
            if (
                now - state.lastInvasionWith(otherId) < PAIR_COOLDOWN_TICKS
                    || now - candidate.invasion().lastInvasionWith(invader.id().value()) < PAIR_COOLDOWN_TICKS
            ) {
                continue;
            }
            if (state.beachheadsIn(otherId) >= beachheadCap) {
                continue;
            }
            var isCounter = state.counterRights().contains(otherId);
            if (!isCounter) {
                // A winnable fight: the target holds 80% to 115% of our members.
                var theirs = CastePopulation.totalTrackedPopulation(candidate);
                if (theirs * 100L < ours * 80L || theirs * 100L > ours * 115L) {
                    continue;
                }
            }
            target = candidate;
            targetDistance = distance;
            counter = isCounter;
        }
        if (target == null) {
            return;
        }

        var beachhead = pickBeachhead(invader, target);
        if (beachhead == null) {
            return;
        }
        var plan = planParty(invader);
        if (plan == null) {
            return;
        }

        var travel = Math.max(MIN_TRAVEL_TICKS, chebyshev(centre, beachhead) * TICKS_PER_CHUNK);
        var arrival = now + travel;
        state.setPending(
            new InvasionState.Pending(
                target.id().value(),
                beachhead.toLong(),
                arrival,
                arrival + LANDING_WINDOW_TICKS,
                plan,
                counter
            )
        );
        // The cooldown runs from dispatch, written to both sides.
        state.recordInvasionWith(target.id().value(), now);
        target.invasion().recordInvasionWith(invader.id().value(), now);
        if (counter) {
            state.counterRights().remove(target.id().value());
        }
        markLineageDirty(invader);
        markLineageDirty(target);
        Alien.LOGGER.info(
            "Invasion: hive {} sent {} toward {} (beachhead chunk [{}, {}]){}",
            invader.id(),
            plan,
            target.id(),
            beachhead.x,
            beachhead.z,
            counter ? " - a counter-invasion" : ""
        );
    }

    /**
     * The target's claimed chunk on its border (next to ground it doesn't own) nearest the invader's centre. Never its
     * centre chunk, nor one that is already somebody's beachhead.
     */
    private static @Nullable ChunkPos pickBeachhead(HiveLocation invader, HiveLocation target) {
        var from = new ChunkPos(invader.centerPos());
        var targetCentre = new ChunkPos(target.centerPos());
        ChunkPos best = null;
        var bestDistance = Integer.MAX_VALUE;
        for (var chunk : target.claimedChunks()) {
            if (chunk.equals(targetCentre) || invader.invasion().beachheads().containsKey(chunk.toLong())) {
                continue;
            }
            var border = !target.claimedChunks().contains(new ChunkPos(chunk.x + 1, chunk.z))
                || !target.claimedChunks().contains(new ChunkPos(chunk.x - 1, chunk.z))
                || !target.claimedChunks().contains(new ChunkPos(chunk.x, chunk.z + 1))
                || !target.claimedChunks().contains(new ChunkPos(chunk.x, chunk.z - 1));
            if (!border) {
                continue;
            }
            var distance = chebyshev(from, chunk);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = chunk;
            }
        }
        return best;
    }

    /**
     * Up to {@link #RUNNERS} runners, then warriors, prowlers and spitters in turn, to {@link #MAX_PARTY} in all, from
     * what the bank holds now. Null when there is no runner or too few fighters.
     */
    private static @Nullable Map<ResourceLocation, Integer> planParty(HiveLocation invader) {
        var variant = invader.lineageVariantOrNull();
        if (variant == null) {
            return null;
        }
        var reserves = invader.localReserves();
        var plan = new LinkedHashMap<ResourceLocation, Integer>();

        var runnerType = CasteResolver.entityTypeForCaste(variant, AlienEntityTypeTags.RUNNERS);
        var runners = runnerType == null ? 0 : Math.min(RUNNERS, reserves.getReliableCount(runnerType));
        if (runners <= 0) {
            return null; // no runner, no vent
        }
        plan.put(BuiltInRegistries.ENTITY_TYPE.getKey(runnerType), runners);

        var types = new ArrayList<EntityType<?>>();
        var left = new ArrayList<Integer>();
        for (var caste : FIGHTERS) {
            var type = CasteResolver.entityTypeForCaste(variant, caste);
            if (type != null && reserves.getReliableCount(type) > 0) {
                types.add(type);
                left.add(reserves.getReliableCount(type));
            }
        }
        var counts = new int[types.size()];
        var fighters = 0;
        var room = MAX_PARTY - runners;
        var progress = true;
        while (fighters < room && progress) {
            progress = false;
            for (var i = 0; i < types.size() && fighters < room; i++) {
                if (counts[i] < left.get(i)) {
                    counts[i]++;
                    fighters++;
                    progress = true;
                }
            }
        }
        if (fighters < MIN_FIGHTERS) {
            return null;
        }
        for (var i = 0; i < types.size(); i++) {
            if (counts[i] > 0) {
                plan.put(BuiltInRegistries.ENTITY_TYPE.getKey(types.get(i)), counts[i]);
            }
        }
        return plan;
    }

    // ---- Landing ----

    private static void tryLand(MinecraftServer server, HiveLocation invader, InvasionState state, long now) {
        var pending = state.pending();
        if (pending == null || now < pending.arrivalTick()) {
            return;
        }
        var target = liveLocation(pending.targetId());
        if (target == null) {
            callOff(invader, state, "its target is gone");
            return;
        }
        if (now > pending.expiresTick()) {
            callOff(invader, state, "its beachhead never loaded");
            return;
        }
        // No invasion while either side is at war (a border war may have started while it travelled).
        if (invader.isAtWar() || target.isAtWar()) {
            callOff(invader, state, "a war broke out");
            return;
        }
        var level = server.getLevel(invader.dimension());
        var chunk = new ChunkPos(pending.chunk());
        if (
            level == null || !level.hasChunk(chunk.x, chunk.z) || !level.isPositionEntityTicking(
                chunk.getMiddleBlockPosition(target.centerPos().getY())
            )
        ) {
            return; // wait for someone to be near enough
        }
        var owner = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunk);
        if (owner != target) {
            callOff(invader, state, "the beachhead chunk changed hands");
            return;
        }
        var cost = Math.max(0, HiveLocationRegistry.INSTANCE.config().buildFreeInvasionClaimBiomassCost());
        if (invader.biomass() < cost) {
            callOff(invader, state, "it can't pay for the beachhead");
            return;
        }

        var variant = invader.lineageVariantOrNull();
        var runnerType = variant == null ? null : CasteResolver.entityTypeForCaste(variant, AlienEntityTypeTags.RUNNERS);
        if (runnerType == null || !invader.localReserves().canSpawn(runnerType)) {
            callOff(invader, state, "no runner is left to open the vent");
            return;
        }

        var ventPos = ventSpot(level, target, chunk);
        if (ventPos == null) {
            return; // nowhere to open a vent yet (an unloaded neighbour, say); try again next pass
        }

        // The beachhead: paid for, taken off the defender and claimed for the invader. The vent goes in after the
        // transfer, so the party's spawns join the invader, not the defender who owned the chunk.
        invader.setBiomass(invader.biomass() - cost);
        HiveLocationClaims.release(level, target, chunk);
        HiveLocationClaims.claim(level, invader, chunk, now);
        VentPlacement.place(level, ventPos, AlienVariantTypes.getFor(variant), VentKind.INVADER, invader);
        state.beachheads().put(chunk.toLong(), target.id().value());
        state.setPending(null);

        var exit = HiveVents.emergencePosNear(level, ventPos);
        var spawnAt = exit != null ? exit : ventPos.above();
        var spawned = 0;
        for (var entry : pending.plan().entrySet()) {
            var type = BuiltInRegistries.ENTITY_TYPE.getOptional(entry.getKey()).orElse(null);
            if (type == null) {
                continue;
            }
            for (var i = 0; i < entry.getValue(); i++) {
                var member = HiveLoadedSpawner.trySpawnFromReserves(level, invader, type, spawnAt);
                if (member == null) {
                    break; // that caste ran out (or the loaded ceiling is reached)
                }
                spawned++;
                if (member instanceof Mob mob) {
                    var foe = nearestDefender(level, target, mob);
                    if (foe != null) {
                        mob.setTarget(foe);
                    }
                }
            }
        }

        // The vent is the declaration.
        AlienTerritoryWarSystem.declareInvasionWar(level, invader, target);
        markLineageDirty(invader);
        markLineageDirty(target);
        Alien.LOGGER.info(
            "Invasion: hive {} opened a vent at {} in {}'s ground with {} member(s) - war.",
            invader.id(),
            ventPos,
            target.id(),
            spawned
        );
    }

    /**
     * An open cell in the beachhead chunk to put the vent in, resting on solid ground: the defender's floor at the
     * chunk's middle, or a few columns around it.
     */
    private static @Nullable BlockPos ventSpot(ServerLevel level, HiveLocation target, ChunkPos chunk) {
        int[][] probes = { { 0, 0 }, { -3, 0 }, { 3, 0 }, { 0, -3 }, { 0, 3 }, { -5, -5 }, { 5, 5 }, { -5, 5 }, { 5, -5 } };
        for (var probe : probes) {
            var x = chunk.getMiddleBlockX() + probe[0];
            var z = chunk.getMiddleBlockZ() + probe[1];
            var floor = target.standingFloorY(level, x, z);
            if (floor == HiveLocation.NO_GROUND) {
                continue;
            }
            var pos = new BlockPos(x, floor + 1, z);
            if (VentPlacement.isOpen(level, pos) && VentPlacement.restsOnSolidFace(level, pos)) {
                return pos;
            }
        }
        return null;
    }

    private static @Nullable net.minecraft.world.entity.LivingEntity nearestDefender(ServerLevel level, HiveLocation target, Mob from) {
        net.minecraft.world.entity.LivingEntity best = null;
        var bestDistance = Double.MAX_VALUE;
        for (var candidate : level.getEntitiesOfClass(Mob.class, from.getBoundingBox().inflate(32.0))) {
            if (!candidate.isAlive() || !candidate.getType().is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }
            var ids = Alien.MOD.factions().getFactionIds(candidate.getUUID());
            if (!ids.contains(target.id().value())) {
                continue;
            }
            var distance = candidate.distanceToSqr(from);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = candidate;
            }
        }
        return best;
    }

    private static void callOff(HiveLocation invader, InvasionState state, String why) {
        var pending = state.pending();
        state.setPending(null);
        markLineageDirty(invader);
        Alien.LOGGER.info(
            "Invasion: hive {} called off its invasion of {} - {}.",
            invader.id(),
            pending == null ? "?" : pending.targetId(),
            why
        );
    }

    // ---- After the war ----

    /**
     * Called when a war between two hives ends. A defender that won takes back every beachhead the loser took from it
     * and earns the right to invade back. An invader that won keeps its beachheads; a draw leaves them as they are.
     */
    public static void onWarConcluded(
        @Nullable ServerLevel level,
        HiveLocation first,
        @Nullable HiveLocation second,
        @Nullable ResourceLocation victorId
    ) {
        if (second == null || victorId == null || level == null) {
            return;
        }
        if (victorId.equals(first.id().value())) {
            reclaim(level, first, second);
        } else if (victorId.equals(second.id().value())) {
            reclaim(level, second, first);
        }
    }

    /** {@code winner} takes back the beachheads {@code loser} held in its ground. */
    private static void reclaim(ServerLevel level, HiveLocation winner, HiveLocation loser) {
        var winnerId = winner.id().value();
        var heads = loser.invasion().beachheads();
        var taken = 0;
        for (var entry : new ArrayList<>(heads.entrySet())) {
            if (!entry.getValue().equals(winnerId)) {
                continue;
            }
            heads.remove(entry.getKey());
            var chunk = new ChunkPos(entry.getKey());
            if (loser.claimedChunks().contains(chunk)) {
                HiveLocationClaims.release(level, loser, chunk);
            }
            if (winner.isAlive() && HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunk) == null) {
                HiveLocationClaims.claim(level, winner, chunk, level.getGameTime());
            }
            taken++;
        }
        if (taken > 0) {
            winner.invasion().counterRights().add(loser.id().value());
            markLineageDirty(winner);
            markLineageDirty(loser);
            Alien.LOGGER.info(
                "Invasion: hive {} won back {} beachhead chunk(s) from {} and may invade it in return.",
                winner.id(),
                taken,
                loser.id()
            );
        }
    }

    /** Drops beachheads the hive no longer claims (lost some other way), so they don't count against its cap. */
    private static void pruneLostBeachheads(HiveLocation location, InvasionState state) {
        if (state.beachheads().isEmpty()) {
            return;
        }
        state.beachheads().keySet().removeIf(packed -> !location.claimedChunks().contains(new ChunkPos(packed)));
    }

    // ---- Helpers ----

    private static int chebyshev(ChunkPos a, ChunkPos b) {
        return Math.max(Math.abs(a.x - b.x), Math.abs(a.z - b.z));
    }

    private static @Nullable HiveLocation liveLocation(ResourceLocation id) {
        if (!HiveLocationIds.isHiveLocationId(id)) {
            return null;
        }
        var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(id));
        return location != null && location.isAlive() ? location : null;
    }

    private static void markLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            lineage.markDirty();
        }
    }
}
