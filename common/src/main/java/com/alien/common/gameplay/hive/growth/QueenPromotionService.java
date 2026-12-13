package com.alien.common.gameplay.hive.growth;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.Crusher;
import com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian.Praetorian;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.economy.JellyVatDisplay;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.model.lifecycle.growth.CocooningConfig;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

/**
 * Raises one of the hive's heavies into a founding queen, in the world, where players can see and interrupt it. Picks a
 * praetorian (a crusher only if none is spare), pays royal jelly and starts a royal cocoon via
 * {@link com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager}; a queen steps out and goes looking for
 * somewhere to dig. Twice per hive, ever. Irradiated hives never promote (their queen can't found) and fall through to
 * the abstract spread. This is the loaded half of hive spread; {@link AbstractSpreadAttempt} is the unloaded half (and
 * the fallback when no heavy is loaded). Both charge the same jelly and allowance, share one spread cooldown and the
 * seven-day daughter gate, so they can't both fire for one daughter.
 */
public final class QueenPromotionService {

    private QueenPromotionService() {}

    /**
     * Seven Minecraft days (168,000 ticks) between a hive's two lifetime daughters. Separate from, and far longer than,
     * the shared {@code lineageSpreadCooldownTicks} (30 minutes) bookkeeping guard.
     */
    static final long DAUGHTER_COOLDOWN_TICKS = 7L * 24_000L;

    /** Returns true if a promotion was started this tick. */
    public static boolean tryPromote(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        HiveConfig config,
        long currentTick
    ) {
        if (!location.isAlive() || location.isExiled()) {
            return false;
        }
        if (
            location.daughterHivesFounded() >= com.alien.common.gameplay.hive.config.BuildFreeMode.daughterSlots(
                location,
                config.maxDaughterHivesPerLocation()
            )
        ) {
            return false;
        }
        if (lineage.activeLocationCount() >= config.maxLocationsPerLineage()) {
            return false;
        }
        if (lineage.empressId() != null && lineage.activeLocationCount() >= config.maxLocationsUnderEmpress()) {
            return false;
        }
        if (CastePopulation.totalTrackedPopulation(location) < config.minimumPopulationForHiveSpread()) {
            return false;
        }
        // Shares AbstractSpreadAttempt's cooldown on purpose: one hive, one spread clock, whichever half runs it.
        var lastSpread = location.lastAbstractSpreadTick();
        if (lastSpread > 0L && currentTick < lastSpread + config.lineageSpreadCooldownTicks()) {
            return false;
        }
        // And the seven-day gate between a hive's two daughters. Both clocks are kept: the shared one stops
        // double-counting, this one is the design pacing.
        var lastDaughter = location.lastDaughterFoundedTick();
        if (lastDaughter > 0L && currentTick < lastDaughter + DAUGHTER_COOLDOWN_TICKS) {
            return false;
        }

        // Bank plus loaded royal vats, without moving any jelly yet (irradiated hives count their bank only).
        var jellyCost = config.queenPromotionJellyCost();
        var jellyType = com.alien.common.gameplay.block.jelly.JellyType.ROYAL;
        if (!JellyVatDisplay.canCover(level, location, jellyCost, jellyType)) {
            return false;
        }

        // Irradiated has a queen type, but an irradiated queen can never found, so its hives never raise one.
        var queenType = Queen.getType(lineage.variant());
        if (
            queenType == null
                || lineage.variant() == com.alien.common.model.alien.variant.AlienVariant.IRRADIATED
        ) {
            return false;
        }

        var candidate = pickPromotable(level, location, lineage);
        if (candidate == null) {
            return false;
        }

        // The promotion is certain now: only here are the vats drawn into the bank.
        JellyVatDisplay.coverShortfall(level, location, jellyCost);
        if (location.royalJelly() < jellyCost) {
            return false;
        }

        var moltTicks = (int) Math.max(1L, config.queenPromotionMoltTicks());
        candidate.getCocoonManager().prepare(queenType, null, new CocooningConfig(moltTicks, moltTicks));

        location.setRoyalJelly(location.royalJelly() - config.queenPromotionJellyCost());
        location.setDaughterHivesFounded(location.daughterHivesFounded() + 1);
        location.setLastAbstractSpreadTick(currentTick);
        // Stamped when the slot is spent, not when the queen arrives: the cost commits when the molt starts, so a queen
        // killed en route still costs both the slot and the wait.
        location.setLastDaughterFoundedTick(currentTick);

        Alien.LOGGER.info(
            "Hive: {} is raising a {} into a founding queen at {} - daughter {}/{}",
            location.id(),
            candidate.getType().getDescriptionId(),
            candidate.blockPosition(),
            location.daughterHivesFounded(),
            com.alien.common.gameplay.hive.config.BuildFreeMode.daughterSlots(location, config.maxDaughterHivesPerLocation())
        );

        DaughterQueenAnnouncements.announceRaised(level, candidate);

        return true;
    }

    /**
     * A loaded, idle heavy belonging to this hive. Praetorian first; a crusher only when there is no praetorian to
     * give. Anything already mid-molt is skipped, or jelly would be charged for a promotion that never starts. So is a
     * heavy that is away (outside the claim, on a party or convoy), fighting, held, or a player's specimen.
     */
    private static @Nullable Xenomorph pickPromotable(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage
    ) {
        var praetorian = firstIdleOfType(level, location, Praetorian.getType(lineage.variant()));
        return praetorian != null ? praetorian : firstIdleOfType(level, location, Crusher.getType(lineage.variant()));
    }

    private static @Nullable Xenomorph firstIdleOfType(
        ServerLevel level,
        HiveLocation location,
        @Nullable EntityType<?> type
    ) {
        if (type == null) {
            return null;
        }

        var members = location.loadedMembersByType().get(type);
        if (members == null) {
            return null;
        }

        for (var memberId : members) {
            if (!(level.getEntity(memberId) instanceof Xenomorph xenomorph) || !xenomorph.isAlive()) {
                continue;
            }
            if (xenomorph.getCocoonManager().shouldRunCocoonAction() || !isFreeToPromote(level, location, xenomorph)) {
                continue;
            }
            return xenomorph;
        }

        return null;
    }

    private static boolean isFreeToPromote(ServerLevel level, HiveLocation location, Xenomorph heavy) {
        if (
            !location.claimedChunks().contains(heavy.chunkPosition())
                || heavy.partyMembership() != null
                || heavy.convoyMembership() != null
                || heavy.hasCustomName()
                || heavy.isPoisoned()
                || heavy.getTarget() != null
                || heavy.isPassenger()
                || heavy.isLeashed()
                // Chained, corded, netted, frozen solid or AI off: someone holds it or it can't move to its cocoon.
                || com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(heavy)
        ) {
            return false;
        }
        // Costliest last: a caged specimen.
        return !com.alien.common.gameplay.hive.containment.ContainmentDetector.isContained(level, heavy);
    }
}
