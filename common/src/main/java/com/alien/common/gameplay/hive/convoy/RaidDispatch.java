package com.alien.common.gameplay.hive.convoy;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.location.HiveLocationReserves;
import com.alien.common.registry.RaidWaveProfileRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

/**
 * Raid dispatch: counter-attacks against players with at least {@code raidThresholdKills} lineage-member kills in the
 * aggro window. Harbinger-gated, not empress-gated. The source is the largest location of at least
 * {@code raidMinLocationSizeChunks} that can fill the wave profile, with a per-source cooldown; the composition drains
 * from its reserves. In-flight behaviour lives in {@link com.alien.common.gameplay.hive.tick.LineageConvoyTickTask}.
 */
public final class RaidDispatch {

    private RaidDispatch() {}

    /** Starts the source's raid cooldown. The tick is saved on the location, so a restart keeps it. */
    public static void markRaidPressureSpent(HiveLocationId sourceLocationId, long currentTick) {
        var source = HiveLocationRegistry.INSTANCE.get(sourceLocationId);
        if (source != null) {
            source.setLastRaidDispatchTick(currentTick);
        }
    }

    public static void scanAndDispatch(MinecraftServer server) {
        var currentTick = server.overworld().getGameTime();
        var config = HiveLocationRegistry.INSTANCE.config();

        for (var factionId : new ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }

            // The post-replacement grudge runs independently of the kill-threshold auto-raid below.
            scanGrudge(server, factionId, lineage, currentTick, config);

            // No empress gate: eligibleSources already requires a living harbinger and enough reserves. An empress only
            // enhances raiding (a second raid chamber and a wider footprint).
            scanLineage(server, factionId, lineage, currentTick, config);
        }
    }

    /**
     * Post-replacement grudge: a location whose founder queen was killed by {@code grudgePlayerId} sends one raid at
     * that player once it has a living queen again and the player is online in-dimension, then clears the grudge.
     */
    private static void scanGrudge(
        MinecraftServer server,
        ResourceLocation factionId,
        LineageFactionData lineage,
        long currentTick,
        HiveConfig config
    ) {
        for (var location : lineage.locationsById().values()) {
            if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                continue; // End-style: no raids - convoys of every type are off
            }
            if (buildFreeRaidsOff(location, config)) {
                continue;
            }
            var grudgePlayerId = location.grudgePlayerId();
            if (grudgePlayerId == null) {
                continue;
            }
            // Wait until a replacement queen exists; the grudge belongs to the successor's first raid.
            if (!locationHasLivingQueen(server, location)) {
                continue;
            }
            var targetPlayer = server.getPlayerList().getPlayer(grudgePlayerId);
            if (targetPlayer == null || targetPlayer.level().dimension() != location.dimension()) {
                continue;
            }

            var dispatched = tryDispatchAgainstPlayer(
                server,
                lineage,
                factionId,
                grudgePlayerId,
                targetPlayer,
                currentTick,
                config,
                false,
                true
            );
            // Clear the grudge whether or not a party formed: it's one-shot, not a retry loop.
            location.setGrudgePlayerId(null);
            lineage.markDirty();
            if (dispatched) {
                Alien.LOGGER.info("Hive: post-replacement grudge raid dispatched from {} at player {}", location.id(), grudgePlayerId);
            }
        }
    }

    private static boolean locationHasLivingQueen(MinecraftServer server, HiveLocation location) {
        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return false;
        }
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.QUEENS)) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                var entity = serverLevel.getEntity(uuid);
                if (entity != null && entity.isAlive()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Admin trigger entry. Forces a raid against {@code targetPlayer} from the lineage's largest location. Skips the
     * kill count, the build-free raid toggle and the per-source cooldown; a source still needs a harbinger, the minimum
     * size and the reserves to fill the waves.
     */
    public static boolean forceRaid(
        MinecraftServer server,
        LineageFactionData lineage,
        ResourceLocation lineageFactionId,
        ServerPlayer targetPlayer
    ) {
        var currentTick = server.overworld().getGameTime();
        var config = HiveLocationRegistry.INSTANCE.config();
        return tryDispatchAgainstPlayer(
            server,
            lineage,
            lineageFactionId,
            targetPlayer.getUUID(),
            targetPlayer,
            currentTick,
            config,
            false,
            false,
            false,
            true
        );
    }

    /**
     * Revenge trigger: a founder queen of {@code lineage} was killed by {@code killer}. Sends a revenge raid at the
     * killer using the revenge wave profile, on that single event rather than accumulated kills. Every other raid gate
     * still applies (build-free toggle, harbinger, minimum size, reserves, per-source cooldown), so a hive that could
     * not raid anyway sends nothing. The grudge the caller stamps is a separate raid, sent once a new queen sits.
     */
    public static boolean onQueenKilled(
        MinecraftServer server,
        LineageFactionData lineage,
        ResourceLocation lineageFactionId,
        ServerPlayer killer
    ) {
        var currentTick = server.overworld().getGameTime();
        var config = HiveLocationRegistry.INSTANCE.config();
        return tryDispatchAgainstPlayer(
            server,
            lineage,
            lineageFactionId,
            killer.getUUID(),
            killer,
            currentTick,
            config,
            false,
            true,
            true,
            false
        );
    }

    /**
     * Rescue trigger: {@code source}'s founder queen was captured and carried off. Dispatches an ungated rescue raid at
     * {@code captor} and returns its id for {@code RescueCampaign}, or {@code null} if no party could form.
     */
    public static @Nullable ConvoyId dispatchRescue(
        MinecraftServer server,
        LineageFactionData lineage,
        ResourceLocation lineageFactionId,
        HiveLocation source,
        ServerPlayer captor
    ) {
        var currentTick = server.overworld().getGameTime();
        // The raid flies in the hive's own dimension: a captor elsewhere could never be reached (a failed attempt).
        if (!captor.level().dimension().equals(source.dimension())) {
            return null;
        }
        if (hasActiveOutboundRaidAgainst(lineage, captor.getUUID())) {
            return null;
        }

        var waveProfile = RaidWaveProfileRegistry.rescue();
        var composition = drainComposition(source.localReserves(), waveProfile, server.overworld().random);
        if (composition.getCount() < waveProfile.totalSize()) {
            refundComposition(source.localReserves(), composition);
            return null;
        }

        var sourceCenter = new Vec3(
            source.centerPos().getX() + 0.5,
            source.centerPos().getY() + 0.5,
            source.centerPos().getZ() + 0.5
        );

        var raidId = ConvoyId.fresh();
        var raid = new Convoy.Raid(
            raidId,
            lineageFactionId,
            source.dimension(),
            source.id(),
            captor.getUUID(),
            sourceCenter,
            captor.blockPosition(),
            composition,
            currentTick,
            Long.MAX_VALUE
        );
        raid.markRescue();
        raid.setWaveCount(waveProfile.waves().size());

        lineage.convoys().add(raid);
        lineage.markDirty();

        Alien.LOGGER.info(
            "Hive: rescue raid {} dispatched from {} at captor {} ({} members)",
            raidId,
            source.id(),
            captor.getUUID(),
            composition.getCount()
        );
        return raidId;
    }

    private static void scanLineage(
        MinecraftServer server,
        ResourceLocation lineageFactionId,
        LineageFactionData lineage,
        long currentTick,
        HiveConfig config
    ) {
        // Snapshot since recordKillByPlayer mutates lists during iteration via prune.
        var attribution = new HashMap<>(lineage.killAttributionByPlayer());

        for (var entry : attribution.entrySet()) {
            var playerId = entry.getKey();
            var kills = lineage.countRecentKills(playerId, currentTick, config.raidAggroWindowTicks());

            if (kills < config.raidThresholdKills()) {
                continue;
            }

            var targetPlayer = server.getPlayerList().getPlayer(playerId);
            if (targetPlayer == null) {
                continue;
            }
            if (!targetPlayer.level().dimension().equals(lineage.dimension())) {
                continue;
            }

            tryDispatchAgainstPlayer(
                server,
                lineage,
                lineageFactionId,
                playerId,
                targetPlayer,
                currentTick,
                config,
                true,
                true
            );
        }
    }

    private static boolean tryDispatchAgainstPlayer(
        MinecraftServer server,
        LineageFactionData lineage,
        ResourceLocation lineageFactionId,
        UUID playerId,
        ServerPlayer targetPlayer,
        long currentTick,
        HiveConfig config,
        boolean consumeKillAttribution,
        boolean blockExistingTargetRaid
    ) {
        return tryDispatchAgainstPlayer(
            server,
            lineage,
            lineageFactionId,
            playerId,
            targetPlayer,
            currentTick,
            config,
            consumeKillAttribution,
            blockExistingTargetRaid,
            false,
            false
        );
    }

    private static boolean tryDispatchAgainstPlayer(
        MinecraftServer server,
        LineageFactionData lineage,
        ResourceLocation lineageFactionId,
        UUID playerId,
        ServerPlayer targetPlayer,
        long currentTick,
        HiveConfig config,
        boolean consumeKillAttribution,
        boolean blockExistingTargetRaid,
        boolean revenge,
        boolean forced
    ) {
        if (blockExistingTargetRaid && hasActiveOutboundRaidAgainst(lineage, playerId)) {
            return false;
        }

        // Revenge under an empress draws a wider roster (scourge tier, harbinger excluded). Gated on the lineage
        // because the profile is chosen before eligibleSources picks a hive.
        var waveProfile = revenge
            ? (lineage.empressId() != null
                ? RaidWaveProfileRegistry.revengeEmpress()
                : RaidWaveProfileRegistry.revenge())
            : RaidWaveProfileRegistry.forVariant(lineage.variant());
        HiveLocation source = null;
        EntityReserves composition = null;

        for (var candidate : eligibleSources(server, lineage, currentTick, config, waveProfile, forced)) {
            var candidateComposition = drainComposition(
                candidate.localReserves(),
                waveProfile,
                server.overworld().random
            );
            if (candidateComposition.getCount() >= waveProfile.totalSize()) {
                source = candidate;
                composition = candidateComposition;
                break;
            }
            refundComposition(candidate.localReserves(), candidateComposition);
        }

        if (source == null || composition == null) {
            return false;
        }

        var sourceCenter = new Vec3(
            source.centerPos().getX() + 0.5,
            source.centerPos().getY() + 0.5,
            source.centerPos().getZ() + 0.5
        );

        var raid = new Convoy.Raid(
            ConvoyId.fresh(),
            lineageFactionId,
            source.dimension(),
            source.id(),
            playerId,
            sourceCenter,
            targetPlayer.blockPosition(),
            composition,
            currentTick,
            Long.MAX_VALUE
        );
        // Every raid runs its profile's own number of waves (a datapack profile may have fewer than 5).
        raid.setWaveCount(waveProfile.waves().size());
        if (revenge) {
            raid.markRevenge();
            raid.setRevengeUnderEmpress(lineage.empressId() != null);
        }

        lineage.convoys().add(raid);
        if (consumeKillAttribution) {
            lineage.clearKillAttributionForPlayer(playerId);
        }
        lineage.markDirty();
        source.setLastRaidDispatchTick(currentTick);

        Alien.LOGGER.info(
            "Hive: raid dispatched: {} → player {} from source {} ({} members, no expiry)",
            raid.id(),
            playerId,
            source.id(),
            composition.getCount()
        );

        return true;
    }

    private static boolean hasActiveOutboundRaidAgainst(LineageFactionData lineage, UUID playerId) {
        for (var convoy : lineage.convoys()) {
            if (
                convoy instanceof Convoy.Raid raid
                    && !raid.returningHome()
                    && raid.targetPlayerId().equals(playerId)
            ) {
                return true;
            }
        }
        return false;
    }

    /**
     * The build-free raid toggle, checked per source hive (each keeps the mode it was founded in), before anything is
     * drained. Only forceRaid (an operator command) skips it; revenge and grudge raids respect it.
     */
    private static boolean buildFreeRaidsOff(HiveLocation location, HiveConfig config) {
        return com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !config.buildFreeRaidsEnabled();
    }

    private static List<HiveLocation> eligibleSources(
        MinecraftServer server,
        LineageFactionData lineage,
        long currentTick,
        HiveConfig config,
        RaidWaveProfile waveProfile,
        boolean forced
    ) {
        var candidates = new ArrayList<HiveLocation>();

        for (var location : lineage.locationsById().values()) {
            if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                continue; // End-style: an End hive never stages or sources a raid, even for an overworld sibling
            }
            if (!forced && buildFreeRaidsOff(location, config)) {
                continue;
            }
            if (!location.isAlive()) {
                continue;
            }
            if (location.claimedChunks().size() < config.raidMinLocationSizeChunks()) {
                continue;
            }
            // No harbinger, no raid: the harbinger is the hive's only scourge-jelly source and the raid key, so killing
            // it disables raiding until a new one grows.
            if (
                com.alien.common.gameplay.hive.economy.CastePopulation.countCaste(
                    location,
                    com.alien.common.registry.tag.AlienEntityTypeTags.HARBINGERS
                ) <= 0
            ) {
                continue;
            }
            if (!hasRaidCapacity(location.localReserves(), waveProfile)) {
                continue;
            }

            var lastDispatch = location.lastRaidDispatchTick();
            if (!forced && lastDispatch > 0L && currentTick - lastDispatch < config.perSourceRaidCooldownTicks()) {
                continue;
            }

            candidates.add(location);
        }

        candidates.sort(Comparator.comparingInt((HiveLocation location) -> location.claimedChunks().size()).reversed());
        return candidates;
    }

    private static boolean hasRaidCapacity(HiveLocationReserves reserves, RaidWaveProfile waveProfile) {
        return reserves.getCountMatching(waveProfile::isRaidEligible) >= waveProfile.totalSize();
    }

    private static EntityReserves drainComposition(
        HiveLocationReserves donorReserves,
        RaidWaveProfile waveProfile,
        RandomSource random
    ) {
        var composition = new EntityReserves();

        for (var i = 0; i < waveProfile.waves().size(); i++) {
            if (!drainWave(donorReserves, composition, waveProfile.wave(i), random)) {
                return composition;
            }
        }

        return composition;
    }

    private static boolean drainWave(
        HiveLocationReserves donorReserves,
        EntityReserves composition,
        RaidWaveProfile.Wave wave,
        RandomSource random
    ) {
        var inventory = new RaidWaveSelection.Inventory() {

            @Override
            public Iterable<EntityType<?>> availableTypes() {
                return donorReserves.getAvailableEntityTypes();
            }

            @Override
            public int count(EntityType<?> type) {
                return donorReserves.getCount(type);
            }
        };

        for (var guarantee : wave.guaranteed()) {
            if (!drainFromPools(donorReserves, composition, inventory, guarantee.pools(), guarantee.count(), random)) {
                return false;
            }
        }

        return drainFromPools(
            donorReserves,
            composition,
            inventory,
            wave.pools(),
            wave.size() - wave.guaranteedSize(),
            random
        );
    }

    private static boolean drainFromPools(
        HiveLocationReserves donorReserves,
        EntityReserves composition,
        RaidWaveSelection.Inventory inventory,
        List<RaidWaveProfile.PoolEntry> pools,
        int count,
        RandomSource random
    ) {
        var selectedByPool = new HashMap<Integer, Integer>();
        for (var i = 0; i < count; i++) {
            var selectedType = RaidWaveSelection.chooseType(pools, inventory, selectedByPool, random);
            if (selectedType == null || !donorReserves.trySpawn(selectedType)) {
                return false;
            }
            composition.add(selectedType, 1);
        }
        return true;
    }

    private static void refundComposition(HiveLocationReserves reserves, EntityReserves composition) {
        for (var type : new ArrayList<>(composition.getAvailableEntityTypes())) {
            var count = composition.getCount(type);
            if (count <= 0) {
                continue;
            }
            reserves.addReturningMember(type, count);
            composition.add(type, -count);
        }
    }
}
