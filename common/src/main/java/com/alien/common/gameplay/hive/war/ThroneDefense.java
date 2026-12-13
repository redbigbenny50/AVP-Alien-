package com.alien.common.gameplay.hive.war;

import com.alien.Alien;
import com.alien.common.gameplay.hive.economy.CasteResolver;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * The last two rooms. During a hive war a standing guard of heavies holds the throne room. The harbinger stays out of
 * the war and appears only when an enemy is in the raid chamber or throne room, including players the hive is actively
 * defending against ({@code HiveTerritoryAggroTask.intrudersInTerritory}, which skips creative and spectator). Baiting
 * it out and killing it is how a player shuts down raids and scourge jelly.
 */
public final class ThroneDefense {

    /** Cadence: two seconds, so the reveal feels like a reaction to walking in. */
    private static final long INTERVAL_TICKS = 40L;

    /** Heavies held at the throne while the hive is at war. */
    private static final int QUEEN_GUARD_SIZE = 3;

    /** How far the challenge chat line carries; tighter than the roar so it reaches players in the fight. */
    private static final double CHALLENGE_MESSAGE_RANGE = 48.0;

    /** Slack above and below the hive slab when sweeping a chamber for intruders. */
    private static final int SANCTUM_BAND_MARGIN = 8;

    /** How far from the throne a guard counts as on station. */
    private static final double GUARD_STATION_RANGE = 12.0;

    /** Guard caste order: the biggest thing the hive can put in the doorway. */
    private static final List<net.minecraft.tags.TagKey<EntityType<?>>> GUARD_ORDER = List.of(
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.CRUSHERS,
        AlienEntityTypeTags.WARRIORS
    );

    /**
     * How long the sanctum must be clear of hostiles before a revealed harbinger stands down, so stepping out to heal
     * doesn't hand the hive its raid key back.
     */
    private static final long REBANK_QUIET_TICKS = 20L * 60L;

    /** When the sanctum last became free of hostiles, per hive. Absent while anything hostile is present. */
    private static final Map<HiveLocation, Long> SANCTUM_CLEAR_SINCE = Collections.synchronizedMap(new WeakHashMap<>());

    /** Harbingers already revealed, per hive. They stay out until the fight is over. */
    private static final Map<HiveLocation, Set<UUID>> REVEALED = Collections.synchronizedMap(new WeakHashMap<>());

    private ThroneDefense() {}

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    public static void run(ServerLevel level, HiveLocation location) {
        if (!location.isAlive()) {
            REVEALED.remove(location);
            SANCTUM_CLEAR_SINCE.remove(location);
            return;
        }

        // The standing guard is war-only; player raids are answered by the vents and raid machinery.
        if (location.isAtWar()) {
            holdTheThrone(level, location);
        }

        revealHarbingers(level, location);
        rebankIdleHarbingers(level, location);
    }

    /** Throne guards each hive has drawn from its bank, until they die or leave the world. */
    private static final java.util.Map<HiveLocation, java.util.Set<java.util.UUID>> GUARDS_DRAWN =
        Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Saved on each drawn guard (entity tags are written with the mob), so the drawn set can be rebuilt after a
     * restart. Without it a restart forgot every guard away from the throne and drew three more from the bank.
     */
    private static final String THRONE_GUARD_TAG = "avp_alien.throne_guard";

    /** Keeps a standing guard at the queen, drawn from the bank so an offensive never strips the throne room. */
    private static void holdTheThrone(ServerLevel level, HiveLocation location) {
        var throne = thronePos(level, location);
        int standing = 0;
        var counted = new HashSet<java.util.UUID>();
        for (var member : level.getEntitiesOfClass(Mob.class, box(throne, GUARD_STATION_RANGE))) {
            if (isOurs(location, member) && member.getType().is(AlienEntityTypeTags.XENOMORPHS)) {
                standing++;
                counted.add(member.getUUID());
            }
        }
        // Count every guard drawn from the bank until it dies or leaves, not just those near the throne, or guards that
        // chased someone out are replaced every cycle and drain the bank.
        var drawn = GUARDS_DRAWN.computeIfAbsent(location, key -> Collections.synchronizedSet(new HashSet<>()));
        var variant = location.lineageVariantOrNull();
        // The set is memory only: take back any loaded member of a guard caste that carries the saved guard tag.
        if (variant != null) {
            for (var caste : GUARD_ORDER) {
                var type = CasteResolver.entityTypeForCaste(variant, caste);
                var loaded = type == null ? null : location.loadedMembersByType().get(type);
                if (loaded == null) {
                    continue;
                }
                for (var id : List.copyOf(loaded)) {
                    if (
                        !drawn.contains(id)
                            && level.getEntity(id) instanceof Mob guard
                            && guard.isAlive()
                            && guard.getTags().contains(THRONE_GUARD_TAG)
                    ) {
                        drawn.add(id);
                    }
                }
            }
        }
        drawn.removeIf(id -> isGone(level, location, id));
        for (var id : drawn) {
            if (!counted.contains(id)) {
                standing++;
            }
        }
        if (standing >= QUEEN_GUARD_SIZE) {
            return;
        }

        if (variant == null) {
            return;
        }
        for (var caste : GUARD_ORDER) {
            if (standing >= QUEEN_GUARD_SIZE) {
                return;
            }
            var type = CasteResolver.entityTypeForCaste(variant, caste);
            if (type == null || location.localReserves().getReliableCount(type) <= 0) {
                continue;
            }
            var guard = HiveLoadedSpawner.trySpawnFromReserves(level, location, type, throne);
            if (guard instanceof Mob mob) {
                drawn.add(mob.getUUID());
                mob.addTag(THRONE_GUARD_TAG);
                if (location.isInLastStand()) {
                    WarMobilization.applyLastStand(mob);
                }
                standing++;
            }
        }
    }

    /**
     * The reveal: if an enemy is standing in one of the hive's raid chambers or its throne room, puts a harbinger
     * there, once per chamber, and only while that harbinger is alive.
     */
    private static void revealHarbingers(ServerLevel level, HiveLocation location) {
        var revealed = REVEALED.computeIfAbsent(location, key -> Collections.synchronizedSet(new HashSet<>()));
        revealed.removeIf(id -> isGone(level, location, id));

        var variant = location.lineageVariantOrNull();
        var type = variant == null ? null : CasteResolver.entityTypeForCaste(variant, AlienEntityTypeTags.HARBINGERS);

        // This set is memory only, so a restart forgets who was revealed. Harbingers otherwise live in the bank, so one
        // of ours standing in the world is one that came out: track it again so it can stand down later. Owned ones
        // (named, leashed, ridden, held) are left loose on purpose and are not taken back. Nor are raiders and party
        // members: their raid or party refunds them itself, so banking one here would count it twice.
        if (type != null) {
            var loose = location.loadedMembersByType().get(type);
            if (loose != null) {
                for (var id : List.copyOf(loose)) {
                    if (
                        level.getEntity(id) instanceof Mob harbinger
                            && harbinger.isAlive()
                            && !isOwned(harbinger)
                            && !onOutingElsewhere(harbinger)
                    ) {
                        revealed.add(id);
                    }
                }
            }
        }
        if (!revealed.isEmpty()) {
            return; // One is already out; the hive doesn't stack them.
        }

        if (type == null || location.localReserves().getReliableCount(type) <= 0) {
            return; // None bred yet: the raid chamber has to have produced one.
        }

        var hostiles = hostilesFor(level, location);
        if (hostiles.isEmpty()) {
            return; // Nothing hostile is loaded.
        }

        // Build-free: no throne room, so the reaction is to an enemy coming within buildFreeHarbingerRevealRadius
        // blocks of the queen herself (or the hive centre while she is not loaded), and the harbinger appears in a
        // free spot beside her rather than at a chunk's middle, which in a prebuilt map is often inside a wall.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()) {
            var anchor = queenOrCentre(level, location);
            var radius = Math.max(1, HiveLocationRegistry.INSTANCE.config().buildFreeHarbingerRevealRadius());
            var intruder = intruderNear(level, anchor, radius, hostiles);
            if (intruder == null) {
                return;
            }
            var at = freeCellNear(level, type, anchor);
            var spawned = HiveLoadedSpawner.trySpawnFromReserves(level, location, type, at);
            if (!(spawned instanceof Mob harbinger)) {
                return;
            }
            if (location.isInLastStand()) {
                WarMobilization.applyLastStand(harbinger);
            }
            harbinger.setTarget(intruder);
            revealed.add(harbinger.getUUID());
            announceChallenge(level, harbinger);
            Alien.LOGGER.info(
                "War: hive {} revealed a harbinger at {} - an enemy came within {} blocks of its queen.",
                location.id(),
                at,
                radius
            );
            return;
        }

        for (var chunk : sanctumChunks(location)) {
            var intruder = intruderIn(level, location, chunk, hostiles);
            if (intruder == null) {
                continue;
            }
            var at = new BlockPos(chunk.getMiddleBlockX(), intruder.blockPosition().getY(), chunk.getMiddleBlockZ());
            var spawned = HiveLoadedSpawner.trySpawnFromReserves(level, location, type, at);
            if (!(spawned instanceof Mob harbinger)) {
                return;
            }
            if (location.isInLastStand()) {
                WarMobilization.applyLastStand(harbinger);
            }
            harbinger.setTarget(intruder);
            revealed.add(harbinger.getUUID());
            announceChallenge(level, harbinger);
            Alien.LOGGER.info(
                "War: hive {} revealed a harbinger at [{}, {}] — an enemy reached its {}.",
                location.id(),
                chunk.x,
                chunk.z,
                isThroneChunk(location, chunk) ? "queen's chamber" : "raid chamber"
            );
            return;
        }
    }

    /** The queen's position if she is loaded, else the hive's founding centre. */
    private static BlockPos queenOrCentre(ServerLevel level, HiveLocation location) {
        var founderId = location.founderId();
        if (founderId != null && level.getEntity(founderId) instanceof Mob queen && queen.isAlive()) {
            return queen.blockPosition();
        }
        return location.centerPos();
    }

    /** A living enemy within {@code radius} blocks of {@code anchor}, or null. */
    @Nullable
    private static net.minecraft.world.entity.LivingEntity intruderNear(
        ServerLevel level,
        BlockPos anchor,
        int radius,
        Set<UUID> enemyMembers
    ) {
        var radiusSqr = (double) radius * radius;
        var centre = net.minecraft.world.phys.Vec3.atCenterOf(anchor);
        for (var candidate : level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, new AABB(anchor).inflate(radius))) {
            if (
                candidate.isAlive() && enemyMembers.contains(candidate.getUUID()) && candidate.position().distanceToSqr(centre) <= radiusSqr
            ) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * A cell near {@code anchor} where the harbinger fits: solid ground below and nothing in its body's box. Searches
     * outward a few blocks, then falls back to the anchor itself (the queen stands there, so it is open).
     */
    private static BlockPos freeCellNear(ServerLevel level, EntityType<?> type, BlockPos anchor) {
        var pos = new BlockPos.MutableBlockPos();
        for (var r = 1; r <= 5; r++) {
            for (var dx = -r; dx <= r; dx++) {
                for (var dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue; // this ring only
                    }
                    for (var dy = -2; dy <= 2; dy++) {
                        pos.set(anchor.getX() + dx, anchor.getY() + dy, anchor.getZ() + dz);
                        if (!level.hasChunkAt(pos)) {
                            continue;
                        }
                        var below = pos.below();
                        if (level.getBlockState(below).getCollisionShape(level, below).isEmpty()) {
                            continue;
                        }
                        if (
                            level.noCollision(type.getSpawnAABB(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5))
                                && level.getFluidState(pos).isEmpty()
                        ) {
                            return pos.immutable();
                        }
                    }
                }
            }
        }
        return anchor;
    }

    /** The only two rooms that pull a harbinger: the raid chambers and the queen's own. */
    private static List<ChunkPos> sanctumChunks(HiveLocation location) {
        var chunks = new ArrayList<ChunkPos>();

        // Build-free: there is no throne chamber, so the sanctum is the ground around the queen (a configured radius).
        // Keyed to her position so it stays a reaction to reaching her, not a hive-wide alarm.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            var radius = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.config()
                .buildFreeHarbingerRevealRadius();
            var center = new ChunkPos(location.centerPos());
            var chunkRadius = Math.max(0, radius >> 4);
            for (var dx = -chunkRadius; dx <= chunkRadius; dx++) {
                for (var dz = -chunkRadius; dz <= chunkRadius; dz++) {
                    chunks.add(new ChunkPos(center.x + dx, center.z + dz));
                }
            }
            return chunks;
        }

        for (var entry : location.structurePieceByChunk().entrySet()) {
            var id = entry.getValue();
            if (id.contains("chamber_raid") || id.contains("core")) {
                chunks.add(entry.getKey());
            }
        }
        return chunks;
    }

    private static boolean isThroneChunk(HiveLocation location, ChunkPos chunk) {
        // Build-free: the queen's own chunk is the throne.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            return chunk.equals(new ChunkPos(location.centerPos()));
        }
        var id = location.structurePieceByChunk().get(chunk);
        return id != null && id.contains("core");
    }

    /** A living enemy member standing in the given chunk. Y is clamped to the hive's slab, where the chambers are. */
    @Nullable
    private static net.minecraft.world.entity.LivingEntity intruderIn(
        ServerLevel level,
        HiveLocation location,
        ChunkPos chunk,
        Set<UUID> enemyMembers
    ) {
        if (enemyMembers.isEmpty()) {
            return null;
        }
        var box = new AABB(
            chunk.getMinBlockX(),
            Math.max(level.getMinBuildHeight(), location.hiveFloorY() - SANCTUM_BAND_MARGIN),
            chunk.getMinBlockZ(),
            chunk.getMaxBlockX() + 1,
            Math.min(level.getMaxBuildHeight(), location.hiveCeilingY() + SANCTUM_BAND_MARGIN),
            chunk.getMaxBlockZ() + 1
        );
        // LivingEntity, not Mob: players aren't Mobs.
        for (var candidate : level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box)) {
            if (candidate.isAlive() && enemyMembers.contains(candidate.getUUID())) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * The roar and the chat line when the harbinger comes out. The line goes only to nearby survival and adventure
     * players, since the trigger already ignores creative and spectator.
     */
    private static void announceChallenge(ServerLevel level, Mob harbinger) {
        level.playSound(
            null,
            harbinger.getX(),
            harbinger.getY(),
            harbinger.getZ(),
            com.alien.common.registry.init.AlienSoundEvents.ENTITY_HARBINGER_ROAR_3.get(),
            net.minecraft.sounds.SoundSource.HOSTILE,
            8.0F,
            1.0F
        );

        var line = net.minecraft.network.chat.Component
            .literal("The harbinger accepts your challenge.")
            .withStyle(net.minecraft.ChatFormatting.DARK_RED);

        var rangeSqr = CHALLENGE_MESSAGE_RANGE * CHALLENGE_MESSAGE_RANGE;

        for (var player : level.players()) {
            if (player.isCreative() || player.isSpectator()) {
                continue;
            }
            if (player.distanceToSqr(harbinger) > rangeSqr) {
                continue;
            }
            player.displayClientMessage(line, false);
        }
    }

    /**
     * Everything this hive would fight inside its walls: members of hives it is at war with, plus the intruders it is
     * fielding vent defenders against ({@code HiveTerritoryAggroTask.intrudersInTerritory}, the single definition).
     */
    private static Set<UUID> hostilesFor(ServerLevel level, HiveLocation location) {
        var hostiles = new HashSet<>(enemyMembers(location));

        for (
            var intruder : com.alien.common.gameplay.hive.tick.HiveTerritoryAggroTask
                .intrudersInTerritory(level, location)
        ) {
            hostiles.add(intruder.getUUID());
        }

        return hostiles;
    }

    /**
     * A revealed harbinger that nothing is fighting any more goes back in the bank, as a count (like
     * {@code StrandedMemberRecovery.bankAndRemove}, with the same brood fallback).
     */
    private static void rebankIdleHarbingers(ServerLevel level, HiveLocation location) {
        var revealed = REVEALED.get(location);
        if (revealed == null || revealed.isEmpty()) {
            SANCTUM_CLEAR_SINCE.remove(location);
            return;
        }

        if (!hostilesFor(level, location).isEmpty()) {
            SANCTUM_CLEAR_SINCE.remove(location);
            return;
        }

        var since = SANCTUM_CLEAR_SINCE.putIfAbsent(location, level.getGameTime());
        if (since == null || level.getGameTime() - since < REBANK_QUIET_TICKS) {
            return;
        }

        SANCTUM_CLEAR_SINCE.remove(location);

        for (var id : Set.copyOf(revealed)) {
            revealed.remove(id);

            if (
                !(level.getEntity(id) instanceof com.alien.common.gameplay.entity.living.alien.Alien harbinger)
                    || !harbinger.isAlive()
            ) {
                continue;
            }

            // Never bank a harbinger someone owns (named, leashed or ridden): banking discards the body. It is dropped
            // from tracking instead and lives on as a loose member. One that joined a raid or party since is that
            // outing's to refund.
            if (isOwned(harbinger) || onOutingElsewhere(harbinger)) {
                continue;
            }

            // Whole when it carries its own genes; kept in the world if the hive refuses it outright.
            if (!location.localReserves().bankLiveMember(harbinger)) {
                continue;
            }

            harbinger.discard();
            Alien.LOGGER.info(
                "War: hive {} stood its harbinger down - the attack is over, banked back into reserves.",
                location.id()
            );
        }
    }

    /** Every member of every hive we are at war with, collected once per cycle. */
    private static Set<UUID> enemyMembers(HiveLocation location) {
        var members = new HashSet<UUID>();
        for (var enemyId : location.warEnemies()) {
            var enemy = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(enemyId));
            if (enemy == null) {
                continue;
            }
            for (var set : enemy.loadedMembersByType().values()) {
                members.addAll(set);
            }
        }
        return members;
    }

    /** In a raid convoy or a party, which refunds it to the bank itself when it ends. */
    private static boolean onOutingElsewhere(Mob mob) {
        return mob instanceof com.alien.common.gameplay.entity.living.alien.Alien alien
            && (alien.convoyMembership() != null || alien.partyMembership() != null);
    }

    /** Named, leashed, ridden or held: someone owns it, so it is never banked or tracked as revealed. */
    private static boolean isOwned(Mob mob) {
        return mob.hasCustomName() || mob.isPassenger() || mob.isLeashed()
            || com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(mob);
    }

    /**
     * True once a tracked harbinger or guard is really gone. A loaded one counts while alive. One that isn't loaded
     * (its chunk unloaded, or it walked out of range) is kept while the hive still knows it as a member: a death or
     * discard drops it from the hive's known members, an unload does not.
     */
    private static boolean isGone(ServerLevel level, HiveLocation location, UUID id) {
        var entity = level.getEntity(id);
        if (entity != null) {
            return !(entity instanceof Mob) || !entity.isAlive();
        }
        for (var members : location.knownMembersByType().values()) {
            if (members.contains(id)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isOurs(HiveLocation location, Mob member) {
        return isMember(location, member);
    }

    private static boolean isMember(HiveLocation location, Mob member) {
        var members = location.loadedMembersByType().get(member.getType());
        return members != null && members.contains(member.getUUID());
    }

    /** The throne: the hive floor at its centre (the core piece). */
    private static BlockPos thronePos(net.minecraft.world.level.Level level, HiveLocation location) {
        var centre = location.centerPos();
        // throneFloorY, not hiveFloorY: in build-free the latter is inside rock under the queen.
        return new BlockPos(centre.getX(), location.throneFloorY(level) + 1, centre.getZ());
    }

    private static AABB box(BlockPos centre, double range) {
        return new AABB(centre).inflate(range);
    }
}
