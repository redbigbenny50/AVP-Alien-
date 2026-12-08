package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Resolves {@link HiveParty.AttackParty} on {@code HiveLocationLoadedTickTask}'s 20-tick cadence: when
 * {@code config.attackPartyDurationTicks()} elapses or the target is dead or gone from the dimension. Survivors return
 * through the nearest hive vent before refunding to reserves. Mirrors {@link BiomassHuntingPartyLifecycleTask}; the
 * per-target dispatch cooldown is left alone so it outlives the party.
 */
public final class AttackPartyLifecycleTask {

    private AttackPartyLifecycleTask() {}

    public static void run(MinecraftServer server, HiveLocation location, HiveConfig config) {
        if (location.parties().isEmpty()) {
            return;
        }

        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return;
        }

        var currentTick = serverLevel.getGameTime();

        var iterator = location.parties().iterator();
        while (iterator.hasNext()) {
            var party = iterator.next();
            if (!(party instanceof HiveParty.AttackParty attackParty)) {
                continue;
            }

            var durationElapsed = currentTick - attackParty.dispatchedTick() >= config.attackPartyDurationTicks();
            var targetGone = isTargetGone(serverLevel, attackParty);

            if (!durationElapsed && !targetGone) {
                continue;
            }

            resolve(serverLevel, location, attackParty, config);
            iterator.remove();
        }
    }

    /** True if the target player is dead or no longer present in this dimension (so there's nothing left to hunt). */
    private static boolean isTargetGone(ServerLevel serverLevel, HiveParty.AttackParty party) {
        var target = serverLevel.getPlayerByUUID(party.targetPlayerId());
        return target == null || !target.isAlive();
    }

    /**
     * She stops hunting, and says so. Vanilla raids have no victory sound, so this borrows the challenge-complete
     * fanfare.
     */
    private static void relent(ServerLevel level, net.minecraft.world.entity.player.Player target) {
        level.playSound(
            null,
            target.getX(),
            target.getY(),
            target.getZ(),
            net.minecraft.sounds.SoundEvents.UI_TOAST_CHALLENGE_COMPLETE,
            net.minecraft.sounds.SoundSource.PLAYERS,
            1.0F,
            1.0F
        );

        target.displayClientMessage(
            net.minecraft.network.chat.Component
                .literal("Her majesty relents... for now")
                .withStyle(net.minecraft.ChatFormatting.GOLD),
            false
        );

        if (target instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            com.alien.common.data.AlienAdvancements.WITHSTAND_ATTACK_PARTY.grant(serverPlayer);
        }
    }

    private static void resolve(
        ServerLevel serverLevel,
        HiveLocation location,
        HiveParty.AttackParty party,
        HiveConfig config
    ) {
        // Campaign clearing: the hive stops hunting a player when a wave kills them, or they survive the second wave.
        // Surviving wave 1 alone does not clear; wave 2 still comes.
        var campaign = location.attackCampaigns().get(party.targetPlayerId());
        if (campaign != null) {
            var target = serverLevel.getPlayerByUUID(party.targetPlayerId());
            // Logging out is not dying: getPlayerByUUID is null for an offline player too. The wave still goes home,
            // but the campaign survives the logout unless this was already the final wave.
            var targetDead = target != null && !target.isAlive();
            if (targetDead || campaign.wavesSent() >= 2) {
                campaign.markCleared();

                // Only a survivor is told it is over; telling a corpse would read as taunting.
                if (!targetDead && target != null) {
                    relent(serverLevel, target);
                }

                Alien.LOGGER.info(
                    "Hive: retribution campaign against player {} cleared at location {} ({})",
                    party.targetPlayerId(),
                    location.id(),
                    targetDead ? "target defeated" : "survived final wave"
                );
            }
        }

        // One shared return path; see PartyReturn.
        PartyReturn.returnHome(serverLevel, location, party, nearestVent(serverLevel, location, config));

        Alien.LOGGER.info("Hive: attack party resolved for location {} (target {})", location.id(), party.targetPlayerId());
    }

    private static BlockPos nearestVent(ServerLevel serverLevel, HiveLocation location, HiveConfig config) {
        // Home is any door onto the world (surface or frontier); never an interior duct the survivors can't walk to.
        var surfaceVents = PartyVentUtil.findPartyVents(serverLevel, location);
        if (!surfaceVents.isEmpty()) {
            return closestTo(surfaceVents, location.centerPos());
        }
        return null;
    }

    private static BlockPos closestTo(java.util.List<BlockPos> candidates, BlockPos reference) {
        BlockPos closest = null;
        var closestDistSqr = Double.MAX_VALUE;
        for (var candidate : candidates) {
            var distSqr = candidate.distSqr(reference);
            if (distSqr < closestDistSqr) {
                closestDistSqr = distSqr;
                closest = candidate;
            }
        }
        return closest;
    }
}
