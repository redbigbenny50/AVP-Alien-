package com.alien.common.gameplay.hive.war;

import com.alien.Alien;
import com.alien.AlienResources;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.growth.HiveLocationClaims;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.tick.HiveLocationLoadedTickTask;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.faction.v1.RelationshipState;
import com.blib.api.common.territory.v1.TerritoryContest;
import com.blib.api.common.territory.v1.TerritoryContestListener;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;

/**
 * Alien-side territory war behavior layered on top of BLib's generic contest system. Hives are territorial rivals
 * unless their lineages have submitted to the same empress.
 */
public final class AlienTerritoryWarSystem implements TerritoryContestListener {

    private static final AlienTerritoryWarSystem LISTENER = new AlienTerritoryWarSystem();

    private static final ResourceLocation REASON = AlienResources.location("territory_war");

    private static final int[][] CARDINAL_OFFSETS = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };

    /** Three Minecraft days of grace before hostilities when two hives share a slab band. */
    private static final long SLAB_GRACE_TICKS = 3L * 24000L;

    /** Members each hive needs before hostilities start when only territory overlaps. */
    private static final int MINIMUM_MEMBERS_FOR_LEVELLED_WAR = 50;

    /** Three-day extensions a levelled pact gets before the war starts anyway (nine days at most). */
    private static final int MAX_LEVELLED_WAR_EXTENSIONS = 2;

    /** How far behind a hive must fall before it downs tools - the gap that stops the freeze flapping. */
    private static final int BUILD_FREEZE_MARGIN = 3;

    private AlienTerritoryWarSystem() {}

    public static void initialize() {
        Alien.MOD.territory().contests().registerPowerProvider(AlienTerritoryWarSystem::contestPower);
        Alien.MOD.territory().contests().registerListener(LISTENER);
    }

    public static void scanAndApply(MinecraftServer server) {
        var config = HiveLocationRegistry.INSTANCE.config();
        var maxStarts = Math.max(1, Math.min(8, config.maxClaimsPerScan()));
        var started = 0;

        for (var location : new ArrayList<>(HiveLocationRegistry.INSTANCE.all())) {
            if (started >= maxStarts) {
                return;
            }
            if (!canProjectWar(location)) {
                continue;
            }

            var level = server.getLevel(location.dimension());
            if (level == null) {
                continue;
            }

            if (tryStartBorderContest(level, location)) {
                started++;
            }
        }
    }

    public static boolean areAlienLineagesEnemies(
        com.alien.common.gameplay.entity.living.alien.Alien first,
        com.alien.common.gameplay.entity.living.alien.Alien second
    ) {
        var firstLineage = lineageFor(first.getUUID());
        var secondLineage = lineageFor(second.getUUID());

        if (firstLineage == null || secondLineage == null || firstLineage.equals(secondLineage)) {
            return false;
        }

        // Resolve each LineageFactionData once: this predicate runs per candidate per sense scan, one of the hottest
        // paths in the mod.
        var firstData = lineageData(firstLineage);
        var secondData = lineageData(secondLineage);

        return !shareEmpressAuthority(firstData, secondData)
            && !withinRemembrance(first.level(), firstLineage, firstData, secondLineage, secondData);
    }

    /**
     * The period of remembrance: a mother and her freshly separated daughter lineage stay neutral for
     * {@link #REMEMBRANCE_TICKS}, so the daughter can leave and found instead of being attacked as a rival. Checked
     * both ways round. It expires on purpose; the permanent version is {@link #shareEmpressAuthority}.
     */
    private static boolean withinRemembrance(
        net.minecraft.world.level.Level level,
        ResourceLocation firstLineage,
        @org.jetbrains.annotations.Nullable LineageFactionData firstData,
        ResourceLocation secondLineage,
        @org.jetbrains.annotations.Nullable LineageFactionData secondData
    ) {
        var now = level.getGameTime();
        return isChildWithinRemembrance(firstData, secondLineage, now)
            || isChildWithinRemembrance(secondData, firstLineage, now);
    }

    private static boolean isChildWithinRemembrance(
        @org.jetbrains.annotations.Nullable LineageFactionData child,
        ResourceLocation parentLineage,
        long now
    ) {
        return child != null
            && parentLineage.equals(child.parentLineageId())
            && now < child.separationTick() + REMEMBRANCE_TICKS;
    }

    public static boolean areRivalLineages(ResourceLocation firstLineage, ResourceLocation secondLineage) {
        return !firstLineage.equals(secondLineage)
            && !shareEmpressAuthority(lineageData(firstLineage), lineageData(secondLineage));
    }

    private static boolean tryStartBorderContest(ServerLevel level, HiveLocation attacker) {
        for (var ownedChunk : attacker.claimedChunks()) {
            for (var offset : CARDINAL_OFFSETS) {
                var targetChunk = new ChunkPos(ownedChunk.x + offset[0], ownedChunk.z + offset[1]);

                if (attacker.claimedChunks().contains(targetChunk)) {
                    continue;
                }

                var defender = findDefender(level, attacker, targetChunk);
                if (defender == null) {
                    continue;
                }

                var attackerId = attacker.id().value();
                // Already contested (a war re-opens its frozen chunks): try the next border, or a hive at war never
                // contested anyone else.
                if (Alien.MOD.territory().contests().getContest(level, targetChunk, attackerId, defender).isPresent()) {
                    continue;
                }

                return Alien.MOD.territory().contests().startContest(level, targetChunk, attackerId, defender, REASON);
            }
        }

        return false;
    }

    private static ResourceLocation findDefender(ServerLevel level, HiveLocation attacker, ChunkPos targetChunk) {
        var playerOwner = Alien.MOD.territory().getPlayerClaimOwner(level, targetChunk);
        if (playerOwner != null) {
            var playerClaim = Alien.MOD.territory().getPlayerClaimFactionId(playerOwner);
            makeHostile(attacker.id().value(), playerClaim);
            makeHostile(attacker.lineageFactionId(), playerClaim);
            return playerClaim;
        }

        for (var claimantId : Alien.MOD.territory().getClaimants(level, targetChunk)) {
            if (!HiveLocationIds.isHiveLocationId(claimantId) || claimantId.equals(attacker.id().value())) {
                continue;
            }

            var defender = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(claimantId));
            if (defender == null || !defender.isAlive() || defender.isInhibited()) {
                continue;
            }

            var relationship = areRivalLineages(attacker.lineageFactionId(), defender.lineageFactionId())
                ? RelationshipState.HOSTILE
                : RelationshipState.ALLIED;
            Alien.MOD.factions().setRelationship(attacker.lineageFactionId(), defender.lineageFactionId(), relationship);
            Alien.MOD.factions().setRelationship(attacker.id().value(), defender.id().value(), relationship);

            if (relationship == RelationshipState.HOSTILE) {
                return defender.id().value();
            }
        }

        return null;
    }

    private static boolean canProjectWar(HiveLocation location) {
        if (!location.isAlive() || location.isInhibited() || location.claimedChunks().isEmpty()) {
            return false;
        }

        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
            return false;
        }

        return lineage.empressId() != null
            || countTaggedMembers(location, AlienEntityTypeTags.QUEENS) > 0
            // Banked eggs can't fight, so only fighters count toward a hive's strength to project a war.
            || location.localReserves().getReliableCountMatching(AlienTerritoryWarSystem::isFighter) >= HiveLocationRegistry.INSTANCE
                .config()
                .hiveSpawnerMinimumLoadedXenomorphs();
    }

    private static int contestPower(ServerLevel level, ChunkPos chunk, ResourceLocation factionId) {
        if (HiveLocationIds.isHiveLocationId(factionId)) {
            return hivePower(level, chunk, factionId);
        }

        var owner = Alien.MOD.territory().getPlayerClaimOwner(level, chunk);
        if (owner != null && Alien.MOD.territory().getPlayerClaimFactionId(owner).equals(factionId)) {
            return playerClaimPower(level, chunk, owner);
        }

        return 0;
    }

    private static int hivePower(ServerLevel level, ChunkPos chunk, ResourceLocation locationFactionId) {
        var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(locationFactionId));
        if (location == null || !location.isAlive() || location.isInhibited() || !location.dimension().equals(level.dimension())) {
            return 0;
        }

        var loadedPresence = countXenomorphsIn(level, chunk, location.lineageFactionId()) * 6;
        var canProject = location.claimedChunks().contains(chunk) || hasCardinalNeighborClaim(location, chunk);
        if (!canProject) {
            return loadedPresence;
        }

        var reservePressure = Math.max(1, location.localReserves().getReliableCount() / 8);
        var territoryPressure = Math.max(1, location.claimedChunks().size() / 16);
        var queenPressure = countTaggedMembers(location, AlienEntityTypeTags.QUEENS) > 0 ? 4 : 0;

        return loadedPresence + reservePressure + territoryPressure + queenPressure;
    }

    private static int playerClaimPower(ServerLevel level, ChunkPos chunk, UUID owner) {
        var power = 2;

        for (var player : level.players()) {
            // A creative or spectator owner adds no standing to their own claim.
            if (!owner.equals(player.getUUID()) || com.alien.common.util.AlienPredicates.isIgnoredByHive(player)) {
                continue;
            }

            var playerChunk = player.chunkPosition();
            var distance = Math.max(Math.abs(playerChunk.x - chunk.x), Math.abs(playerChunk.z - chunk.z));
            if (distance == 0) {
                power += 14;
            } else if (distance <= 1) {
                power += 6;
            }
        }

        return power;
    }

    private static int countXenomorphsIn(ServerLevel level, ChunkPos chunk, ResourceLocation lineageId) {
        var minX = chunk.getMinBlockX();
        var minZ = chunk.getMinBlockZ();
        var maxX = chunk.getMaxBlockX();
        var maxZ = chunk.getMaxBlockZ();
        var box = new AABB(minX, level.getMinBuildHeight(), minZ, maxX + 1, level.getMaxBuildHeight(), maxZ + 1);
        var count = 0;

        for (var entity : level.getEntitiesOfClass(com.alien.common.gameplay.entity.living.alien.Alien.class, box)) {
            if (!entity.getType().is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }
            if (Alien.MOD.factions().getFactionIds(entity.getUUID()).contains(lineageId)) {
                count++;
            }
        }

        return count;
    }

    private static int countTaggedMembers(HiveLocation location, net.minecraft.tags.TagKey<net.minecraft.world.entity.EntityType<?>> tag) {
        var count = 0;

        for (var entry : location.loadedMembersByType().entrySet()) {
            if (entry.getKey().is(tag)) {
                count += entry.getValue().size();
            }
        }

        count += location.localReserves().getReliableCountMatching(type -> type.is(tag));
        return count;
    }

    private static boolean hasCardinalNeighborClaim(HiveLocation location, ChunkPos chunk) {
        for (var offset : CARDINAL_OFFSETS) {
            if (location.claimedChunks().contains(new ChunkPos(chunk.x + offset[0], chunk.z + offset[1]))) {
                return true;
            }
        }
        return false;
    }

    private static void makeHostile(ResourceLocation first, ResourceLocation second) {
        Alien.MOD.factions().setRelationship(first, second, RelationshipState.HOSTILE);
    }

    /**
     * How long a mother and her separated daughter stay neutral: three Minecraft days (about an hour), long enough to
     * travel clear, carve a core and raise a first brood.
     */
    private static final long REMEMBRANCE_TICKS = 3L * 24_000L;

    private static boolean shareEmpressAuthority(
        @org.jetbrains.annotations.Nullable LineageFactionData first,
        @org.jetbrains.annotations.Nullable LineageFactionData second
    ) {
        return first != null
            && second != null
            && first.empressId() != null
            && Objects.equals(first.empressId(), second.empressId());
    }

    private static LineageFactionData lineageData(ResourceLocation lineageId) {
        var faction = Alien.MOD.factions().get(lineageId);
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
            return null;
        }
        return lineage;
    }

    /** Exposed so the targeting predicates can ask the same question this class answers internally. */
    public static @org.jetbrains.annotations.Nullable ResourceLocation lineageOf(UUID entityId) {
        return lineageFor(entityId);
    }

    private static ResourceLocation lineageFor(UUID entityId) {
        // Prefer the lineage the location membership names: membership sets are unordered, so an entity in two lineages
        // could otherwise read as an enemy of its own hive.
        ResourceLocation lineageFallback = null;
        for (var factionId : Alien.MOD.factions().getFactionIds(entityId)) {
            if (HiveLocationIds.isHiveLocationId(factionId)) {
                var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(factionId));
                if (location != null) {
                    return location.lineageFactionId();
                }
            } else if (lineageFallback == null && LineageIds.isLineageId(factionId)) {
                lineageFallback = factionId; // remember, but keep looking for a location membership
            }
        }

        return lineageFallback;
    }

    /** True when both sides are hive locations locked in the same war - the chunk is a warzone, not a scoreboard. */
    private static boolean isFrozenByWar(ResourceLocation winner, ResourceLocation loser) {
        var winnerLocation = hiveLocation(winner);
        var loserLocation = hiveLocation(loser);
        // Pending counts too: ground committed to a fight doesn't change hands on a power score during the grace
        // period.
        return winnerLocation != null
            && loserLocation != null
            && (winnerLocation.isAtWarWith(loser) || winnerLocation.pendingWars().containsKey(loser));
    }

    /**
     * Flags this location's lineage for saving. Required for every mutation here: war state is driven from the registry
     * sweep, which reaches unloaded hives that the loaded tick never marks dirty.
     */
    private static void markLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            lineage.markDirty();
        }
    }

    /** The live location behind a faction id, or null for a player claim / dead location. */
    @org.jetbrains.annotations.Nullable
    private static HiveLocation hiveLocation(ResourceLocation factionId) {
        if (!HiveLocationIds.isHiveLocationId(factionId)) {
            return null;
        }
        var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(factionId));
        return location != null && location.isAlive() ? location : null;
    }

    /**
     * Resolves open wars. A side is spent when it has no loaded members and empty reserves (banked eggs don't count),
     * or its location has died. Runs on the registry scan, so unwatched wars still conclude.
     */
    public static void tickWars(MinecraftServer server) {
        tickPendingWars(server);

        // At most one simulated round per sweep, claimed here so the first pair doesn't take it from every other war.
        boolean simulationRoundDue = WarSimulation.claimRound(server.overworld().getGameTime());

        for (var location : new ArrayList<>(HiveLocationRegistry.INSTANCE.all())) {
            if (!location.isAtWar()) {
                continue;
            }
            // The preparation truce ends when the fighting starts; a hive at war builds if it wants to.
            if (location.isBuildFrozenForWarPrep()) {
                location.setBuildFrozenForWarPrep(false);
            }
            var level = server.getLevel(location.dimension());
            for (var enemyId : new ArrayList<>(location.warEnemies())) {
                var enemy = hiveLocation(enemyId);
                if (enemy == null) {
                    // The enemy died or was removed during the war: this side won.
                    concludeWar(level, location, enemyId, location.id().value());
                    continue;
                }
                // The queen falling triggers the last push, not the end of the war.
                raiseLastStandIfQueenless(server, location);
                raiseLastStandIfQueenless(server, enemy);

                boolean weAreSpent = isSpent(server, location);
                boolean theyAreSpent = isSpent(server, enemy);

                // If either side isn't loaded the fight plays out on paper (WarSimulation), and only then can an
                // unloaded hive be judged spent. The same when a side is loaded but every fighter it has left stands
                // in unloaded chunks: no fight can happen on the ground, and isSpent never calls it spent, so the war
                // never ended.
                // One round per pair: both sides list each other as enemies, so the pair is fought from the side with
                // the
                // lower id only (it was fought twice a round, once from each side).
                if (
                    !weAreSpent && !theyAreSpent
                        && (!bothLoaded(server, location, enemy) || onlyAway(location) || onlyAway(enemy))
                        && simulationRoundDue
                        && location.id().value().compareTo(enemy.id().value()) < 0
                ) {
                    var outcome = WarSimulation.fightRound(server.overworld().getRandom(), location, enemy);

                    if (outcome == WarSimulation.Outcome.DECIDED) {
                        weAreSpent = isSimulationSpent(location);
                        theyAreSpent = isSimulationSpent(enemy);
                    } else if (outcome == WarSimulation.Outcome.STALEMATE) {
                        // A draw: nobody is marked as having lost.
                        concludeWar(level, location, enemyId, null);
                        continue;
                    }
                }

                if (!weAreSpent && !theyAreSpent) {
                    continue;
                }
                // Both spent at once is a mutual bleed-out; nobody is named the victor.
                var victor = weAreSpent == theyAreSpent ? null : (weAreSpent ? enemyId : location.id().value());
                // The beaten hive is excluded from queen replacement too; both sides are marked in a mutual bleed-out.
                if (weAreSpent) {
                    location.markLostAWar();
                    markLineageDirty(location);
                }
                if (theyAreSpent) {
                    enemy.markLostAWar();
                    markLineageDirty(enemy);
                }
                concludeWar(level, location, enemyId, victor);
            }
        }
    }

    /** Both sides actually present in the world - the only case the loaded end condition may judge. */
    private static boolean bothLoaded(MinecraftServer server, HiveLocation first, HiveLocation second) {
        return isLoaded(server, first) && isLoaded(server, second);
    }

    private static boolean isLoaded(MinecraftServer server, HiveLocation location) {
        var level = server.getLevel(location.dimension());
        return level != null && HiveLocationLoadedTickTask.hasLoadedClaimedChunk(level, location);
    }

    /** The paper version of spent: nothing tracked and nothing banked. Used only after a simulated round. */
    private static boolean isSimulationSpent(HiveLocation location) {
        return !location.isAlive()
            || (CastePopulation.totalTrackedPopulation(location) <= 0
                && location.localReserves().getReliableCountMatching(AlienTerritoryWarSystem::isFighter) <= 0);
    }

    /**
     * Raises the last stand the first time a hive at war is seen queenless, and only while it is loaded enough to know.
     */
    private static void raiseLastStandIfQueenless(MinecraftServer server, HiveLocation location) {
        if (location.isInLastStand() || !isLoaded(server, location)) {
            return;
        }
        if (CastePopulation.countCaste(location, AlienEntityTypeTags.QUEENS) > 0) {
            return;
        }
        location.setLastStand(true);
        markLineageDirty(location);
        Alien.LOGGER.info("War: hive {} has lost its queen — LAST STAND.", location.id());
    }

    /** A hive with nothing left to send: loaded members and the reserve bank count, banked eggs don't. */
    private static boolean isSpent(MinecraftServer server, HiveLocation location) {
        if (!location.isAlive()) {
            return true;
        }
        // An unloaded hive is not a defeated one: loadedMembersByType is empty when nobody is near, and a hive with its
        // garrison in the field has an empty bank too. An unloaded side is not judged here.
        var level = server.getLevel(location.dimension());
        if (level == null || !HiveLocationLoadedTickTask.hasLoadedClaimedChunk(level, location)) {
            return false;
        }
        // Eggs don't fight: rooted nursery eggs and the egg bank are left out, or a hive with nothing but eggs was
        // never beaten and the war never ended.
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (isFighter(entry.getKey()) && !entry.getValue().isEmpty()) {
                return false;
            }
        }
        // Members standing in chunks that are not loaded are still alive: one loaded border chunk is not the whole
        // hive.
        if (CastePopulation.awayXenomorphCount(location) > 0) {
            return false;
        }
        return location.localReserves().getReliableCountMatching(AlienTerritoryWarSystem::isFighter) <= 0;
    }

    /** No fighter of this hive is loaded, but some still stand in chunks that are not loaded. */
    private static boolean onlyAway(HiveLocation location) {
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (isFighter(entry.getKey()) && !entry.getValue().isEmpty()) {
                return false;
            }
        }
        return CastePopulation.awayXenomorphCount(location) > 0;
    }

    /** Anything but an egg. */
    static boolean isFighter(net.minecraft.world.entity.EntityType<?> type) {
        return !type.is(com.alien.common.registry.tag.AlienEntityTypeTags.OVOMORPHS);
    }

    /** Clears the pairing on both sides and announces the outcome. The frozen chunks go back to ordinary contests. */
    private static void concludeWar(
        @org.jetbrains.annotations.Nullable ServerLevel level,
        HiveLocation location,
        ResourceLocation enemyId,
        @org.jetbrains.annotations.Nullable ResourceLocation victorId
    ) {
        location.removeWarEnemy(enemyId);
        // A survivor does not stay buffed once the fighting stops.
        if (!location.isAtWar()) {
            location.setLastStand(false);

            if (level != null) {
                WarMobilization.endLastStand(level, location);
            }
        }
        markLineageDirty(location);
        var enemy = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(enemyId));
        if (enemy != null) {
            enemy.removeWarEnemy(location.id().value());
            markLineageDirty(enemy);

            // The other side's last stand ends with the war too (only this side's was ended before).
            if (!enemy.isAtWar()) {
                enemy.setLastStand(false);

                var enemyLevel = level != null ? level.getServer().getLevel(enemy.dimension()) : null;
                if (enemyLevel != null) {
                    WarMobilization.endLastStand(enemyLevel, enemy);
                }
            }
        }

        // Invasion beachheads: a defender that won takes them back (and may invade in return).
        InvasionDispatch.onWarConcluded(level, location, enemy, victorId);

        // Both sides pull their survivors out of each other's ground, done here while each still knows the enemy.
        if (level != null) {
            WarOffensive.recallFrom(level, location, enemy);
            if (enemy != null) {
                WarOffensive.recallFrom(level, enemy, location);
            }
        }

        if (level != null) {
            broadcast(
                level,
                "<<Attention>> Hostilities at " + coordsOf(warAnchorPos(location, enemy)) + " have concluded",
                net.minecraft.ChatFormatting.GREEN,
                AlienSoundEvents.BROADCAST_WAR_ALL_CLEAR.get()
            );
        }
        Alien.LOGGER.info(
            "Alien hive war ENDED between {} and {} — victor: {}",
            location.id(),
            enemyId,
            victorId == null ? "none (mutual)" : victorId
        );
    }

    /**
     * A hive war is world news: every player gets the line and the morse broadcast, so they learn the coordinates
     * before wandering into a warzone.
     */
    private static void broadcast(
        ServerLevel level,
        String text,
        net.minecraft.ChatFormatting colour,
        net.minecraft.sounds.SoundEvent sound
    ) {
        var line = net.minecraft.network.chat.Component
            .literal(text)
            .withStyle(colour, net.minecraft.ChatFormatting.ITALIC);
        for (var player : level.getServer().getPlayerList().getPlayers()) {
            player.sendSystemMessage(line);
            player.playNotifySound(sound, net.minecraft.sounds.SoundSource.MASTER, 1F, 1F);
        }
    }

    /**
     * The hive whose coordinates both announcements quote, chosen by ordering the two ids so declaration and conclusion
     * agree with nothing persisted. If that side is gone by conclusion, the survivor stands in.
     */
    private static BlockPos warAnchorPos(
        @org.jetbrains.annotations.Nullable HiveLocation first,
        @org.jetbrains.annotations.Nullable HiveLocation second
    ) {
        if (first == null) {
            return second == null ? BlockPos.ZERO : second.centerPos();
        }
        if (second == null) {
            return first.centerPos();
        }
        return first.id().value().toString().compareTo(second.id().value().toString()) <= 0
            ? first.centerPos()
            : second.centerPos();
    }

    private static String coordsOf(BlockPos pos) {
        return pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
    }

    @Override
    public void onContestStarted(ServerLevel level, TerritoryContest contest) {
        if (!REASON.equals(contest.reason())) {
            return;
        }

        // The other half of the frozen-border silence: a re-opened contest is the SAME dispute, not a new one.
        if (isFrozenByWar(contest.attacker(), contest.defender())) {
            Alien.LOGGER.debug(
                "Alien territory contest re-opened (frozen warzone): chunk=[{}, {}], dimension={}",
                contest.chunkX(),
                contest.chunkZ(),
                contest.dimension()
            );
            return;
        }

        Alien.LOGGER.info(
            "Alien territory war started: attacker={}, defender={}, chunk=[{}, {}], dimension={}, reason={}",
            contest.attacker(),
            contest.defender(),
            contest.chunkX(),
            contest.chunkZ(),
            contest.dimension(),
            contest.reason()
        );

        // A contested border between rivals commits them to war, but not to fighting yet: slab-sharing hives get three
        // days, hives sharing ground at different levels wait until both can field fifty. The pact matures in tickWars.
        openPendingWar(level, contest.attacker(), contest.defender());
    }

    /**
     * Records the pact and its terms, decided once when it forms: slab bands overlapping in Y over shared ground start
     * the three-day clock; ground shared at different levels waits for the member threshold. Existing pairs are left
     * alone.
     */
    private static void openPendingWar(ServerLevel level, ResourceLocation firstId, ResourceLocation secondId) {
        var first = hiveLocation(firstId);
        var second = hiveLocation(secondId);
        if (first == null || second == null) {
            return; // player claims and dead locations never enter a hive war
        }
        if (first.isAtWarWith(secondId) || first.pendingWars().containsKey(secondId)) {
            return;
        }
        if (empressRestraintHolds(level.getGameTime(), first, second)) {
            return;
        }

        long now = level.getGameTime();
        boolean slabsMeet = slabsIntersect(first, second);
        first.pendingWars().put(secondId, new HiveLocation.PendingWar(now, slabsMeet, 0));
        second.pendingWars().put(firstId, new HiveLocation.PendingWar(now, slabsMeet, 0));
        markLineageDirty(first);
        markLineageDirty(second);
        Alien.LOGGER.info(
            "Alien hive war PENDING between {} and {} — {}",
            firstId,
            secondId,
            slabsMeet
                ? "slabs intersect: " + (SLAB_GRACE_TICKS / 24000L) + " day grace, weaker side stops building"
                : "territory overlaps at different levels: both sides must field " + MINIMUM_MEMBERS_FOR_LEVELLED_WAR
        );
    }

    /**
     * An empress-influenced hive doesn't fight a same-strain rival while her empire has a free seat: it is a lineage to
     * absorb. Never applies across strains.
     */
    private static boolean empressRestraintHolds(long graceNow, HiveLocation first, HiveLocation second) {
        if (!java.util.Objects.equals(first.lineageVariantOrNull(), second.lineageVariantOrNull())) {
            return false; // different strain - normal activation
        }

        // Two empresses meeting is a contest: the larger tries once to absorb the other, and a refused absorption falls
        // through to the ordinary war declaration below, which is the proxy war (wars are empire-aware through
        // isInEmpressWar).
        if (com.alien.common.gameplay.hive.empress.EmpressAbsorption.resolveMeeting(graceNow, first, second)) {
            return true; // one empire swallowed the other - there is nothing left to fight about
        }

        return hasRoomUnderEmpress(first) || hasRoomUnderEmpress(second);
    }

    /**
     * No hive crowns a queen while a war is on, and none after losing one, in ordinary wars as well as empire wars. A
     * pending pact is not covered: the grace period is when a hive should rebuild.
     */
    public static boolean isExcludedFromQueenReplacement(HiveLocation location) {
        return location.hasLostAWar() || location.isAtWar();
    }

    /**
     * Is this hive fighting another empire? In an empire war a dead hive stays dead and counts against her, rather than
     * being rejuvenated by a rescue transfer.
     */
    public static boolean isInEmpressWar(HiveLocation location) {
        var ourEmpress = empressIdOf(location);
        if (ourEmpress == null || !location.isAtWar()) {
            return false;
        }
        for (var enemyId : location.warEnemies()) {
            var enemy = hiveLocation(enemyId);
            if (enemy == null) {
                continue;
            }
            var theirEmpress = empressIdOf(enemy);
            if (theirEmpress != null && !theirEmpress.equals(ourEmpress)) {
                return true;
            }
        }
        return false;
    }

    /** The empress this hive answers to, or null when its lineage has none. */
    @org.jetbrains.annotations.Nullable
    private static java.util.UUID empressIdOf(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (
            faction == null
                || !(faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage)
        ) {
            return null;
        }
        return lineage.empressId();
    }

    /** True when this hive answers to an empress whose empire is still under its hive cap. */
    private static boolean hasRoomUnderEmpress(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (
            faction == null
                || !(faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage)
                || lineage.empressId() == null
        ) {
            return false;
        }
        var config = HiveLocationRegistry.INSTANCE.config();
        int cap = Math.min(config.maxLocationsPerLineage(), config.maxLocationsUnderEmpress());
        return lineage.activeLocationCount() < cap;
    }

    /**
     * Is there still something to fight over? True when the two hives share a claimed chunk or hold chunks that touch.
     * Cheap enough for the contest cadence: one set lookup per neighbour of the smaller claim set.
     */
    private static boolean stillDisputed(HiveLocation first, HiveLocation second) {
        if (!first.dimension().equals(second.dimension())) {
            return false;
        }
        var smaller = first.claimedChunks().size() <= second.claimedChunks().size()
            ? first.claimedChunks()
            : second.claimedChunks();
        var larger = smaller == first.claimedChunks() ? second.claimedChunks() : first.claimedChunks();
        for (var chunk : smaller) {
            for (var dx = -1; dx <= 1; dx++) {
                for (var dz = -1; dz <= 1; dz++) {
                    if (larger.contains(new ChunkPos(chunk.x + dx, chunk.z + dz))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Do these two hives occupy the same space, or merely the same map? Slabs meet only when a chunk is claimed by both
     * and their bands overlap in Y.
     */
    private static boolean slabsIntersect(HiveLocation first, HiveLocation second) {
        if (!first.dimension().equals(second.dimension())) {
            return false;
        }
        boolean bandsOverlap = first.hiveFloorY() < second.hiveCeilingY()
            && second.hiveFloorY() < first.hiveCeilingY();
        if (!bandsOverlap) {
            return false;
        }
        for (var chunk : first.claimedChunks()) {
            if (second.claimedChunks().contains(chunk)) {
                return true;
            }
        }
        // No shared claim yet, but a shared build box is the same collision one piece later.
        for (var chunk : first.structurePieceByChunk().keySet()) {
            if (second.structurePieceByChunk().containsKey(chunk)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Advances every pending pact and applies its terms. Slab pacts: the weaker hive downs tools for the duration, and
     * hostilities open when the grace expires. Levelled pacts: both hives build on, and hostilities open the moment
     * both can field the minimum. A pact whose other side has died is dropped.
     */
    private static void tickPendingWars(MinecraftServer server) {
        for (var location : new ArrayList<>(HiveLocationRegistry.INSTANCE.all())) {
            if (location.pendingWars().isEmpty()) {
                continue;
            }
            var level = server.getLevel(location.dimension());
            boolean holdingBack = false;

            for (var entry : new ArrayList<>(location.pendingWars().entrySet())) {
                var enemyId = entry.getKey();
                var pact = entry.getValue();
                var enemy = hiveLocation(enemyId);
                if (enemy == null) {
                    location.pendingWars().remove(enemyId);
                    continue;
                }

                // The quarrel can end before the war starts; drop the pact (and the freeze and frozen border) with it.
                if (!stillDisputed(location, enemy)) {
                    location.pendingWars().remove(enemyId);
                    enemy.pendingWars().remove(location.id().value());
                    markLineageDirty(location);
                    markLineageDirty(enemy);
                    Alien.LOGGER.info(
                        "Alien hive war pact between {} and {} DISSOLVED — their ground no longer touches.",
                        location.id(),
                        enemyId
                    );
                    continue;
                }

                if (pact.slabsMeet()) {
                    // The weaker hive stops building and spends the grace growing instead.
                    int ours = CastePopulation.totalTrackedPopulation(location);
                    int theirs = CastePopulation.totalTrackedPopulation(enemy);
                    // Hysteresis: a frozen hive stays frozen until it catches up, and a building one stops only when
                    // clearly behind, so near-equal hives don't flip every cycle.
                    holdingBack |= location.isBuildFrozenForWarPrep()
                        ? ours < theirs
                        : ours < theirs - BUILD_FREEZE_MARGIN;

                    if (level != null && level.getGameTime() - pact.sinceTick() >= SLAB_GRACE_TICKS) {
                        location.pendingWars().remove(enemyId);
                        enemy.pendingWars().remove(location.id().value());
                        declareWar(level, location.id().value(), enemyId);
                    }
                    continue;
                }

                // Levelled overlap: build all you like, but nobody starts until both can field the minimum.
                if (level == null) {
                    continue;
                }
                boolean bothReady =
                    CastePopulation.totalTrackedPopulation(location) >= MINIMUM_MEMBERS_FOR_LEVELLED_WAR
                        && CastePopulation.totalTrackedPopulation(enemy) >= MINIMUM_MEMBERS_FOR_LEVELLED_WAR;
                if (bothReady) {
                    location.pendingWars().remove(enemyId);
                    enemy.pendingWars().remove(location.id().value());
                    declareWar(level, location.id().value(), enemyId);
                    continue;
                }

                // Still short of the minimum when the window ends: extend by three days, at most twice, then fight
                // anyway, so a hive that can never reach it doesn't freeze the border forever.
                if (level.getGameTime() - pact.sinceTick() < SLAB_GRACE_TICKS) {
                    continue;
                }
                if (pact.extensions() >= MAX_LEVELLED_WAR_EXTENSIONS) {
                    location.pendingWars().remove(enemyId);
                    enemy.pendingWars().remove(location.id().value());
                    Alien.LOGGER.info(
                        "Alien hive war between {} and {} commences UNDER STRENGTH — {} extensions spent and neither "
                            + "side reached {}.",
                        location.id(),
                        enemyId,
                        MAX_LEVELLED_WAR_EXTENSIONS,
                        MINIMUM_MEMBERS_FOR_LEVELLED_WAR
                    );
                    declareWar(level, location.id().value(), enemyId);
                    continue;
                }

                // Another three days, written to both sides so their clocks never drift.
                var extended = new HiveLocation.PendingWar(
                    level.getGameTime(),
                    pact.slabsMeet(),
                    pact.extensions() + 1
                );
                location.pendingWars().put(enemyId, extended);
                enemy.pendingWars().put(location.id().value(), extended);
                markLineageDirty(location);
                markLineageDirty(enemy);
                Alien.LOGGER.info(
                    "Alien hive war between {} and {} POSTPONED — extension {}/{}, still mustering toward {} members.",
                    location.id(),
                    enemyId,
                    extended.extensions(),
                    MAX_LEVELLED_WAR_EXTENSIONS,
                    MINIMUM_MEMBERS_FOR_LEVELLED_WAR
                );
            }

            // A hive already at war builds as it likes (tickWars clears the freeze); setting it here too made the
            // flag flip, and log, every cycle.
            if (location.isAtWar()) {
                holdingBack = false;
            }
            if (location.isBuildFrozenForWarPrep() != holdingBack) {
                location.setBuildFrozenForWarPrep(holdingBack);
                markLineageDirty(location);
                Alien.LOGGER.info(
                    "Hive {}: construction {} — {}",
                    location.id(),
                    holdingBack ? "HALTED for war preparation" : "resumed",
                    holdingBack ? "outnumbered by a hive it shares a slab with" : "no longer the weaker side"
                );
            }
        }
    }

    /** An invasion's vent has been opened in the defender's ground: the war starts now (InvasionDispatch). */
    public static void declareInvasionWar(ServerLevel level, HiveLocation invader, HiveLocation defender) {
        invader.pendingWars().remove(defender.id().value());
        defender.pendingWars().remove(invader.id().value());
        declareWar(level, invader.id().value(), defender.id().value());
    }

    /**
     * Locks two hives into a war: each records the other, and the pairing is announced. Symmetric on purpose - a war
     * has no aggressor once it is running, and either side reaching zero members ends it for both.
     */
    private static void declareWar(ServerLevel level, ResourceLocation firstId, ResourceLocation secondId) {
        var first = hiveLocation(firstId);
        var second = hiveLocation(secondId);
        if (first == null || second == null) {
            return; // player claims and dead locations never enter a hive war
        }

        long now = level.getGameTime();
        boolean opened = first.addWarEnemy(secondId, now);
        opened |= second.addWarEnemy(firstId, now);
        if (!opened) {
            return; // already at war - this is just another chunk of the same fight
        }

        markLineageDirty(first);
        markLineageDirty(second);
        makeHostile(first.lineageFactionId(), second.lineageFactionId());
        makeHostile(firstId, secondId);
        // Two empires meeting: each crown pays its own hive up to half strength before the first blow.
        EmpressWarBolster.tryBolster(level, first, second);
        EmpressWarBolster.tryBolster(level, second, first);
        broadcast(
            level,
            "<<Warning>> Alien lifeform hostilities reported, avoid " + coordsOf(warAnchorPos(first, second)),
            net.minecraft.ChatFormatting.DARK_RED,
            AlienSoundEvents.BROADCAST_WAR_SOS.get()
        );
        Alien.LOGGER.info(
            "Alien hive war DECLARED between {} and {} — contested ground is frozen until one side is spent.",
            firstId,
            secondId
        );
    }

    @Override
    public void onContestResolved(ServerLevel level, TerritoryContest contest, ResourceLocation winner, ResourceLocation loser) {
        // A frozen border re-opens its contest every cycle; only genuine transfers are logged.
        if (REASON.equals(contest.reason()) && !isFrozenByWar(winner, loser)) {
            Alien.LOGGER.info(
                "Alien territory war resolved: winner={}, loser={}, chunk=[{}, {}], dimension={}",
                winner,
                loser,
                contest.chunkX(),
                contest.chunkZ(),
                contest.dimension()
            );
        }

        var chunk = contest.chunkPos();

        // While at war the contested chunks freeze: the contest is re-opened and the claim transfer skipped, so ground
        // doesn't flip-flop on power scores.
        if (isFrozenByWar(winner, loser)) {
            Alien.MOD.territory().contests().startContest(level, chunk, contest.attacker(), contest.defender(), REASON);
            return;
        }

        if (HiveLocationIds.isHiveLocationId(loser)) {
            var losingLocation = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(loser));
            if (losingLocation != null && losingLocation.claimedChunks().contains(chunk)) {
                HiveLocationClaims.release(level, losingLocation, chunk);
            }
        }

        if (HiveLocationIds.isHiveLocationId(winner)) {
            var winningLocation = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(winner));
            if (winningLocation != null && winningLocation.isAlive() && !winningLocation.claimedChunks().contains(chunk)) {
                HiveLocationClaims.claim(level, winningLocation, chunk, level.getGameTime());
            }
        }
    }
}
