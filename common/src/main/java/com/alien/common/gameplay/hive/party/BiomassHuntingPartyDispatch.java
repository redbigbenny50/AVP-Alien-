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

import java.util.ArrayList;
import java.util.List;

/**
 * Dispatch for {@link HiveParty.BiomassHunting}. Unlike {@link SurfacePartyDispatch}, it needs an existing vent to the
 * world (a surface door, or a frontier vent at a cave mouth); with none, dispatch fails and retries next cycle.
 */
public final class BiomassHuntingPartyDispatch {

    private BiomassHuntingPartyDispatch() {}

    public static void tryRun(MinecraftServer server, HiveLocation location, HiveConfig config) {
        // Build-free toggle, checked at entry so a disabled party type costs nothing.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !config.buildFreeBiomassSurfacePartiesEnabled()) {
            return;
        }
        // Three-day cooldown: back-to-back parties drained reserves as fast as the hive bred, so nothing got promoted.
        var world = server.getLevel(location.dimension());
        if (world == null) {
            return;
        }
        if (HiveLocation.onPartyCooldown(location.lastBiomassPartyTick(), world.getGameTime())) {
            return;
        }

        var serverLevel = server.getLevel(location.dimension());
        if (serverLevel == null) {
            return;
        }

        for (var party : location.parties()) {
            if (party instanceof HiveParty.BiomassHunting) {
                // One at a time per hive.
                return;
            }
        }

        // Biomass hunters leave wherever the hive opens onto the world: surface doors or frontier vents.
        var surfaceVents = PartyVentUtil.findPartyVents(serverLevel, location);
        // Loaded vents only, as surface parties do: an unloaded one either loaded its chunk on the server thread (the
        // Nether shelf scan) or found no spot and retried every second.
        surfaceVents.removeIf(ventPos -> !serverLevel.hasChunk(ventPos.getX() >> 4, ventPos.getZ() >> 4));
        // Surface doors are night-only for biomass hunts; by day only frontier vents (already out of the sun) launch
        // one.
        if (com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isHiveDay(serverLevel)) {
            surfaceVents.removeIf(
                ventPos -> location.ventManager().isKind(ventPos, com.alien.common.gameplay.hive.vent.VentKind.SURFACE)
            );
        }
        if (surfaceVents.isEmpty()) {
            return;
        }
        var spawnPos = surfaceVents.get(serverLevel.random.nextInt(surfaceVents.size()));

        // Size scales with claims but is capped; bonus spitters ride on top of this budget.
        var biomassCap = com.alien.common.gameplay.hive.empress.EmpressCaps.partyCap(
            location,
            config.biomassHuntingPartyMaxSize(),
            config.biomassHuntingPartyMaxSizeEmpress()
        );
        var desiredSize = Math.min(
            biomassCap,
            Math.max(
                1,
                Math.round(
                    config.biomassHuntingPartyBaseSize()
                        + config.biomassHuntingPartySizePerClaimedChunk() * location.claimedChunks().size()
                )
            )
        );

        var composition = drainComposition(location, (int) desiredSize, config.biomassHuntingPartyBonusSpitterCount());
        if (composition.getCount() <= 0) {
            return;
        }

        var currentTick = serverLevel.getGameTime();
        var party = new HiveParty.BiomassHunting(
            HivePartyId.fresh(),
            location.id(),
            location.dimension(),
            composition,
            currentTick
        );

        var spawnedCount = materialize(serverLevel, location, party, spawnPos);
        if (spawnedCount <= 0) {
            refund(location, composition);
            return;
        }

        location.parties().add(party);
        location.setLastBiomassPartyTick(world.getGameTime());

        Alien.LOGGER.info(
            "Hive: dispatched biomass hunting party for location {} — {} members from vent at {}",
            location.id(),
            spawnedCount,
            spawnPos
        );
    }

    /** Guaranteed prowlers and warriors up to {@code desiredCount}, plus up to {@code bonusSpitterCount} spitters. */
    private static EntityReserves drainComposition(HiveLocation location, int desiredCount, int bonusSpitterCount) {
        var reserves = location.localReserves();
        var composition = new EntityReserves();

        var coreTypes = new ArrayList<EntityType<?>>();
        for (var type : reserves.getAvailableEntityTypes()) {
            if (type.is(AlienEntityTypeTags.PROWLERS) || type.is(AlienEntityTypeTags.WARRIORS)) {
                coreTypes.add(type);
            }
        }
        drainUpTo(reserves, composition, coreTypes, desiredCount);

        if (bonusSpitterCount > 0) {
            var spitterTypes = new ArrayList<EntityType<?>>();
            for (var type : reserves.getAvailableEntityTypes()) {
                if (type.is(AlienEntityTypeTags.SPITTERS)) {
                    spitterTypes.add(type);
                }
            }
            drainUpTo(reserves, composition, spitterTypes, bonusSpitterCount);
        }

        return composition;
    }

    private static void drainUpTo(
        com.alien.common.gameplay.hive.location.HiveLocationReserves reserves,
        EntityReserves composition,
        List<EntityType<?>> candidateTypes,
        int count
    ) {
        if (candidateTypes.isEmpty()) {
            return;
        }
        var drained = 0;
        while (drained < count) {
            var progressedThisPass = false;
            for (var type : candidateTypes) {
                if (drained >= count) {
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

    private static int materialize(ServerLevel level, HiveLocation location, HiveParty.BiomassHunting party, BlockPos spawnPos) {
        var spawnedCount = 0;
        for (var type : new ArrayList<>(party.composition().getAvailableEntityTypes())) {
            var count = party.composition().getCount(type);
            for (var i = 0; i < count; i++) {
                var entity = type.create(level);
                if (entity == null) {
                    continue;
                }
                // The vent marks a chunk, not a doorway: surface anywhere standable in that chunk, since the vent
                // itself may be buried.
                var emergePos = PartyVentUtil.surfaceEmergeSpot(level, spawnPos);
                if (emergePos == null) {
                    // Nowhere dry to surface (an ocean vent): skip; the member stays in the composition and is
                    // refunded at resolution.
                    entity.discard();
                    continue;
                }
                var jitterX = emergePos.getX() + 0.5 + (level.random.nextDouble() - 0.5) * 2.0;
                var jitterZ = emergePos.getZ() + 0.5 + (level.random.nextDouble() - 0.5) * 2.0;
                entity.moveTo(jitterX, emergePos.getY(), jitterZ, level.random.nextFloat() * 360.0F, 0.0F);
                if (entity instanceof Mob mob) {
                    // Paid for by its own hive: landing in a rival's claim must not join it.
                    com.alien.common.gameplay.hive.spawning.ReserveSpawnUtil
                        .finalizePrepaidSpawn(level, mob, spawnPos, location);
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
