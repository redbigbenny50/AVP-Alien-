package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.UUID;

/**
 * Dispatch for {@link HiveParty.AttackParty}: retribution against a player who fought inside this hive's claim (see
 * {@code AttackCampaign}). Needs a vent like {@link BiomassHuntingPartyDispatch}. Wave 1 fires
 * {@code attackPartyWave1DelayTicks} after the intrusion, wave 2 one {@code attackPartyCooldownTicks} later.
 */
public final class AttackPartyDispatch {

    private AttackPartyDispatch() {}

    /** Never closer than this; the party should arrive, not appear mid-swing. */
    private static final int MIN_AMBUSH_CHUNKS = 2;

    /** Beyond this the walk is long enough that the player has moved on anyway. */
    private static final int MAX_AMBUSH_CHUNKS = 6;

    /** After a search around a player finds no ambush spot, wait this long before searching around them again. */
    private static final long FAILED_SEARCH_RETRY_TICKS = 200L;

    /**
     * Per target player: the game time before which no new ambush search runs, after one failed. A failed search reads
     * up to 160 columns (far more in shelf dimensions), and tryRun runs every second while a wave is due. Server thread
     * only; entries are dropped on success, pruned once expired, and cleared when the server stops (a single-player
     * world opened next has an earlier clock).
     */
    private static final java.util.Map<UUID, Long> FAILED_SEARCH_UNTIL = new java.util.HashMap<>();

    /** Forgets every failed-search wait; called when the server stops. */
    public static void clearForServerStop() {
        FAILED_SEARCH_UNTIL.clear();
    }

    public static void tryRun(MinecraftServer server, HiveLocation location, HiveConfig config) {
        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return;
        }

        var currentTick = serverLevel.getGameTime();
        var target = pickTarget(location, config, currentTick);
        if (target == null) {
            return;
        }
        var campaign = location.attackCampaigns().get(target);

        // A vent is required (the hive needs a door onto the world), but the party materializes near the target player
        // rather than at the vent.
        if (PartyVentUtil.findPartyVents(serverLevel, location).isEmpty()) {
            return;
        }

        // No player means no ambush point and no party; also used below to give every member its target.
        var targetPlayer = serverLevel.getPlayerByUUID(target);
        if (targetPlayer == null) {
            return;
        }

        // A creative or spectator target postpones the wave like having no ambush spot: nothing is spent and the wave
        // stays due.
        if (targetPlayer.isCreative() || targetPlayer.isSpectator()) {
            return;
        }

        var retryAt = FAILED_SEARCH_UNTIL.get(target);
        if (retryAt != null && retryAt - currentTick > FAILED_SEARCH_RETRY_TICKS) {
            FAILED_SEARCH_UNTIL.remove(target); // set under a later clock (another world, or time set back): stale
            retryAt = null;
        }
        if (retryAt != null && currentTick < retryAt) {
            return; // the last search around them found nothing; the wave stays due
        }
        var spawnPos = findAmbushPos(serverLevel, targetPlayer);
        if (spawnPos == null) {
            FAILED_SEARCH_UNTIL.values().removeIf(until -> currentTick >= until);
            FAILED_SEARCH_UNTIL.put(target, currentTick + FAILED_SEARCH_RETRY_TICKS);
            return;
        }
        FAILED_SEARCH_UNTIL.remove(target);

        // Scales with claims but is capped by attackPartyMaxSize.
        var attackCap = com.alien.common.gameplay.hive.empress.EmpressCaps.partyCap(
            location,
            config.attackPartyMaxSize(),
            config.attackPartyMaxSizeEmpress()
        );
        var desiredSize = Math.min(
            attackCap,
            Math.max(
                1,
                Math.round(
                    config.attackPartyBaseSize() + config.attackPartySizePerClaimedChunk() * location.claimedChunks().size()
                )
            )
        );

        var composition = drainComposition(location, (int) desiredSize);
        if (composition.getCount() <= 0) {
            return;
        }

        var party = new HiveParty.AttackParty(
            HivePartyId.fresh(),
            location.id(),
            location.dimension(),
            composition,
            currentTick,
            target
        );

        var spawnedCount = materialize(serverLevel, party, spawnPos);
        if (spawnedCount <= 0) {
            refund(location, composition);
            return;
        }

        announce(serverLevel, location, targetPlayer, spawnPos, campaign.wavesSent());

        // Advance the campaign's wave counter.
        campaign.recordWaveSent(currentTick);

        if (targetPlayer != null) {
            for (var memberId : party.materializedMembers().keySet()) {
                var entity = serverLevel.getEntity(memberId);
                if (entity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xenomorph) {
                    xenomorph.setHiveIntruderTarget(targetPlayer);
                }
            }
        }

        location.parties().add(party);
        Alien.LOGGER.info(
            "Hive: dispatched attack party (wave {}) for location {} — {} members targeting player {}",
            campaign.wavesSent(),
            location.id(),
            spawnedCount,
            target
        );
    }

    /**
     * The moment the party lands: a scream and a line telling the player why (shorter on the second wave). The scream
     * plays at the ambush point so it carries direction, and loudly, since the party appears a couple of chunks out.
     */
    private static void announce(
        ServerLevel level,
        HiveLocation location,
        net.minecraft.world.entity.player.Player target,
        BlockPos spawnPos,
        int wavesAlreadySent
    ) {
        level.playSound(
            null,
            spawnPos.getX() + 0.5,
            spawnPos.getY(),
            spawnPos.getZ() + 0.5,
            com.alien.common.registry.init.AlienSoundEvents.ENTITY_QUEEN_SCREAM.get(),
            net.minecraft.sounds.SoundSource.HOSTILE,
            8.0F,
            1.0F
        );

        // Read before recordWaveSent: 0 is the first wave, 1 the second. Worded for the hive's ruler (RoyalText).
        var line = com.alien.common.util.RoyalText.forHive(
            wavesAlreadySent == 0
                ? "A queen has determined you're a threat to her rule..."
                : "The queen still seeks to remove you",
            location
        );

        target.displayClientMessage(
            net.minecraft.network.chat.Component.literal(line).withStyle(net.minecraft.ChatFormatting.DARK_RED),
            false
        );
    }

    /**
     * A place for the party to appear near the target, but not in their base: block light under 8, open to the world
     * ({@code isOpenToWorld}, which rules out roofed rooms and caves), and at least a minimum distance away. Searched
     * in rings outward, nearest legal spot first. Null is a postponement, not a failure; the wave stays due.
     */
    private static @Nullable BlockPos findAmbushPos(ServerLevel level, net.minecraft.world.entity.player.Player target) {
        var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(level);
        var origin = target.blockPosition();

        for (var radius = MIN_AMBUSH_CHUNKS; radius <= MAX_AMBUSH_CHUNKS; radius++) {
            for (var dx = -radius; dx <= radius; dx++) {
                for (var dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue;
                    }

                    var x = origin.getX() + dx * 16 + level.random.nextInt(16);
                    var z = origin.getZ() + dz * 16 + level.random.nextInt(16);
                    // Never read an unloaded column: a shelf dimension's surface walk would load (or generate) it.
                    if (!level.hasChunk(x >> 4, z >> 4)) {
                        continue;
                    }
                    var surfaceY = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles
                        .surfaceY(level, profile, x, z, origin.getY());

                    if (surfaceY == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.NO_SURFACE) {
                        continue;
                    }

                    var pos = new BlockPos(x, surfaceY, z);
                    if (isValidAmbushPos(level, profile, pos)) {
                        return pos;
                    }
                }
            }
        }

        return null;
    }

    private static boolean isValidAmbushPos(
        ServerLevel level,
        com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.Profile profile,
        BlockPos pos
    ) {
        if (!level.getWorldBorder().isWithinBounds(pos)) {
            return false;
        }

        var ground = pos.below();
        if (!level.getBlockState(ground).isFaceSturdy(level, ground, net.minecraft.core.Direction.UP)) {
            return false;
        }

        if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir()) {
            return false;
        }

        if (
            level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, pos) > SurfacePartyLifecycleTask.MAX_VENT_BLOCK_LIGHT
        ) {
            return false;
        }

        return com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isOpenToWorld(level, profile, pos);
    }

    /**
     * The most hostile player whose campaign has a wave due: campaign active, fewer than 2 waves sent, the wave's delay
     * elapsed, and no AttackParty already out against them.
     */
    private static UUID pickTarget(HiveLocation location, HiveConfig config, long currentTick) {
        UUID worst = null;
        var worstScore = Long.MIN_VALUE;

        for (var entry : location.attackCampaigns().entrySet()) {
            var playerId = entry.getKey();
            var campaign = entry.getValue();

            if (!campaign.campaignActive() || campaign.wavesSent() >= 2) {
                continue;
            }

            var waveDue = campaign.wavesSent() == 0
                ? currentTick - campaign.intrusionTick() >= config.attackPartyWave1DelayTicks()
                : currentTick - campaign.lastWaveTick() >= config.attackPartyCooldownTicks();
            if (!waveDue) {
                continue;
            }

            var alreadyTargeted = false;
            for (var party : location.parties()) {
                if (party instanceof HiveParty.AttackParty attackParty && attackParty.targetPlayerId().equals(playerId)) {
                    alreadyTargeted = true;
                    break;
                }
            }
            if (alreadyTargeted) {
                continue;
            }

            // Eligible. Keep the worst of them, not the first found; see hostilityScore.
            var score = hostilityScore(location, playerId, campaign, currentTick);
            if (score > worstScore) {
                worstScore = score;
                worst = playerId;
            }
        }

        return worst;
    }

    /**
     * How much of a problem this player is, so a hive with one party sends it after the right person. Combines dwell
     * (time spent inside while fighting) with familiarity (how long ago the visit ledger first saw them), weighted at a
     * quarter so active damage still comes first.
     */
    private static long hostilityScore(HiveLocation location, UUID playerId, AttackCampaign campaign, long currentTick) {
        var firstSeen = location.territoryVisits().get(playerId);
        var familiarity = firstSeen == null ? 0L : Math.max(0L, currentTick - firstSeen);

        return campaign.dwellTicks() + familiarity / 4L;
    }

    private static EntityReserves drainComposition(HiveLocation location, int desiredCount) {
        var reserves = location.localReserves();
        var composition = new EntityReserves();

        var candidateTypes = new ArrayList<EntityType<?>>();
        for (var type : reserves.getAvailableEntityTypes()) {
            if (
                type.is(AlienEntityTypeTags.WARRIORS)
                    || type.is(AlienEntityTypeTags.PROWLERS)
                    || type.is(AlienEntityTypeTags.CRUSHERS)
                    || type.is(AlienEntityTypeTags.PRAETORIANS)
                    || type.is(AlienEntityTypeTags.PREDALIENS)
            ) {
                candidateTypes.add(type);
            }
        }
        if (candidateTypes.isEmpty()) {
            return composition;
        }

        var drained = 0;
        while (drained < desiredCount) {
            var progressedThisPass = false;
            for (var type : candidateTypes) {
                if (drained >= desiredCount) {
                    break;
                }
                if (reserves.trySpawn(type)) {
                    composition.add(type, 1);
                    drained++;
                    progressedThisPass = true;
                }
            }
            if (!progressedThisPass) {
                break;
            }
        }

        return composition;
    }

    private static void refund(HiveLocation location, EntityReserves composition) {
        for (var type : new ArrayList<>(composition.getAvailableEntityTypes())) {
            var count = composition.getCount(type);
            if (count <= 0) {
                continue;
            }
            location.localReserves().addReturningMember(type, count);
            composition.add(type, -count);
        }
    }

    private static int materialize(ServerLevel level, HiveParty.AttackParty party, BlockPos spawnPos) {
        var spawnedCount = 0;
        for (var type : new ArrayList<>(party.composition().getAvailableEntityTypes())) {
            var count = party.composition().getCount(type);
            for (var i = 0; i < count; i++) {
                var entity = type.create(level);
                if (entity == null) {
                    continue;
                }
                // The vent marks a chunk, not a doorway: surface anywhere standable in that chunk so members never
                // materialize
                // inside solid ground.
                var emergePos = PartyVentUtil.surfaceEmergeSpot(level, spawnPos);
                if (emergePos == null) {
                    // Nowhere dry to surface (an ocean vent). Don't fall back to the vent block; skip, and the member
                    // stays in the
                    // composition to be refunded at resolution.
                    entity.discard();
                    continue;
                }
                var jitterX = emergePos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 2.0;
                var jitterZ = emergePos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 2.0;
                entity.moveTo(jitterX, emergePos.getY(), jitterZ, level.random.nextFloat() * 360.0F, 0.0F);
                if (entity instanceof Mob mob) {
                    // Paid for by its own hive: landing in a rival's claim must not join it.
                    com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil
                        .finalizePrepaidSpawn(
                            level,
                            mob,
                            spawnPos,
                            com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.get(party.sourceLocationId())
                        );
                    mob.setPersistenceRequired();
                }
                level.addFreshEntityWithPassengers(entity);
                if (level.getEntity(entity.getUUID()) != entity) {
                    continue; // another mod cancelled the join: the member stays in the composition, refunded later
                }
                if (entity instanceof com.alien.common.gameplay.entity.living.alien.Alien alien) {
                    alien.setPartyMembership(new PartyMembership(party.sourceLocationId(), party.id()));
                }
                party.trackMaterializedMember(entity.getUUID(), type);
                party.composition().add(type, -1);
                spawnedCount++;
            }
        }
        return spawnedCount;
    }
}
