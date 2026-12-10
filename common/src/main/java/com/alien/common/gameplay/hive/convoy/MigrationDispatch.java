package com.alien.common.gameplay.hive.convoy;

import com.alien.Alien;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.empress.EmpressExileService;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.lifecycle.LocationRemovalHelper;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationBootstrapProtection;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.location.HiveLocationRemovalReason;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Migration dispatch. Auto: a location at or under {@code migrationTerritoryFloorChunks} claimed chunks, past bootstrap
 * protection, in a lineage with an empress and at least two locations, evacuates to a sister. Admin:
 * {@link #forceMigration(MinecraftServer, HiveLocation, LineageFactionData)} skips the trigger conditions. The rally is
 * instant: reserves and biomass drain straight into the convoy (the boss bar shows Evacuating but doesn't gate it).
 */
public final class MigrationDispatch {

    private MigrationDispatch() {}

    public static void scanAndDispatch(MinecraftServer server) {
        var currentTick = server.overworld().getGameTime();
        var config = HiveLocationRegistry.INSTANCE.config();

        // Snapshot faction ids because dispatch removes the source location's location-faction.
        for (var factionId : new java.util.ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }
            if (lineage.empressId() == null) {
                continue;
            }
            if (lineage.activeLocationCount() < 2) {
                continue;
            }

            // Snapshot the location set since we'll mutate via removeLocation.
            var locations = new java.util.ArrayList<>(lineage.locationsById().values());
            for (var location : locations) {
                if (com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(server, location)) {
                    continue; // End-style: no migration convoys (and so no migration-triggered empress exile)
                }
                if (!location.isAlive() || location.isExiled()) {
                    // A remnant has nothing left to evacuate and must never re-trigger the migration that made it.
                    continue;
                }
                if (HiveLocationBootstrapProtection.isProtected(location, config)) {
                    continue;
                }
                if (location.claimedChunks().size() > config.migrationTerritoryFloorChunks()) {
                    continue;
                }
                tryDispatch(server, location, factionId, lineage, currentTick, config);
            }
        }
    }

    /**
     * Admin trigger: skips the trigger conditions, but irradiated hives and hives with a live queen still refuse, and a
     * destination must exist.
     */
    public static boolean forceMigration(
        MinecraftServer server,
        HiveLocation source,
        LineageFactionData lineage
    ) {
        var currentTick = server.overworld().getGameTime();
        var config = HiveLocationRegistry.INSTANCE.config();
        return tryDispatch(server, source, source.lineageFactionId(), lineage, currentTick, config);
    }

    private static boolean tryDispatch(
        MinecraftServer server,
        HiveLocation source,
        ResourceLocation lineageFactionId,
        LineageFactionData lineage,
        long currentTick,
        HiveConfig config
    ) {
        // An irradiated hive never migrates: it keeps its own slab only. (Each converted hive is its own lineage of
        // one, so it has no sister anyway; this makes the rule explicit.)
        if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(source)) {
            return false;
        }

        // A hive with a live queen never migrates: migration drains reserve counts, and the queen entity was left
        // behind to re-found where she stood. Only a queenless remnant (founderId == null) evacuates.
        if (source.founderId() != null) {
            Alien.LOGGER.info(
                "Hive: migration declined for {} - it still has a live queen ({}); a hive with its queen holds its ground",
                source.id(),
                source.founderId()
            );
            return false;
        }

        var destination = pickClosestSister(source, lineage);
        if (destination == null) {
            Alien.LOGGER.info(
                "Hive: migration declined for {} — no sister destination in lineage {}",
                source.id(),
                lineageFactionId
            );
            return false;
        }

        var serverLevel = server.getLevel(source.dimension());
        if (serverLevel == null) {
            Alien.LOGGER.warn(
                "Hive: migration declined for {} — dimension {} not loaded",
                source.id(),
                source.dimension().location()
            );
            return false;
        }

        // If this is the empress's own seat, she does NOT evacuate with it - she is written off and exiled here.
        // Her royal guard refuses the order and stays: praetorians, crushers and predaliens are held back from the
        // drain below so the remnant keeps its heavies. Everything else leaves, exactly as it would from any hive.
        var exilingEmpress = EmpressExileService.isEmpressSeat(source, lineage);

        // Drain the source's reserves into the convoy composition.
        var composition = new com.blib.api.common.entity.v1.EntityReserves();
        for (var type : new java.util.ArrayList<>(source.localReserves().getAvailableEntityTypes())) {
            if (exilingEmpress && EmpressExileService.isRoyalGuard(type)) {
                continue;
            }
            var count = source.localReserves().consume(type, source.localReserves().getCount(type));
            composition.add(type, count);
        }

        // Identity members (full saved data: names, genes) cannot ride in the convoy's counts; they go to the
        // destination straight away rather than being deleted with the source.
        source.localReserves()
            .moveIdentityTo(
                destination.localReserves(),
                type -> exilingEmpress && EmpressExileService.isRoyalGuard(type)
            );

        // Biomass payload, capped by migrationBiomassPayloadCap.
        var biomassPayload = Math.min(source.biomass(), config.migrationBiomassPayloadCap());

        // Records whether the empress travels with the convoy.
        var carriesEmpress = lineage.empressId() != null && wasEmpressAtSource(lineage, source);

        var convoy = new Convoy.Migration(
            ConvoyId.fresh(),
            lineageFactionId,
            source.dimension(),
            source.id(),
            destination.id(),
            new Vec3(source.centerPos().getX() + 0.5, source.centerPos().getY() + 0.5, source.centerPos().getZ() + 0.5),
            destination.centerPos(),
            composition,
            biomassPayload,
            carriesEmpress,
            currentTick
        );

        // Push the boss bar into Evacuating state for visible feedback (held for migrationRallyTicks).
        var bossBar = source.bossBar();
        if (bossBar != null) {
            bossBar.enterEvacuating(config.migrationRallyTicks());
        }

        lineage.convoys().add(convoy);
        lineage.markDirty();

        Alien.LOGGER.info(
            "Hive: migration dispatched: {} → {} carrying {} members + {} biomass{}",
            source.id(),
            destination.id(),
            composition.getCount(),
            biomassPayload,
            carriesEmpress ? " (empress)" : ""
        );

        // The empress's seat survives as her exile, holding only her and her guard; every other source is removed.
        if (!EmpressExileService.exile(serverLevel, source, lineage, true)) {
            LocationRemovalHelper.remove(serverLevel, source, lineage, new HiveLocationRemovalReason.Migrated(destination.id().value()));
        }

        return true;
    }

    private static @Nullable HiveLocation pickClosestSister(HiveLocation source, LineageFactionData lineage) {
        HiveLocation best = null;
        var bestDistSqr = Double.MAX_VALUE;

        for (var sister : lineage.locationsById().values()) {
            if (sister.id().equals(source.id()) || !sister.isAlive() || sister.isExiled()) {
                // Never evacuate INTO a remnant - it has no economy to receive anything.
                continue;
            }
            var distSqr = sister.centerPos().distSqr(source.centerPos());
            if (distSqr < bestDistSqr) {
                bestDistSqr = distSqr;
                best = sister;
            }
        }

        return best;
    }

    /** True if the empress is currently in the source location's loaded membership. */
    private static boolean wasEmpressAtSource(LineageFactionData lineage, HiveLocation source) {
        var empressId = lineage.empressId();
        if (empressId == null) {
            return false;
        }
        for (var entry : source.loadedMembersByType().values()) {
            if (entry.contains(empressId)) {
                return true;
            }
        }
        return false;
    }

}
