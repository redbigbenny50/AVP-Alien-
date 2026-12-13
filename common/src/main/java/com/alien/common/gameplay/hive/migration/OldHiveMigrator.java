package com.alien.common.gameplay.hive.migration;

import com.alien.Alien;
import com.alien.common.gameplay.hive.HiveFactionData;
import com.alien.common.gameplay.hive.HiveIds;
import com.alien.common.gameplay.hive.faction.HiveLocationFactionProvisioner;
import com.alien.common.gameplay.hive.faction.VariantFactionRegistry;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.init.AlienFactionDataTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;

/**
 * One-time migration of legacy {@code avp_alien:hive/<uuid>} factions into the variant + lineage + location structure,
 * run at server start before {@link HiveLocationRegistry#rebuildFromFactions()}. Each legacy hive becomes a
 * single-location lineage centred on the old centre, claiming chunks within {@link #LEGACY_HIVE_RADIUS_CHUNKS};
 * reserves and members transfer 1:1. The old factions are removed, and the mapping goes to {@link MigrationLog}.
 */
public final class OldHiveMigrator {

    /**
     * The old default hive radius (from the removed {@code AlienProperties.Hive.RADIUS_IN_BLOCKS}); a custom override
     * of it is not migrated.
     */
    private static final int LEGACY_HIVE_RADIUS_BLOCKS = 64;

    private static final int LEGACY_HIVE_RADIUS_CHUNKS = LEGACY_HIVE_RADIUS_BLOCKS / 16;

    private OldHiveMigrator() {}

    /**
     * Walks every faction, turning each {@code avp_alien:hive/*} into a new lineage + first location and removing the
     * legacy faction. Returns the number migrated.
     */
    public static int run(MinecraftServer server) {
        var legacyHiveIds = new ArrayList<ResourceLocation>();
        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (HiveIds.isHiveId(factionId)) {
                legacyHiveIds.add(factionId);
            }
        }

        if (legacyHiveIds.isEmpty()) {
            Alien.LOGGER.info("Hive migrator: no legacy hive factions found — skipping");
            return 0;
        }

        Alien.LOGGER.info("Hive migrator: found {} legacy hive faction(s) — beginning migration", legacyHiveIds.size());

        var mapping = new LinkedHashMap<ResourceLocation, MigrationLog.MigrationEntry>();
        var migratedCount = 0;
        for (var legacyId : legacyHiveIds) {
            var entry = migrateOne(server, legacyId);
            if (entry != null) {
                mapping.put(legacyId, entry);
                migratedCount++;
            }
        }

        // Only the ones that migrated: one that failed (its dimension's mod missing, say) stays as it was, to be tried
        // again on a later boot, instead of being deleted.
        for (var legacyId : mapping.keySet()) {
            Alien.MOD.factions().remove(legacyId);
        }

        MigrationLog.write(server, mapping);

        Alien.LOGGER.info(
            "Hive migrator: migrated {}/{} legacy hives; mapping written to migration log",
            migratedCount,
            legacyHiveIds.size()
        );

        return migratedCount;
    }

    private static MigrationLog.MigrationEntry migrateOne(MinecraftServer server, ResourceLocation legacyId) {
        var legacyFaction = Alien.MOD.factions().get(legacyId);
        if (legacyFaction == null) {
            Alien.LOGGER.warn("Hive migrator: legacy hive {} resolves to null faction — skipping", legacyId);
            return null;
        }
        if (!(legacyFaction.data() instanceof HiveFactionData legacyData)) {
            Alien.LOGGER.warn(
                "Hive migrator: legacy hive {} has data type {}, expected HiveFactionData — skipping",
                legacyId,
                legacyFaction.data() == null ? "null" : legacyFaction.data().getClass().getName()
            );
            return null;
        }

        var dimension = legacyData.getDimension();
        var serverLevel = server.getLevel(dimension);
        if (serverLevel == null) {
            Alien.LOGGER.warn(
                "Hive migrator: legacy hive {} dimension {} not loaded — skipping",
                legacyId,
                dimension.location()
            );
            return null;
        }

        var variant = legacyData.getVariant();
        var centerPos = legacyData.getCenterPos();
        var leaderId = legacyData.getLeaderId();

        // 1. Mint variant + lineage factions.
        var variantFaction = VariantFactionRegistry.getOrCreate(variant);
        var lineageId = LineageIds.create();
        var lineageFaction = Alien.MOD.factions().getOrCreate(lineageId, AlienFactionDataTypes.LINEAGE);
        var lineageData = lineageFaction.data();
        if (lineageData == null) {
            Alien.LOGGER.warn("Hive migrator: lineage {} data null after creation — aborting hive {}", lineageId, legacyId);
            return null;
        }

        com.alien.common.gameplay.hive.faction.FactionAesthetics.applyDefaults(
            lineageFaction,
            variant,
            com.alien.common.gameplay.hive.faction.FactionAesthetics.Tier.LINEAGE
        );
        lineageData.setFactionId(lineageId);

        var variantData = variantFaction.data();
        var lineageNumber = variantData != null ? variantData.allocateLineageNumber() : 0L;
        lineageData.setLineageNumber(lineageNumber);
        lineageFaction.setName(
            com.alien.common.gameplay.hive.faction.FactionNaming.forLineage(variant, lineageNumber)
        );

        lineageData.setVariant(variant);
        lineageData.setParentVariantFactionId(variantFaction.id());
        lineageData.setDimension(dimension);
        lineageData.setFounderId(leaderId);

        // 2. Mint the first location at the legacy center, claim every chunk within LEGACY_HIVE_RADIUS_CHUNKS.
        var locationId = HiveLocationIds.create();
        var location = new HiveLocation(locationId, lineageId, dimension, centerPos, leaderId);
        var locationNumber = lineageData.allocateLocationNumber();
        location.setLocationNumber(locationNumber);
        HiveLocationFactionProvisioner.ensure(location, lineageData);

        var currentTick = server.overworld().getGameTime();
        claimChunksWithinRadius(serverLevel, location, centerPos, currentTick);

        // 3. Copy reserves: the legacy reserve manager wrapped an EntityReserves, so copy each type's count.
        var legacyReserves = legacyData.getReserves();
        for (var type : legacyReserves.getAvailableEntityTypes()) {
            var count = legacyReserves.getCount(type);
            if (count > 0) {
                location.localReserves().tryAdd(type, count);
            }
        }

        lineageData.addLocation(location);
        HiveLocationRegistry.INSTANCE.register(location);

        // 4. Transfer membership: every old member becomes a lineage + variant member.
        var memberSnapshot = new ArrayList<>(legacyFaction.membership().getMembers());
        var membersTransferred = 0;
        for (var member : memberSnapshot) {
            // Add via the FactionMember, not addEntity: the entity may be unloaded.
            lineageFaction.membership().addMember(member);
            membersTransferred++;
            // The variant faction join happens next time the entity loads.
        }
        // No need to remove from the legacy membership: run() deletes the faction.

        Alien.LOGGER.info(
            "Hive migrator: migrated legacy hive {} → lineage {} + location {} ({} chunks claimed, {} members)",
            legacyId,
            lineageId,
            locationId,
            location.claimedChunks().size(),
            membersTransferred
        );

        return new MigrationLog.MigrationEntry(legacyId, lineageId, locationId, centerPos, dimension.location());
    }

    private static void claimChunksWithinRadius(
        net.minecraft.server.level.ServerLevel level,
        HiveLocation location,
        BlockPos center,
        long currentTick
    ) {
        var centerChunkX = center.getX() >> 4;
        var centerChunkZ = center.getZ() >> 4;

        // Claim every chunk whose center is within LEGACY_HIVE_RADIUS_BLOCKS of the legacy center.
        for (var dx = -LEGACY_HIVE_RADIUS_CHUNKS; dx <= LEGACY_HIVE_RADIUS_CHUNKS; dx++) {
            for (var dz = -LEGACY_HIVE_RADIUS_CHUNKS; dz <= LEGACY_HIVE_RADIUS_CHUNKS; dz++) {
                if (dx * dx + dz * dz > LEGACY_HIVE_RADIUS_CHUNKS * LEGACY_HIVE_RADIUS_CHUNKS) {
                    continue;
                }
                var chunk = new ChunkPos(centerChunkX + dx, centerChunkZ + dz);

                // Skip chunks another location already owns (defensive).
                if (HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunk) != null) {
                    continue;
                }
                com.alien.common.gameplay.hive.growth.HiveLocationClaims.claim(level, location, chunk, currentTick);
            }
        }
    }

}
