package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.economy.IrradiatedHiveRules;
import com.alien.common.gameplay.hive.faction.FactionAesthetics;
import com.alien.common.gameplay.hive.faction.FactionNaming;
import com.alien.common.gameplay.hive.faction.HiveLocationFactionProvisioner;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.gameplay.hive.faction.VariantFactionRegistry;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.init.AlienFactionDataTypes;
import com.blib.api.common.faction.v1.FactionMember;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;

/**
 * Founding for the hive system. {@link #foundNewLineage}: a queen on fresh ground mints a new lineage (parented to her
 * variant faction) and its first location. {@link #foundNewLocation}: a queen settled within her lineage's spread zone
 * adds a location to it. Either path claims the core, registers the location, sets {@code founderId} and adds her to
 * the lineage's membership.
 */
public final class HiveLocationFoundingService {

    private HiveLocationFoundingService() {}

    /**
     * Whether this position is too close to an existing hive to start a separate lineage. Chebyshev distance in chunks
     * to every live location's centre, the same metric as the territory radius; 0 disables it.
     */
    public static boolean isTooCloseToAnotherLineage(net.minecraft.world.level.Level level, BlockPos position) {
        var spacing = HiveLocationRegistry.INSTANCE.config().minLineageSpacingChunks();

        if (spacing <= 0) {
            return false;
        }

        var here = new net.minecraft.world.level.ChunkPos(position);

        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (!location.isAlive() || !location.dimension().equals(level.dimension())) {
                continue;
            }

            var other = new net.minecraft.world.level.ChunkPos(location.centerPos());
            var distance = Math.max(Math.abs(here.x - other.x), Math.abs(here.z - other.z));

            if (distance < spacing) {
                return true;
            }
        }

        return false;
    }

    public static @org.jetbrains.annotations.Nullable HiveLocationId foundNewLineage(Xenomorph queen, BlockPos position) {
        // A founding queen raises her physical chamber; nothing passes false today (captives hold no claim).
        return foundNewLineage(queen, position, true);
    }

    public static @org.jetbrains.annotations.Nullable HiveLocationId foundNewLineage(
        Xenomorph queen,
        BlockPos position,
        boolean buildStructure
    ) {
        // Captives, downed queens and queens in release grace outside a slab never found. Checked here, at the choke
        // point every founding route ends in, so a new route cannot forget it. See QueenCaptivity.mayFound.
        if (!QueenCaptivity.mayFound(queen)) {
            Alien.LOGGER.debug("Founding refused for queen {} - captive, downed, or in her release grace", queen.getUUID());
            return null;
        }

        if (IrradiatedHiveRules.isIrradiated(queen)) {
            // Debug, not info: it is a permanent property of the strain and her lifecycle keeps retrying. An irradiated
            // queen never founds (territory belongs to the location), though she may join an existing irradiated hive.
            Alien.LOGGER.debug("Founding refused for irradiated queen {} - the strain does not found", queen.getUUID());
            return null;
        }

        var level = queen.level();
        var dimension = level.dimension();
        var variant = queen.getVariant();

        // A brand-new lineage keeps its distance from existing networks (minLineageSpacingChunks). Checked before
        // anything is minted, so a refusal costs nothing and she keeps looking. Only new lineages: daughters of an
        // existing lineage are unaffected.
        if (isTooCloseToAnotherLineage(level, position)) {
            return null;
        }

        var variantFaction = VariantFactionRegistry.getOrCreate(variant);
        var lineageId = LineageIds.create();
        var lineageFaction = Alien.MOD.factions().getOrCreate(lineageId, AlienFactionDataTypes.LINEAGE);
        var lineageData = lineageFaction.data();

        if (lineageData == null) {
            throw new IllegalStateException("LineageFactionData was null after getOrCreate for " + lineageId);
        }

        FactionAesthetics.applyDefaults(lineageFaction, variant, FactionAesthetics.Tier.LINEAGE);
        lineageData.setFactionId(lineageId);

        // Allocate a monotonic per-variant index and name the lineage faction xenos/{variant}/lin{N}.
        var lineageNumber = variantFaction.data() != null
            ? variantFaction.data().allocateLineageNumber()
            : 0L;
        lineageData.setLineageNumber(lineageNumber);
        lineageFaction.setName(FactionNaming.forLineage(variant, lineageNumber));

        lineageData.setVariant(variant);
        lineageData.setParentVariantFactionId(variantFaction.id());
        lineageData.setDimension(dimension);
        lineageData.setFounderId(queen.getUUID());

        var location = mintLocation(queen, lineageId, position, level.getGameTime(), lineageData, buildStructure);

        // A founder heads exactly one lineage: shed every prior one before joining the new, or her own hive reads her
        // as a rival queen and attacks her. Record the parent lineage first, for the remembrance truce, since shedding
        // loses it.
        var parentLineageId = firstPriorLineageOrNull(queen, lineageId);
        if (parentLineageId != null) {
            lineageData.setParentLineage(parentLineageId, level.getGameTime());
        }

        shedPriorLineages(queen, lineageId);
        leaveOtherLocations(queen, location);

        // Adds the queen to both the lineage faction (idempotent) and the new location faction.
        LocationMembership.join(location, queen);

        // Arrival is announced only for a queen a hive raised (parentLineageId non-null, the same test as the truce). A
        // wild queen founding her first lineage already has her own announcement.
        if (parentLineageId != null && level instanceof net.minecraft.server.level.ServerLevel arrivalLevel) {
            com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.announceArrival(arrivalLevel, queen);
        }

        Alien.LOGGER.info(
            "Hive: queen {} founded new lineage {} at {} (variant {}) with first location {}",
            queen.getUUID(),
            lineageId,
            position,
            variant,
            location.id()
        );

        return location.id();
    }

    /**
     * Adds a new {@link HiveLocation} to an existing lineage at {@code position}. Returns the new location id. Arms the
     * {@code pendingEmpressEmergence} flag once the lineage has 4+ active locations and no empress.
     */
    public static @Nullable HiveLocationId foundNewLocation(
        Xenomorph queen,
        ResourceLocation lineageFactionId,
        BlockPos position
    ) {
        // Same gate as foundNewLineage; its only caller (foundFromResult) already returns null for a block.
        if (!QueenCaptivity.mayFound(queen)) {
            Alien.LOGGER.debug("Founding refused for queen {} - captive, downed, or in her release grace", queen.getUUID());
            return null;
        }
        // Same strain rule as foundNewLineage: an irradiated queen never founds, a new location of her lineage
        // included.
        if (IrradiatedHiveRules.isIrradiated(queen)) {
            Alien.LOGGER.debug("Founding refused for irradiated queen {} - the strain does not found", queen.getUUID());
            return null;
        }
        var level = queen.level();
        var faction = Alien.MOD.factions().get(lineageFactionId);

        if (faction == null || !(faction.data() instanceof LineageFactionData lineageData)) {
            throw new IllegalStateException("Lineage " + lineageFactionId + " missing or wrong type at founding time");
        }

        // Is this her own lineage or an adoption? Asked before shedPriorLineages, which loses the answer:
        // SpreadZoneCheck routes a queen settling in another same-strain lineage's zone here too, and the two get
        // different announcements.
        var wasAlreadyAMember = faction.membership()
            .hasMember(com.blib.api.common.faction.v1.FactionMember.entity(queen));

        // If she broke away as a rival, her grace period starts here, now that the lineage she is protected in exists.
        com.alien.common.gameplay.hive.empress.EmpressSchism.onFounded(level, queen.getUUID(), lineageData);

        var location = mintLocation(queen, lineageFactionId, position, level.getGameTime(), lineageData, true);

        // Shed any other lineage she belongs to, keeping only this one. A no-op for an ordinary daughter; for an
        // adoption it stops her holding two lineages and reading as her own hive's enemy.
        shedPriorLineages(queen, lineageFactionId);
        leaveOtherLocations(queen, location);

        // Adds the queen to both the lineage faction (idempotent) and the new location faction.
        LocationMembership.join(location, queen);

        if (lineageData.activeLocationCount() >= 4 && lineageData.empressId() == null) {
            // Same 4+ threshold EmpressEmergenceTask fires at. The flag also pauses QueenlessMaturationTask for the
            // lineage.
            lineageData.setPendingEmpressEmergence(true);
        }

        // Arrival on the ordinary daughter path, for both visible and convoy-minted daughters.
        if (level instanceof net.minecraft.server.level.ServerLevel arrivalLevel) {
            if (wasAlreadyAMember) {
                com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.announceArrival(arrivalLevel, queen);
            } else {
                com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.announceAdopted(arrivalLevel, queen);
            }
        }

        Alien.LOGGER.info(
            "Hive: queen {} founded location {} in existing lineage {} at {} (lineage now has {} locations)",
            queen.getUUID(),
            location.id(),
            lineageFactionId,
            position,
            lineageData.locationsById().size()
        );

        return location.id();
    }

    /** The lineage this founder is walking away from, or null if she had none (a wild queen founding from scratch). */
    private static @Nullable ResourceLocation firstPriorLineageOrNull(Xenomorph queen, ResourceLocation keepLineageId) {
        for (var factionId : Alien.MOD.factions().getFactionIds(queen.getUUID())) {
            if (LineageIds.isLineageId(factionId) && !factionId.equals(keepLineageId)) {
                return factionId;
            }
        }
        return null;
    }

    /**
     * A founder belongs to one location: her own. An adopted queen joined her adopter's location before she went to
     * found; staying in it would make that hive count her as its queen, so it would never raise a successor.
     */
    private static void leaveOtherLocations(Xenomorph queen, HiveLocation keep) {
        var member = FactionMember.entity(queen);
        for (var factionId : new ArrayList<>(Alien.MOD.factions().getFactionIds(queen.getUUID()))) {
            if (!HiveLocationIds.isHiveLocationId(factionId) || factionId.equals(keep.id().value())) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction != null) {
                faction.membership().removeMember(member);
            }
            com.alien.common.gameplay.hive.location.HiveLocation.forgetMember(factionId, queen.getUUID());
        }
    }

    private static void shedPriorLineages(Xenomorph queen, ResourceLocation keepLineageId) {
        var member = FactionMember.entity(queen);
        for (var factionId : new ArrayList<>(Alien.MOD.factions().getFactionIds(queen.getUUID()))) {
            if (!LineageIds.isLineageId(factionId) || factionId.equals(keepLineageId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            for (var location : new ArrayList<>(lineage.locationsById().values())) {
                var locationFaction = Alien.MOD.factions().get(location.id().value());
                if (locationFaction != null) {
                    locationFaction.membership().removeMember(member);
                }
            }
            faction.membership().removeMember(member);
            Alien.LOGGER.info(
                "Hive: founder {} shed prior lineage {} on founding new lineage {}",
                queen.getUUID(),
                factionId,
                keepLineageId
            );
        }
    }

    private static HiveLocation mintLocation(
        Xenomorph queen,
        ResourceLocation lineageFactionId,
        BlockPos position,
        long currentGameTime,
        LineageFactionData lineageData,
        boolean buildStructure
    ) {
        var locationId = HiveLocationIds.create();
        // Ceiled dimensions: pull a too-high anchor down so the full 16-block slab fits under the bedrock roof.
        if (queen.level() instanceof net.minecraft.server.level.ServerLevel foundingLevel) {
            position = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.roofSafeAnchor(foundingLevel, position);
            // Hives only go down: whoever is founding, a centre in open air is lowered onto the ground. See
            // HiveGroundRule.
            position = com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.neverAboveGround(foundingLevel, position, "founding");
        }
        var centerChunk = new ChunkPos(position);
        var location = new HiveLocation(
            locationId,
            lineageFactionId,
            queen.level().dimension(),
            position,
            queen.getUUID()
        );

        // Allocate the location's per-lineage index before adding so the path name reflects it.
        var locationNumber = lineageData.allocateLocationNumber();
        location.setLocationNumber(locationNumber);
        location.setLastGrowthTick(currentGameTime);
        location.setLastPassiveClaimTick(currentGameTime);

        lineageData.addLocation(location);
        HiveLocationRegistry.INSTANCE.register(location);

        HiveLocationFactionProvisioner.ensure(location, lineageData);

        // Claim the core through HiveLocationClaims so the location set, the registry's byChunk index and the BLib
        // territory map stay in sync; adding to claimedChunks() directly would skip the BLib claim.
        if (queen.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(serverLevel)) {
                location.markEndStyleHive();
            }
            claimInitialCore(serverLevel, location, centerChunk, currentGameTime, buildStructure);
        } else {
            addInitialCoreOffline(location, centerChunk, currentGameTime);
        }

        return location;
    }

    private static void claimInitialCore(
        net.minecraft.server.level.ServerLevel level,
        HiveLocation location,
        ChunkPos centerChunk,
        long currentGameTime,
        boolean buildStructure
    ) {
        // End-style: the full 19x19 footprint is claimed at placement, since there are no surface parties to grow it
        // and no decay to shrink it. Other lineages' chunks are still respected, and nothing is stamped.
        var endStyle = location.isEndStyleHive();
        var radius = endStyle
            ? com.alien.common.gameplay.hive.structure.HiveRouter.BASE_EXTENT
            : HiveLocationRegistry.INSTANCE.config().initialHiveLocationClaimRadiusChunks();
        for (var dx = -radius; dx <= radius; dx++) {
            for (var dz = -radius; dz <= radius; dz++) {
                var chunk = new ChunkPos(centerChunk.x + dx, centerChunk.z + dz);
                if (HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunk) != null) {
                    continue;
                }
                com.alien.common.gameplay.hive.growth.HiveLocationClaims.claim(
                    level,
                    location,
                    chunk,
                    currentGameTime
                );
            }
        }

        // Stamp queen-chamber roles onto the core and register royal exits as frontier sockets for the planner. Skipped
        // for logical-only claims, end-style hives and build-free mode, none of which build anything.
        if (buildStructure && !endStyle && !com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            com.alien.common.gameplay.hive.structure.HiveStructureFounding.establishQueenChamber(
                level.getServer(),
                location,
                centerChunk
            );
        }
    }

    private static void addInitialCoreOffline(HiveLocation location, ChunkPos centerChunk, long currentGameTime) {
        var radius = HiveLocationRegistry.INSTANCE.config().initialHiveLocationClaimRadiusChunks();
        for (var dx = -radius; dx <= radius; dx++) {
            for (var dz = -radius; dz <= radius; dz++) {
                var chunk = new ChunkPos(centerChunk.x + dx, centerChunk.z + dz);
                location.claimedChunks().add(chunk);
                location.chunkClaimTicks().put(chunk, currentGameTime);
            }
        }
    }

    /**
     * Convenience wrapper: looks at the {@link SpreadZoneResult} and runs the matching founding action. Returns the new
     * location id when something was minted, or null when blocked.
     */
    public static @Nullable HiveLocationId foundFromResult(Xenomorph queen, BlockPos position, SpreadZoneResult result) {
        if (result instanceof SpreadZoneResult.NewLineage) {
            return foundNewLineage(queen, position);
        }

        if (result instanceof SpreadZoneResult.NewLocation newLocation) {
            return foundNewLocation(queen, newLocation.lineageFactionId(), position);
        }

        // Blocked — caller already knows why; nothing to do.
        return null;
    }
}
