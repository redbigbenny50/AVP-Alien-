package com.alien.common.gameplay.hive.spawning;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.AlienSpawning;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.location.HiveLocationSpacing;
import com.alien.common.gameplay.hive.policy.HivePolicies;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

public final class HiveLoadedSpawner {

    /**
     * When true, per-pass spawn summaries and skip reasons are logged. Toggled by {@code /avp hive debug log_spawns}.
     */
    public static boolean DEBUG_SPAWN_REJECTS = false;

    /** When true, also logs every out-of-slab position rejection (very noisy). No command sets it; flip it in code. */
    public static boolean DEBUG_SPAWN_REJECTS_VERBOSE = false;

    private static final int MIN_DISTANCE_FROM_PLAYER_BLOCKS = 24;

    private static final int MAX_DISTANCE_FROM_PLAYER_BLOCKS = 96;

    private static final int PLAYER_CHUNK_RANGE = MAX_DISTANCE_FROM_PLAYER_BLOCKS / 16;

    private HiveLoadedSpawner() {}

    public static void scanAndSpawn(MinecraftServer server) {
        var config = HiveLocationRegistry.INSTANCE.config();

        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (!location.isAlive() || location.isInhibited()) {
                continue; // inhibited (severed contained-breeder) locations spawn nothing
            }
            if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                // End-style: no ambient spawning. The bank pays out only through worker deployment (EndHiveTickTask)
                // and vent defence, so idle ambience never drains it into scenery.
                continue;
            }
            // Founding lockout: until the queen commits (resin floor + ovipositor), a queen-founded hive spawns
            // nothing, so no xenos appear before there are eggs. Queenless hives are unaffected.
            if (location.founderId() != null && !location.reproductiveEstablished()) {
                if (DEBUG_SPAWN_REJECTS) {
                    com.alien.Alien.LOGGER.info("[hive-spawn] {} skipped: founding (not yet reproductive)", location.id());
                }
                continue;
            }
            if (location.isInCombatRespite()) {
                if (DEBUG_SPAWN_REJECTS) {
                    com.alien.Alien.LOGGER.info("[hive-spawn] {} skipped: in combat respite", location.id());
                }
                continue;
            }

            var level = server.getLevel(location.dimension());
            if (level == null) {
                continue;
            }

            var loadedCount = countLoadedXenomorphs(location);
            // Build-free raises the ambient ceiling (hiveSpawnerMinimumLoadedXenomorphs is a maximum despite its name),
            // since a whole building is far larger than a chamber cluster. Parties, raids and vent defenders spawn on
            // top of it.
            var loadedCap = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
                ? config.buildFreeActiveXenomorphs()
                : config.hiveSpawnerMinimumLoadedXenomorphs();
            if (loadedCount >= loadedCap) {
                if (DEBUG_SPAWN_REJECTS) {
                    com.alien.Alien.LOGGER.info(
                        "[hive-spawn] {} skipped: at loaded cap ({} >= {})",
                        location.id(),
                        loadedCount,
                        loadedCap
                    );
                }
                continue;
            }

            var players = nearbyPlayers(level, location);
            if (players.isEmpty()) {
                if (DEBUG_SPAWN_REJECTS) {
                    com.alien.Alien.LOGGER.info(
                        "[hive-spawn] {} skipped: no players within boss-bar radius",
                        location.id()
                    );
                }
                continue;
            }

            var spawned = 0;
            var attempts = 0;
            while (
                loadedCount + spawned < loadedCap
                    && spawned < config.hiveSpawnerMaxSpawnsPerLocation()
                    && attempts < config.hiveSpawnerMaxSpawnAttemptsPerLocation()
            ) {
                attempts++;

                var entity = trySpawnLocalReserve(level, location, players);
                if (entity != null) {
                    spawned++;
                }
            }

            // Summary only when a pass could not place everything it wanted; attempts above spawned means positions
            // were rejected.
            if (DEBUG_SPAWN_REJECTS && attempts > 0 && spawned < config.hiveSpawnerMaxSpawnsPerLocation()) {
                com.alien.Alien.LOGGER.info(
                    "[hive-spawn] {} pass: {} attempts, {} spawned, {} rejected (loaded={}, target={})",
                    location.id(),
                    attempts,
                    spawned,
                    attempts - spawned,
                    loadedCount,
                    loadedCap
                );
            }
        }
    }

    private static int countLoadedXenomorphs(HiveLocation location) {
        var count = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                count += entry.getValue().size();
            }
        }
        return count;
    }

    private static List<ServerPlayer> nearbyPlayers(ServerLevel level, HiveLocation location) {
        var radius = HiveLocationRegistry.INSTANCE.config().bossBarDisplayRadiusBlocks();
        var radiusSqr = (double) radius * radius;
        // Creative and spectator players count here: this is presence, not threat. Without them a hive watched only by
        // such a player never spawned or built. Threat paths (dwell, campaigns, kill ledger, siege damage, setTarget)
        // still ignore them.
        return level.players()
            .stream()
            .filter(player -> player.blockPosition().distSqr(location.centerPos()) <= radiusSqr)
            .toList();
    }

    private static @Nullable Entity trySpawnLocalReserve(
        ServerLevel level,
        HiveLocation location,
        List<ServerPlayer> players
    ) {
        var type = pickWeightedReserveType(level, location);
        if (type == null) {
            return null;
        }

        var player = players.get(level.random.nextInt(players.size()));
        var pos = pickSpawnPosition(level, location, player, type);
        if (pos == null) {
            return null;
        }

        var spawnType = type.is(AlienEntityTypeTags.QUEENS) ? MobSpawnType.MOB_SUMMONED : MobSpawnType.NATURAL;
        return trySpawnFromReserves(level, location, type, pos, spawnType);
    }

    /**
     * Gives a freshly materialised member the genes of the royal currently seated in this hive. Only a royal with an
     * ovipositor counts; with none, the member arrives without genes.
     */
    private static void applySeatedRoyalGenes(ServerLevel level, HiveLocation location, Entity entity) {
        if (!(entity instanceof com.alien.common.gameplay.entity.living.alien.Alien alien)) {
            return;
        }

        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.QUEENS)) {
                continue;
            }

            for (var uuid : entry.getValue()) {
                if (
                    level.getEntity(uuid) instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer royal
                        && royal.asEntity().isAlive()
                        && royal.hasOvipositor()
                ) {
                    switch (royal.getGeneManager()) {
                        case com.alien.compatibility.avp_human.GeneManagerProxy.EMPTY ignored -> { /* NO-OP */ }
                        case com.alien.compatibility.avp_human.GeneManagerProxy.Wrapper wrapper ->
                            wrapper.transfer(alien.getGeneManager(), false);
                    }

                    return;
                }
            }
        }
    }

    /**
     * Loaded xenomorphs at or above which the bank releases no more non-royals. Matches CryForHelpListener's ceiling
     * (60).
     */
    private static final int LOADED_DRAW_CEILING = 60;

    private static boolean isExemptFromDrawCeiling(EntityType<?> type) {
        return type.is(AlienEntityTypeTags.QUEENS)
            || type.is(AlienEntityTypeTags.EMPRESSES)
            || type.is(AlienEntityTypeTags.HARBINGERS);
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

    public static @Nullable Entity trySpawnFromReserves(
        ServerLevel level,
        HiveLocation location,
        EntityType<?> type,
        BlockPos pos
    ) {
        return trySpawnFromReserves(level, location, type, pos, MobSpawnType.MOB_SUMMONED);
    }

    /**
     * The general reserve door: draws from the abstract bank as well as the identity list (unlike
     * {@link #trySpawnIdentityReserve}), so defence paths can reach a bought population. {@code Alien.finalizeSpawn}
     * already debits the bank for spawns inside a claimed chunk, so the bank total is compared before and after and the
     * debit is only made here when finalizeSpawn did not.
     */
    public static @Nullable Entity trySpawnFromReserves(
        ServerLevel level,
        HiveLocation location,
        EntityType<?> type,
        BlockPos pos,
        MobSpawnType spawnType
    ) {
        // Backstop for every reserve draw: no non-royal leaves the bank while the hive already has LOADED_DRAW_CEILING
        // xenomorphs loaded. Royals and the harbinger are exempt (succession, sanctum reveal). Callers treat null as
        // "no supply".
        if (!isExemptFromDrawCeiling(type) && loadedXenomorphs(location) >= LOADED_DRAW_CEILING) {
            return null;
        }

        var restored = trySpawnIdentityReserve(level, location, type, pos);
        if (restored != null) {
            ReserveSpawnUtil.markSpawnedFromReserves(restored);
            return restored;
        }

        if (!location.localReserves().canSpawn(type)) {
            return null;
        }

        var bankBefore = location.localReserves().getCount();
        // The seated royal's genes are applied below; tell finalizeSpawn not to add the leader's on top.
        Entity entity;
        ReserveSpawnUtil.setSeatedRoyalGenesPending(true);
        try {
            entity = type.spawn(level, pos, spawnType);
        } finally {
            ReserveSpawnUtil.setSeatedRoyalGenesPending(false);
        }
        if (entity == null) {
            return null;
        }

        // A member materialising from the abstract bank is born now, so it takes the seated royal's genes. Host-born
        // members bank as identity entries and restore their own genes from NBT instead (see
        // HiveIdentityReserveUnloadHandler).
        applySeatedRoyalGenes(level, location, entity);

        if (location.localReserves().getCount() >= bankBefore) {
            // finalizeSpawn did not take it (outside this location's claim, or a brood wildcard draw), so pay for it,
            // mature it and add it to the roster here.
            location.localReserves().trySpawn(type);
            ReserveSpawnUtil.markSpawnedFromReserves(entity);
            if (type.is(AlienEntityTypeTags.XENOMORPHS)) {
                LocationMembership.join(location, entity);
            }
        }

        if (entity instanceof Queen queen && location.founderId() == null) {
            location.setFounderId(queen.getUUID());
        }
        return entity;
    }

    /**
     * Draws only from the identity list (whole saved entities); returns null if it holds none of this type. Most
     * callers want {@link #trySpawnFromReserves}.
     */
    public static @Nullable Entity trySpawnIdentityReserve(
        ServerLevel level,
        HiveLocation location,
        EntityType<?> type,
        BlockPos pos
    ) {
        var entry = location.localReserves().removeIdentity(type);
        if (entry == null) {
            return null;
        }

        if (level.getEntity(entry.uuid()) != null) {
            com.alien.Alien.LOGGER.warn(
                "Hive: discarded duplicate identity reserve {} ({}) because an entity with that UUID is already loaded.",
                entry.uuid(),
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(type)
            );
            return null;
        }

        var entity = entry.createEntity(level);
        if (entity == null || !entity.getType().equals(type)) {
            com.alien.Alien.LOGGER.warn(
                "Hive: discarded invalid identity reserve {} ({}) because it could not be restored.",
                entry.uuid(),
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(type)
            );
            return null;
        }

        entity.moveTo(
            pos.getX() + 0.5,
            pos.getY(),
            pos.getZ() + 0.5,
            level.random.nextFloat() * 360.0F,
            0.0F
        );
        if (!level.addFreshEntity(entity)) {
            location.localReserves().restoreIdentity(entry);
            return null;
        }

        LocationMembership.join(location, entity);
        if (entity instanceof Queen queen && location.founderId() == null) {
            location.setFounderId(queen.getUUID());
        }
        return entity;
    }

    /**
     * Whether the ambient spawner may put a banked queen on the throne: the same gates QueenSuccessionTask keeps. An
     * established hive is left to that task outright (it also waits for the players to leave). Otherwise the seat must
     * be empty (founderId: the real queen may only be unloaded), not held for a captive's rescue, not barred by a war,
     * not irradiated (never regrows a queen) and not in an End-style dimension (the regent praetorian rules there).
     */
    private static boolean mayReleaseBankedQueen(ServerLevel level, HiveLocation location) {
        return !location.reproductiveEstablished()
            && location.founderId() == null
            && location.rescueCampaign() == null
            && !com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(location)
            && !com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem.isExcludedFromQueenReplacement(location)
            && !com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(level);
    }

    private static @Nullable EntityType<?> pickWeightedReserveType(ServerLevel level, HiveLocation location) {
        var reserves = location.localReserves();
        var loadedQueenCount = CastePopulation.countLoadedCaste(location, AlienEntityTypeTags.QUEENS);
        var loadedHarbingerCount = CastePopulation.countLoadedCaste(location, AlienEntityTypeTags.HARBINGERS);
        var queenMayRise = loadedQueenCount <= 0 && mayReleaseBankedQueen(level, location);
        if (queenMayRise) {
            for (var type : reserves.getReliableAvailableEntityTypes()) {
                if (type.is(AlienEntityTypeTags.QUEENS)) {
                    return type;
                }
            }
        }

        var weightedTypes = new ArrayList<WeightedType>();
        var totalWeight = 0;

        for (var type : reserves.getReliableAvailableEntityTypes()) {
            if (!type.is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }
            if (type.is(AlienEntityTypeTags.QUEENS) && !queenMayRise) {
                continue;
            }
            if (type.is(AlienEntityTypeTags.HARBINGERS) && loadedHarbingerCount > 0) {
                continue;
            }
            // Workers stay banked while the hive is under attack and soldiers remain; otherwise BroodBankTask banks a
            // drone and this spawns it straight back out every tick. Once the soldiers are spent, the workers pour out
            // as the last stand.
            if (
                (type.is(AlienEntityTypeTags.DRONES) || type.is(AlienEntityTypeTags.RUNNERS))
                    && com.alien.common.gameplay.hive.economy.BroodBankTask.isSuppressingWorkers(level, location)
            ) {
                continue;
            }

            var reserveCount = reserves.getReliableCount(type);
            var weight = weightFor(type) * Math.max(1, reserveCount);
            if (weight <= 0) {
                continue;
            }

            weightedTypes.add(new WeightedType(type, weight));
            totalWeight += weight;
        }

        if (weightedTypes.isEmpty() || totalWeight <= 0) {
            return null;
        }

        var roll = level.random.nextInt(totalWeight);
        for (var weightedType : weightedTypes) {
            roll -= weightedType.weight();
            if (roll < 0) {
                return weightedType.type();
            }
        }

        return weightedTypes.get(weightedTypes.size() - 1).type();
    }

    private static int weightFor(EntityType<?> type) {
        if (
            type.is(AlienEntityTypeTags.CHESTBURSTERS)
                || type.is(AlienEntityTypeTags.ADOLESCENTS)
                || type.is(AlienEntityTypeTags.BURSTERS)
        ) {
            return 14;
        }
        if (type.is(AlienEntityTypeTags.DRONES) || type.is(AlienEntityTypeTags.RUNNERS)) {
            return 12;
        }
        if (
            type.is(AlienEntityTypeTags.WARRIORS)
                || type.is(AlienEntityTypeTags.PROWLERS)
                || type.is(AlienEntityTypeTags.SPITTERS)
        ) {
            return 8;
        }
        // Carriers never materialise in-hive: each arms a 6-facehugger payload, so in-hive spawns flooded the queen
        // with huggers. Raids (RaidDispatch) still field them from the same reserves.
        if (type.is(AlienEntityTypeTags.CARRIERS)) {
            return 0;
        }
        if (
            type.is(AlienEntityTypeTags.RAVAGERS)
                || type.is(AlienEntityTypeTags.RAZOR_CLAWS)
                || type.is(AlienEntityTypeTags.PREDALIENS)
                || type.is(AlienEntityTypeTags.CHRYSALISES)
        ) {
            return 3;
        }
        return 1;
    }

    private static @Nullable BlockPos pickSpawnPosition(
        ServerLevel level,
        HiveLocation location,
        ServerPlayer player,
        EntityType<?> type
    ) {
        var candidateChunks = candidateChunks(location, player, requiresCoreSpawn(type));
        if (candidateChunks.isEmpty()) {
            return null;
        }

        for (var attempt = 0; attempt < 8; attempt++) {
            var chunk = candidateChunks.get(level.random.nextInt(candidateChunks.size()));
            var x = chunk.x * 16 + level.random.nextInt(16);
            var z = chunk.z * 16 + level.random.nextInt(16);
            // Anchor spawns to the hive's slab band, not the player's Y, so players far above or below aren't swarmed
            // at their own level. Clamped to world height.
            var slabSpan = Math.max(1, location.hiveCeilingY() - location.hiveFloorY());
            var baseY = location.hiveFloorY() + level.random.nextInt(slabSpan);

            for (var dy = -8; dy <= 8; dy++) {
                var y = Math.clamp(baseY + dy, level.getMinBuildHeight() + 1, level.getMaxBuildHeight() - 1);
                var pos = new BlockPos(x, y, z);
                if (isValidSpawnPosition(level, location, pos, type)) {
                    return pos;
                }
            }
        }

        return null;
    }

    private static List<ChunkPos> candidateChunks(HiveLocation location, ServerPlayer player, boolean requiresCoreSpawn) {
        var playerChunk = new ChunkPos(player.blockPosition());
        var centerChunk = new ChunkPos(location.centerPos());
        var coreRadius = HiveLocationRegistry.INSTANCE.config().initialHiveLocationClaimRadiusChunks();

        return location.claimedChunks()
            .stream()
            .filter(chunk -> !requiresCoreSpawn || HiveLocationSpacing.chunkDistance(chunk, centerChunk) <= coreRadius)
            .filter(chunk -> HiveLocationSpacing.chunkDistance(chunk, playerChunk) <= PLAYER_CHUNK_RANGE)
            // Loaded chunks only: reading an unloaded one (a server view distance under 6) loaded it.
            .filter(
                chunk -> location.dimension().equals(player.level().dimension())
                    && player.serverLevel().hasChunk(chunk.x, chunk.z)
            )
            .toList();
    }

    private static boolean requiresCoreSpawn(EntityType<?> type) {
        return type.is(AlienEntityTypeTags.QUEENS)
            || type.is(AlienEntityTypeTags.HARBINGERS)
            || type.is(AlienEntityTypeTags.PRAETORIANS)
            || type.is(AlienEntityTypeTags.CRUSHERS);
    }

    @SuppressWarnings("unchecked")
    private static boolean isValidSpawnPosition(ServerLevel level, HiveLocation location, BlockPos pos, EntityType<?> rawType) {
        // Slab clamp: the single gate that keeps spawns within the hive's vertical band, whichever chunk owns the
        // column.
        if (!location.withinSlab(pos.getY())) {
            if (DEBUG_SPAWN_REJECTS_VERBOSE) {
                com.alien.Alien.LOGGER.info(
                    "[hive-slab] rejected spawn at Y={} (slab {}..{}) for location {}",
                    pos.getY(),
                    location.hiveFloorY(),
                    location.hiveCeilingY(),
                    location.id()
                );
            }
            return false;
        }
        if (!isValidPlayerDistance(level, pos)) {
            return false;
        }
        if (!level.noCollision(rawType.getSpawnAABB(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5))) {
            return false;
        }
        if (HivePolicies.reserveSpawnsCanIgnoreResin(level.getServer(), location)) {
            return AlienSpawning.checkSpawnRules(
                (EntityType<? extends Alien>) rawType,
                level,
                MobSpawnType.NATURAL,
                pos,
                level.random
            );
        }
        return AlienSpawning.canSpawnAt((EntityType<? extends Alien>) rawType, level, MobSpawnType.NATURAL, pos, level.random);
    }

    private static boolean isValidPlayerDistance(ServerLevel level, BlockPos pos) {
        var minSqr = (double) MIN_DISTANCE_FROM_PLAYER_BLOCKS * MIN_DISTANCE_FROM_PLAYER_BLOCKS;
        var maxSqr = (double) MAX_DISTANCE_FROM_PLAYER_BLOCKS * MAX_DISTANCE_FROM_PLAYER_BLOCKS;
        var hasPlayerInRange = false;

        for (var player : level.players()) {
            // Creative and spectator count here too: the min-distance veto is about not spawning in anyone's face.
            var distanceSqr = player.blockPosition().distSqr(pos);
            if (distanceSqr < minSqr) {
                return false;
            }
            if (distanceSqr <= maxSqr) {
                hasPlayerInRange = true;
            }
        }

        return hasPlayerInRange;
    }

    private record WeightedType(
        EntityType<?> type,
        int weight
    ) {}
}
