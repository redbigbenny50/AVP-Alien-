package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/**
 * Forces a young queen (or empress) to found her hive where she stands, in one action, for survival players. The skip
 * commands don't chain and found at her dug anchor, so this drops her straight to the handoff at her current position.
 * The surface rule is waived, but another hive's territory is still refused so hives never overlap.
 */
public final class ForcedQueenSettlement {

    private ForcedQueenSettlement() {}

    /** Shown when the spot is inside another hive's reach, so a consumed block's refusal is explained. */
    public static final String TERRITORY_REFUSAL =
        "Hive influence detected - clear the other hive or move this queen's location";

    /**
     * Whether this royal can still be forced: any queen or empress with no live hive of her own, whatever her phase.
     * Takes a Xenomorph because Empress does not extend Queen.
     */
    public static boolean isForceable(Xenomorph queen) {
        // The irradiated strain never founds (HiveLocationFoundingService refuses it), so the jelly can't make her.
        if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(queen)) {
            return false;
        }

        // Captivity and incapacitation live on the concrete royals, so they are asked per type. Only held (chained,
        // inhibited, on a capture chain) or downed refuse; the release/arrival grace is skipped on purpose, since
        // force() still refuses inside a live claim and wherever spacing forbids.
        if (queen instanceof Queen realQueen && QueenCaptivity.isHeld(realQueen)) {
            return false;
        }

        if (
            queen instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress
                && (empress.isExiled() || empress.isIncapacitated())
        ) {
            return false;
        }

        return !hasLiveHive(queen);
    }

    /** Whether a live hive names her as its founder; a destroyed hive's record may still carry her id. */
    private static boolean hasLiveHive(Xenomorph queen) {
        var uuid = queen.getUUID();
        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(uuid)) {
            if (uuid.equals(location.founderId()) && location.isAlive()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Drops her into the handoff where she stands and founds there.
     *
     * @return null on success, or the reason to show the player.
     */
    public static @Nullable String force(ServerLevel level, Xenomorph queen, @Nullable Player player) {
        if (!isForceable(queen)) {
            // Report the actual reason: captive, downed or inside the release/arrival grace each say themselves.
            if (queen instanceof Queen royal && QueenCaptivity.isCaptive(royal)) {
                return "She is held captive - free her first";
            }
            if (queen instanceof Queen royal && royal.isIncapacitated()) {
                return "She is downed - let her recover first";
            }
            if (hasLiveHive(queen)) {
                return "She already rules a hive";
            }
            if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(queen)) {
                return "Irradiated queens never found a hive";
            }
            return "She is in no state to found a hive right now";
        }

        var pos = queen.blockPosition();

        // The cheap, likely case first: standing inside a live claim.
        var standingIn = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), queen.chunkPosition());
        if (standingIn != null && standingIn.isAlive()) {
            return TERRITORY_REFUSAL;
        }

        // Rule 0 waived, Rule 1 enforced. Spacing, rival lineages and existing claims all still answer here.
        var result = SpreadZoneCheck.evaluate(queen, pos, true);
        if (result instanceof SpreadZoneResult.Blocked) {
            return TERRITORY_REFUSAL;
        }

        // Only now is the phase machine touched, so a refusal above never leaves her half-converted. A queen is dropped
        // into her terminal lifecycle phase; an empress has no lifecycle and only abandons any descent in progress.
        if (queen instanceof Queen realQueen) {
            // Clear her release grace only after every refusal has passed, or the founding service would refuse her
            // again.
            realQueen.startCaptiveGrace(0, false);
            realQueen.getLifecyclePhaseManager().forceHandoffWhereStanding();
        } else if (queen instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress) {
            empress.clearDescent();
        }

        var locationId = HiveLocationFoundingService.foundFromResult(queen, pos, result);
        if (locationId == null) {
            Alien.LOGGER.warn(
                "Forced settlement: queen {} was committed to the handoff at {} but founding returned no location",
                queen.getUUID(),
                pos
            );
            return "She takes the jelly, but something went wrong founding here (see the server log)";
        }

        // Mark the hive as founded in place, so daughter siting never re-sites it (and her) underground.
        var founded = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.get(locationId);
        if (founded != null) {
            founded.markFoundInPlace();
            var faction = Alien.MOD.factions().get(founded.lineageFactionId());
            if (faction != null && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage) {
                lineage.markDirty();
            }
        }
        if (queen instanceof Queen settled) {
            settled.setDaughterSitingDone(true);
        }

        Alien.LOGGER.info(
            "Forced settlement: queen {} founded location {} at {} - forced by {}",
            queen.getUUID(),
            locationId,
            pos,
            player == null ? "unknown" : player.getName().getString()
        );

        if (player != null) {
            // Chat as well, to match the refusals, so a player who missed the action bar still sees the outcome.
            player.displayClientMessage(
                Component.literal("She settles here. The hive begins.")
                    .withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE),
                false
            );
        }

        return null;
    }
}
