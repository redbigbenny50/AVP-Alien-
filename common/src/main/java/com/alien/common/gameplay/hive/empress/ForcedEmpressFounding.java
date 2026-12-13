package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck;
import com.alien.common.gameplay.hive.lifecycle.SpreadZoneResult;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * An empress forced into existence early by feeding a queen a royal jelly block, deliberately faster than the natural
 * route (2x carving, free royal chamber biomass). She founds as a queen and then emerges through
 * {@code EmpressEmergenceRitual}, as a natural empress does, since the founding pipeline is typed to {@code Queen}.
 * Covers a queen in open ground (found then evolve), one evolving in her own hive, and an empress taking a crownless
 * hive or succeeding its queen.
 */
public final class ForcedEmpressFounding {

    /**
     * A forced hive is deliberately shallow: Y 26 to 40, never below 0. That sits above every natural band, so the
     * shortcut costs a hive that is easier to find and fight.
     */
    private static final int FORCED_Y_MIN = 26;

    private static final int FORCED_Y_MAX = 40;

    /** The forced band never goes below this (remapped per dimension). */
    private static final int FORCED_Y_FLOOR = 0;

    /**
     * Rock kept overhead where the ground is low (ocean floors, ravines), so the hive isn't open to the world, which
     * {@code SpreadZoneCheck} Rule 0 refuses. Modest, so it only bites in terrain the band didn't anticipate.
     */
    private static final int MINIMUM_DEPTH_BELOW_SURFACE = 8;

    private ForcedEmpressFounding() {}

    /**
     * Whether this queen may be forced into founding an empress hive where she stands: outside any claim or hive
     * radius, with room to spread. Uses {@code SpreadZoneCheck.wouldAllow}, the same gate a natural queen passes.
     */
    public static boolean canForceHere(Queen queen) {
        if (!(queen.level() instanceof ServerLevel)) {
            return false;
        }
        var standingIn = HiveLocationRegistry.INSTANCE.getByChunk(queen.level().dimension(), queen.chunkPosition());
        if (standingIn != null && standingIn.isAlive()) {
            // The likeliest refusal: she is inside a live claim, and evolveInPlace has usually refused already, so
            // record why.
            lastRefusal = "she is inside another hive's claim - she can only found on unclaimed ground";
            return false;
        }
        var zone = SpreadZoneCheck.evaluate(queen, queen.blockPosition());
        if (zone instanceof SpreadZoneResult.Blocked blocked) {
            // Reuse the founding check's own refusal sentence.
            lastRefusal = blocked.reason();
            return false;
        }
        return true;
    }

    /**
     * Sends her digging down to a shallow anchor; she founds when she arrives, not now. The descent is the existing
     * LOCATION phase ({@code LocationMoveActions}, which also drives the digging clips), and founding on arrival runs
     * the normal spread checks.
     *
     * @return true if she was sent
     */
    public static boolean forceFounding(ServerLevel level, Queen queen) {
        if (!canForceHere(queen)) {
            return false;
        }

        var anchor = pickAnchor(level, queen);
        // Build-free: no descent into rock. Where placed if the config says so, else the open space nearest her that
        // has room for her sack (where she stands if there is none).
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()) {
            var open = com.alien.common.gameplay.hive.config.BuildFreeMode.queenFoundsWherePlaced()
                ? null
                : com.alien.common.gameplay.hive.lifecycle.BuildFreeSiteFinder.find(level, queen.chunkPosition(), queen.getBlockY());
            anchor = open != null ? open : queen.blockPosition();
        }

        queen.getLifecyclePhaseManager().setForcedEmpressPending(true);
        queen.getLifecyclePhaseManager().beginForcedDescent(anchor);

        Alien.LOGGER.info(
            "Hive: {} sent on a forced descent to {} - 2x dig and a free royal chamber on arrival",
            queen.getUUID(),
            anchor
        );
        return true;
    }

    /**
     * Called when a queen founds: if she was a forced one, marks the location and starts her emergence, so she doesn't
     * just stay a queen with a fast dig.
     *
     * @return true if this founding was a forced one
     */
    public static boolean onFounded(
        ServerLevel level,
        Queen queen,
        com.alien.common.gameplay.hive.location.HiveLocation location
    ) {
        // The flag lives on the queen (saved with her), since the location it marks doesn't exist until she founds.
        if (!queen.getLifecyclePhaseManager().isForcedEmpressPending()) {
            return false;
        }
        queen.getLifecyclePhaseManager().setForcedEmpressPending(false);

        location.setForcedEmpressFounding(true);
        beginForcedEmergence(level, queen, location);

        Alien.LOGGER.info(
            "Hive: forced empress {} reached her anchor and founded {} - emergence begins",
            queen.getUUID(),
            location.id()
        );
        return true;
    }

    /**
     * Starts her emergence into an empress on the hive she just founded, reusing {@code EmpressEmergenceRitual}. She is
     * recorded first (crowned if the crown is vacant, else filed as a pretender behind the sovereign), because the
     * ritual reads that to decide which id the empress carries: her own either way.
     */
    public static void beginForcedEmergence(
        ServerLevel level,
        Queen queen,
        com.alien.common.gameplay.hive.location.HiveLocation location
    ) {
        crownForcedEmpress(location, queen.getUUID(), level.getGameTime());
        EmpressEmergenceRitual.start(queen, location.lineageFactionId(), level.getGameTime());
    }

    /**
     * Why the last attempt was refused, shown to the player by the interaction; a bare false looks like a dead click.
     */
    private static String lastRefusal = "";

    public static String lastRefusal() {
        return lastRefusal;
    }

    /**
     * Evolves a queen who already has a hive. If the lineage has no empress she becomes its ruler; otherwise
     * {@code addPretender} files her behind the sovereign. Either way she keeps her own hive.
     *
     * @return true if the evolution started
     */
    public static boolean evolveInPlace(ServerLevel level, Queen queen) {
        var location = HiveLocationRegistry.INSTANCE.getByChunk(queen.level().dimension(), queen.chunkPosition());
        if (location == null || !location.isAlive()) {
            // Not an error by itself (she may be in open ground, forceFounding's job); recorded in case that refuses
            // too.
            lastRefusal = "she is not standing in a living hive";
            return false;
        }
        // Don't require her to be the recorded founder: queens arrive by succession, migration, promotion or recovery.
        // The question is whether an empress already sits on this throne; if so she is a rival (the schism path owns
        // that).
        if (location.hasSittingEmpress()) {
            lastRefusal = "an empress already sits on this hive's throne";
            return false;
        }

        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            return false;
        }

        // Mark the hive as having an evolving queen (a saved marker; cleared when she emerges or the molt is
        // abandoned).
        location.setQueenEvolving(true);

        lineage.addPretender(queen.getUUID(), level.getGameTime());
        lineage.markDirty();

        EmpressEmergenceRitual.start(queen, location.lineageFactionId(), level.getGameTime());

        Alien.LOGGER.info(
            "Hive: queen {} is evolving into an empress in place at {} (sovereign is now {})",
            queen.getUUID(),
            location.id(),
            lineage.empressId()
        );
        return true;
    }

    /** Whether an empress is riding this hive's eggsack as its queen. Only the hive's founder counts, not visitors. */
    private static boolean hasSittingEmpress(com.alien.common.gameplay.hive.location.HiveLocation location) {
        return location.hasSittingEmpress();
    }

    /**
     * An uncrowned empress standing in a hive with a queen takes it over. She takes the lineage crown only when it is
     * vacant; with a sovereign reigning elsewhere she takes the seat as a pretender and the crown stays put (the oldest
     * empress rules). An empress who already rules a lineage is a rival instead ({@code EmpressAbsorption}, through the
     * war system), and an exiled one never takes a hive back.
     */
    public static void tryClaimCrownlessHive(
        com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress
    ) {
        if (!(empress.level() instanceof ServerLevel level)) {
            return;
        }
        // Exile is one-way: she guards her chamber and never takes a hive (or a crown) again.
        if (empress.isExiled()) {
            return;
        }
        var location = HiveLocationRegistry.INSTANCE
            .getByChunk(empress.level().dimension(), empress.chunkPosition());
        if (location == null || !location.isAlive()) {
            return;
        }

        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            return;
        }
        // The test is per-hive occupancy by somebody else, not the lineage crown: a lineage may have an empress
        // elsewhere,
        // and an empress already sitting on her own throne must not be treated as an intruder (that stripped her sack).
        var sitting = location.sittingEmpressId();
        if (sitting != null && !sitting.equals(empress.getUUID())) {
            EmpressSchism.relocate(level, empress, location, lineage);
            return;
        }

        // She must not already be somebody else's sovereign elsewhere.
        for (var factionId : Alien.MOD.factions().getFactionIds(empress.getUUID())) {
            var other = Alien.MOD.factions().get(factionId);
            if (
                other != null
                    && other.data() instanceof LineageFactionData otherLineage
                    && empress.getUUID().equals(otherLineage.empressId())
            ) {
                return;
            }
        }

        var founder = location.founderId();
        if (founder == null) {
            return;
        }
        // Already her own seat (she evolved here, or took it earlier): nothing to take.
        if (empress.getUUID().equals(founder) && empress.getUUID().equals(sitting)) {
            return;
        }

        // Record her first, then evict: a queenless and crownless moment would make QueenSuccessionTask raise a
        // replacement. She is crowned only if the crown is vacant, else filed behind the sovereign.
        var crownedAt = empress.crownedAtGameTime() != 0L ? empress.crownedAtGameTime() : level.getGameTime();
        crownForcedEmpress(location, empress.getUUID(), crownedAt);
        // Record the seat, not just the crown; unloaded-hive occupancy checks read it.
        location.setSittingEmpressId(empress.getUUID());
        // And the founder pointer: the eggsack gate and the displaced queen's "is this my hive" both read it. Left on
        // the queen, the empress never grew a sack here and the queen kept walking back into her old seat.
        location.setFounderId(empress.getUUID());

        for (
            var candidate : level.getEntitiesOfClass(
                com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen.class,
                empress.getBoundingBox().inflate(48.0)
            )
        ) {
            if (founder.equals(candidate.getUUID())) {
                succeedInPlace(level, candidate, empress.getUUID());
                break;
            }
        }

        Alien.LOGGER.info(
            empress.getUUID().equals(lineage.empressId())
                ? "Hive: empress {} assumed the crown of {} by succession"
                : "Hive: empress {} took the seat of {} as a pretender; the sovereign keeps the crown",
            empress.getUUID(),
            location.id()
        );
    }

    /**
     * An empress put into a hive that already has a queen takes over its rule, bank and all. The displaced queen leaves
     * to found a daughter hive without spending one of the hive's {@code maxDaughterHivesPerLocation} slots, but the
     * lineage cap (8 hives) and the normal spread checks still apply. The caller records the incoming empress first
     * (crowned, or a pretender behind the sovereign), so only an empress of no standing in this lineage counts as a
     * rival here.
     *
     * @return true if the succession happened
     */
    public static boolean succeedInPlace(ServerLevel level, Queen displaced, java.util.UUID incomingEmpressId) {
        var location = HiveLocationRegistry.INSTANCE
            .getByChunk(displaced.level().dimension(), displaced.chunkPosition());
        if (location == null || !location.isAlive()) {
            return false;
        }

        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            return false;
        }
        var crown = lineage.empressId();
        if (crown != null && !crown.equals(incomingEmpressId) && !lineage.pretenders().contains(incomingEmpressId)) {
            return false; // neither the crown nor in its line: that is a rival, not a succession
        }

        // She leaves the sack behind; it belongs to the hive she is surrendering.
        displaced.getOvipositorManager().abandonOvipositor();

        // The free daughter: daughterHivesFounded is simply never incremented for her.
        displaced.getLifecyclePhaseManager().rearmAfterHiveLoss();

        Alien.LOGGER.info(
            "Hive: queen {} displaced by an empress at {} - leaving to found without spending a daughter slot",
            displaced.getUUID(),
            location.id()
        );
        return true;
    }

    /**
     * Records her as the lineage's empress when the crown is vacant, otherwise as a pretender behind the reigning
     * sovereign: a second empress never usurps the first.
     */
    public static void crownForcedEmpress(
        com.alien.common.gameplay.hive.location.HiveLocation location,
        java.util.UUID empressId,
        long crownedAtGameTime
    ) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            // No election and no maturity gate for a forced empress; the 8-hive lineage cap still applies afterwards.
            // addPretender crowns her outright when there is no sovereign, and does nothing if she already is it.
            lineage.addPretender(empressId, crownedAtGameTime);
            // This runs from a player interaction, so mark the lineage here rather than wait for the next hive tick.
            lineage.markDirty();
        }
    }

    /**
     * Her own chunk's centre at a forced-band Y, remapped per dimension ({@code remapFromOverworldBand}) and clamped
     * under the local surface. End hives don't dig; {@code enterLocation} handles them.
     */
    private static BlockPos pickAnchor(ServerLevel level, Queen queen) {
        var chunk = queen.chunkPosition();
        var rolled = FORCED_Y_MIN + queen.getRandom().nextInt(FORCED_Y_MAX - FORCED_Y_MIN + 1);

        var profile = DimensionHiveProfiles.get(level);
        rolled = DimensionHiveProfiles.remapFromOverworldBand(rolled, profile);

        // surfaceY, not the raw heightmap: in a ceiled dimension the heightmap is the bedrock roof. NO_SURFACE (the
        // End's
        // void) leaves the band as is.
        var surface = DimensionHiveProfiles.surfaceY(
            level,
            profile,
            chunk.getMiddleBlockX(),
            chunk.getMiddleBlockZ(),
            queen.blockPosition().getY()
        );
        var deepest = surface == DimensionHiveProfiles.NO_SURFACE
            ? rolled
            : Math.min(rolled, surface - MINIMUM_DEPTH_BELOW_SURFACE);

        // The floor is 0 reshaped by the band remap; where the ground is lower than that the ground wins, and it never
        // drops
        // into the void under the terrain.
        var floor = DimensionHiveProfiles.remapFromOverworldBand(FORCED_Y_FLOOR, profile);
        if (surface != DimensionHiveProfiles.NO_SURFACE) {
            floor = Math.min(floor, surface - MINIMUM_DEPTH_BELOW_SURFACE);
        }
        floor = Math.max(floor, com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(level) + 1);

        // The floor must never lift the anchor above low ground (superflat): cap it at the ground, hives only go down.
        var anchor = chunk.getMiddleBlockPosition(Math.max(floor, deepest));
        return com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.neverAboveGround(level, anchor, "forced empress anchor");
    }
}
