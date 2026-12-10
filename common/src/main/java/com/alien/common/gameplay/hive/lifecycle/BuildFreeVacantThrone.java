package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.config.BuildFreeMode;
import com.alien.common.gameplay.hive.faction.FactionVariantPolicy;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Build-free mode only: a queen inside a same-strain hive with an empty throne takes it. In this mode she founds where
 * she stands and can't dig or be a daughter, so otherwise she would be refused (SpreadZoneCheck Rule 1) every
 * settlement cycle forever. Normal play deliberately doesn't do this; succession there stays with
 * {@link QueenSuccessionTask} and {@link QueenlessMaturationTask}, whose war and rescue gates apply here too. The seat
 * is empty if {@code founderId} is null or names a royal that is neither loaded nor a member of any hive.
 */
public final class BuildFreeVacantThrone {

    private BuildFreeVacantThrone() {}

    /** True if she took the throne. False changes nothing, so the caller carries on with its own refusal. */
    public static boolean tryTake(Queen queen, @Nullable HiveLocation location) {
        if (!BuildFreeMode.isEnabled(location) || location == null) {
            return false;
        }
        if (!(queen.level() instanceof ServerLevel level)) {
            return false;
        }
        if (!location.isAlive() || location.isInhibited() || location.isExiled()) {
            return false;
        }
        if (!location.dimension().equals(level.dimension())) {
            return false;
        }
        var variant = location.lineageVariantOrNull();
        if (variant == null || !FactionVariantPolicy.variantMatches(queen, variant)) {
            return false; // a rival strain's hive is never hers to rule
        }
        if (AlienTerritoryWarSystem.isExcludedFromQueenReplacement(location)) {
            return false;
        }
        if (location.rescueCampaign() != null) {
            return false; // the hive is still holding out for its captured queen
        }
        if (!isSeatVacant(level, location, queen.getUUID())) {
            return false;
        }

        var previousFounder = location.founderId();
        location.setFounderId(queen.getUUID());
        queen.getLifecyclePhaseManager().assumeVacantThrone(location);
        queen.getLifecyclePhaseManager().clearFoundingHalt();
        QueenSettlementDetector.forget(queen.getUUID());
        markOwningLineageDirty(location);

        Alien.LOGGER.info(
            "Hive (build-free): queen {} took the empty throne of location {} (previous founder {})",
            queen.getUUID(),
            location.id(),
            previousFounder == null ? "none" : previousFounder
        );

        var radiusSq = ANNOUNCE_RADIUS * ANNOUNCE_RADIUS;
        for (var player : level.getPlayers(p -> p.distanceToSqr(queen) <= radiusSq)) {
            player.displayClientMessage(
                Component.literal("The brood bows to a new queen").withStyle(ChatFormatting.DARK_PURPLE),
                true
            );
        }
        return true;
    }

    /** Empty, or naming a royal nothing remembers. An unloaded founder is still a known member and keeps her seat. */
    private static boolean isSeatVacant(ServerLevel level, HiveLocation location, UUID claimant) {
        var founder = location.founderId();
        if (founder == null) {
            return true;
        }
        if (founder.equals(claimant)) {
            return false; // already hers; the caller never gets here in that case
        }
        if (level.getEntity(founder) != null) {
            return false;
        }
        for (var any : HiveLocationRegistry.INSTANCE.all()) {
            for (var members : any.knownMembersByType().values()) {
                if (members.contains(founder)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * The settlement path runs off the queen's tick, not the hive's, so the seat change must mark its lineage dirty or
     * BLib won't save it.
     */
    private static void markOwningLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            lineage.markDirty();
        }
    }

    /** Same radius as the refusal line; she has to have been visible for it to make sense. */
    private static final double ANNOUNCE_RADIUS = 48.0;
}
