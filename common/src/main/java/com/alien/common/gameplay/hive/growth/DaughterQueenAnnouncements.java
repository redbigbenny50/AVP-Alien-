package com.alien.common.gameplay.hive.growth;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;

/**
 * The daughter-hive moments players hear, read as one story: raised, arrived (or adopted), or died on the way. Arrival
 * is the line that matters most, since it fires for both the visible and the abstract spread path. Every line is the
 * loud tier (queen scream plus text in the strain's chat colour) sent to the same audience, like the first wild queen's
 * announcement.
 */
public final class DaughterQueenAnnouncements {

    /** Audience for every line here; matches the wild-queen broadcast range. */
    private static final int ANNOUNCE_RANGE_BLOCKS = 256;

    private DaughterQueenAnnouncements() {}

    /**
     * Raised: a heavy has just entered the royal cocoon, about 30 s before she emerges. Visible path only:
     * {@code AbstractSpreadAttempt} mints daughters silently far from players, and {@link #announceArrival} covers
     * those.
     */
    public static void announceRaised(ServerLevel level, Alien candidate) {
        broadcast(level, candidate, "The hive's influence grows... new terrors enter the world");
    }

    /**
     * Arrived: she has founded. Every daughter founds eventually by either spread path, so unlike
     * {@link #announceRaised} this cannot be missed.
     */
    public static void announceArrival(ServerLevel level, Alien queen) {
        broadcast(level, queen, "A new hive takes root... her daughters have found their ground");
    }

    /**
     * Adopted: a lineage has taken in a queen it did not raise. Mostly hibernating wild queens adopted when a
     * same-strain lineage's claims reach them (a whole location gained from nowhere); also a freed captive joining her
     * rescuers, or a queen settling inside another lineage's spread zone.
     */
    public static void announceAdopted(ServerLevel level, Alien queen) {
        broadcast(level, queen, "The hive has discovered a lost daughter and welcomes her, growing their influence");
    }

    /**
     * Adopted at a place rather than a queen: an empress network absorbs a whole lineage. Audience is measured from the
     * absorbed hive, and the colour falls back to NORMAL since a position has no strain.
     */
    public static void announceAdoptedHive(ServerLevel level, net.minecraft.core.BlockPos at) {
        var message = Component
            .literal("The hive has discovered a lost daughter and welcomes her, growing their influence")
            .withStyle(AlienVariantTypes.NORMAL.chatColor());
        var rangeSqr = (double) ANNOUNCE_RANGE_BLOCKS * ANNOUNCE_RANGE_BLOCKS;

        for (var player : level.players()) {
            if (player.blockPosition().distSqr(at) > rangeSqr) {
                continue;
            }
            player.playNotifySound(AlienSoundEvents.ENTITY_QUEEN_SCREAM.get(), SoundSource.MASTER, 1, 1);
            player.sendSystemMessage(message);
        }
    }

    /**
     * Severed: a corridor to an empress network was cut and a lineage fell out of it, so players learn the move worked.
     * The nearest player to the severed hive is credited (nothing records who caused it); with nobody in range the line
     * is skipped. Announced at the severed hive, never her seat.
     */
    public static void announceCorridorSevered(ServerLevel level, net.minecraft.core.BlockPos at) {
        var rangeSqr = (double) ANNOUNCE_RANGE_BLOCKS * ANNOUNCE_RANGE_BLOCKS;

        net.minecraft.server.level.ServerPlayer nearest = null;
        var nearestSqr = Double.MAX_VALUE;
        for (var player : level.players()) {
            if (player.isSpectator()) {
                continue;
            }
            var distSqr = player.blockPosition().distSqr(at);
            if (distSqr <= rangeSqr && distSqr < nearestSqr) {
                nearest = player;
                nearestSqr = distSqr;
            }
        }
        if (nearest == null) {
            return;
        }

        var message = Component
            .literal(nearest.getGameProfile().getName() + "'s efforts have severed a key supply line for the hive")
            .withStyle(AlienVariantTypes.NORMAL.chatColor());

        for (var player : level.players()) {
            if (player.blockPosition().distSqr(at) > rangeSqr) {
                continue;
            }
            player.playNotifySound(AlienSoundEvents.ENTITY_QUEEN_SCREAM.get(), SoundSource.MASTER, 1, 1);
            player.sendSystemMessage(message);
        }
    }

    /**
     * Failed: a landless daughter died before founding. Her mother already paid (jelly, praetorian, a lifetime daughter
     * slot) when the molt started, so it is a real loss worth announcing.
     */
    public static void announceFailed(ServerLevel level, Alien queen) {
        broadcast(level, queen, "The young queen falls... the hive's reach is cut short");
    }

    /**
     * Whether this was a daughter still on her way: she belongs to a lineage (a hive raised her) and no live location
     * names her as founder. Call this before {@code onRoyalDiedClearFounder()}, which clears her founder links and
     * would make any reigning queen look landless.
     */
    public static boolean isLandlessDaughter(Alien queen) {
        if (!queen.getType().is(AlienEntityTypeTags.QUEENS)) {
            return false;
        }

        var hasLineage = false;
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(queen.getUUID())) {
            if (LineageIds.isLineageId(factionId)) {
                hasLineage = true;
                break;
            }
        }
        if (!hasLineage) {
            return false;
        }

        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(queen.getUUID())) {
            if (location.isAlive() && queen.getUUID().equals(location.founderId())) {
                return false;
            }
        }
        return true;
    }

    private static void broadcast(ServerLevel level, Alien royal, String text) {
        var message = Component.literal(text).withStyle(AlienVariantTypes.getFor(royal).chatColor());
        var rangeSqr = (double) ANNOUNCE_RANGE_BLOCKS * ANNOUNCE_RANGE_BLOCKS;

        for (var player : level.players()) {
            if (player.distanceToSqr(royal) > rangeSqr) {
                continue;
            }
            player.playNotifySound(AlienSoundEvents.ENTITY_QUEEN_SCREAM.get(), SoundSource.MASTER, 1, 1);
            player.sendSystemMessage(message);
        }
    }
}
