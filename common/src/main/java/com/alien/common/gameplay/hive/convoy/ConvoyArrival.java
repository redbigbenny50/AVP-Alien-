package com.alien.common.gameplay.hive.convoy;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.RaidWaveProfileRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.MobSpawnType;

import java.util.List;

/**
 * Detects when a convoy has reached its destination and applies the arrival: a reinforcement pours its composition into
 * the destination's {@link com.alien.common.gameplay.hive.location.HiveLocationReserves} (founder queens are spawned),
 * a migration delivers its composition and biomass, and a raid spawns a wave. {@link #checkArrival} returns
 * {@code true} when the caller should remove the convoy from the lineage's list.
 */
public final class ConvoyArrival {

    private ConvoyArrival() {}

    public static boolean checkArrival(MinecraftServer server, Convoy convoy, LineageFactionData lineage, HiveConfig config) {
        var distance = ConvoyTravel.distanceToTarget(convoy);
        if (distance > config.arrivalRadiusBlocks()) {
            return false;
        }

        if (convoy instanceof Convoy.Reinforcement reinforcement) {
            arriveReinforcement(server, reinforcement, lineage);
            return true;
        }

        if (convoy instanceof Convoy.Migration migration) {
            arriveMigration(server, migration, lineage);
            return true;
        }

        if (convoy instanceof Convoy.Raid raid) {
            if (raid.returningHome()) {
                arriveReturningRaid(server, raid, lineage);
                return true;
            }
            return arriveRaid(server, raid, lineage);
        }

        Alien.LOGGER.warn("Convoy {} arrived but has no arrival handler for type {}", convoy.id(), convoy.getClass().getName());
        return true;
    }

    private static void arriveReinforcement(
        MinecraftServer server,
        Convoy.Reinforcement reinforcement,
        LineageFactionData lineage
    ) {
        ConvoyMemberTracker.recallMaterializedMembers(server, reinforcement);
        var destinationLocation = HiveLocationRegistry.INSTANCE.get(reinforcement.destinationLocationId());

        // A destination nuked into another lineage while the convoy travelled counts as gone: a normal-strain founder
        // must not take the seat of an irradiated hive.
        if (destinationLocation == null || !ownedBy(destinationLocation, reinforcement)) {
            Alien.LOGGER.info(
                "Convoy {} arrived but destination location {} is gone or changed lineage — refunding composition",
                reinforcement.id(),
                reinforcement.destinationLocationId()
            );
            var source = HiveLocationRegistry.INSTANCE.get(reinforcement.sourceLocationId());
            if (source == null || !ownedBy(source, reinforcement)) {
                source = nearestAliveLocation(lineage, reinforcement);
            }
            // Queens are never banked, so a founder queen would be lost here. She comes back as a real queen at the
            // hive the refund goes to instead (a daughter handed off on the way keeps her identity, moved over from the
            // gone destination); a queen inside a hive she doesn't found is cut loose and walks out to found again.
            if (source != null && source.isAlive()) {
                if (destinationLocation != null && destinationLocation.pendingFounderTag() != null && source.pendingFounderTag() == null) {
                    source.setPendingFounderTag(destinationLocation.pendingFounderTag());
                    destinationLocation.setPendingFounderTag(null);
                    // The gone destination may be another lineage's now: save that one too, or a reload put the
                    // founder back there as well.
                    var lostFaction = Alien.MOD.factions().get(destinationLocation.lineageFactionId());
                    if (lostFaction != null && lostFaction.data() instanceof LineageFactionData lostLineage) {
                        lostLineage.markDirty();
                    }
                }
                materializeFounderQueens(server, source, reinforcement.composition());
            }
            refundToLocation(source, reinforcement.composition(), reinforcement.id().toString());
            return;
        }

        // Spawn the founder queen before the rest goes to reserves: queens are unique identity entities that reserves
        // cannot hold, so banking her left the daughter hive with no queen forever.
        materializeFounderQueens(server, destinationLocation, reinforcement.composition());

        addCompositionToLocation(destinationLocation, reinforcement.composition());

        Alien.LOGGER.info(
            "Convoy {} arrived at location {} (lineage {}); composition poured into reserves",
            reinforcement.id(),
            reinforcement.destinationLocationId(),
            reinforcement.lineageFactionId()
        );
    }

    /** Spawns the saved empress at the destination's centre; kept on file if she can't be added yet. */
    private static void seatCarriedEmpress(MinecraftServer server, com.alien.common.gameplay.hive.location.HiveLocation destination) {
        var level = server.getLevel(destination.dimension());
        var saved = destination.pendingEmpressTag();

        if (level == null || saved == null) {
            return;
        }

        var centre = destination.centerPos();
        var created = net.minecraft.world.entity.EntityType.create(saved, level).orElse(null);

        if (created == null) {
            Alien.LOGGER.warn("Hive: the empress carried to {} could not be rebuilt from her save; kept on file", destination.id());
            return;
        }

        created.moveTo(centre.getX() + 0.5, centre.getY(), centre.getZ() + 0.5, level.random.nextFloat() * 360F, 0F);

        if (level.addFreshEntity(created)) {
            destination.setPendingEmpressTag(null);
            Alien.LOGGER.info("Hive: empress {} arrived by succession convoy at {}", created.getUUID(), destination.id());
        } else {
            Alien.LOGGER.warn("Hive: the empress carried to {} was refused by the level; kept on file", destination.id());
        }
    }

    private static void arriveMigration(MinecraftServer server, Convoy.Migration migration, LineageFactionData lineage) {
        ConvoyMemberTracker.recallMaterializedMembers(server, migration);
        var destination = HiveLocationRegistry.INSTANCE.get(migration.destinationLocationId());

        // A dead destination, or one that now belongs to another lineage, counts as gone too (reinforcements already
        // check this). Such a hive is still registered, so the carried empress's saved tag was never moved off it
        // (LocationRemovalHelper moves it only when a hive is removed): it is taken back here.
        com.alien.common.gameplay.hive.location.HiveLocation lostDestination = null;
        if (
            destination != null
                && (!destination.isAlive() || !destination.lineageFactionId().equals(migration.lineageFactionId()))
        ) {
            lostDestination = destination;
            destination = null;
        }

        if (destination == null) {
            Alien.LOGGER.info(
                "Migration {} arrived but destination location {} is gone — refunding composition to nearest surviving location",
                migration.id(),
                migration.destinationLocationId()
            );
            var refundLocation = nearestAliveLocation(lineage, migration);
            refundToLocation(refundLocation, migration.composition(), migration.id().toString());

            if (
                migration.carriesEmpress()
                    && lostDestination != null
                    && lostDestination.pendingEmpressTag() != null
                    && refundLocation != null
                    && refundLocation.pendingEmpressTag() == null
            ) {
                refundLocation.setPendingEmpressTag(lostDestination.pendingEmpressTag());
                lostDestination.setPendingEmpressTag(null);
                // The lost hive may be another lineage's now: save that one too, or a reload put her tag back there
                // as well and she could be seated twice.
                var lostFaction = Alien.MOD.factions().get(lostDestination.lineageFactionId());
                if (lostFaction != null && lostFaction.data() instanceof LineageFactionData lostLineage) {
                    lostLineage.markDirty();
                }
            }

            // The biomass it carried goes there too; it was dropped.
            if (refundLocation != null && migration.biomassPayload() > 0) {
                refundLocation.setBiomass(refundLocation.biomass() + migration.biomassPayload());
            }
            // Her saved tag moved to the nearest live hive when this one was removed (LocationRemovalHelper): seat her
            // wherever it went.
            if (migration.carriesEmpress()) {
                for (var other : lineage.locationsById().values()) {
                    if (other.isAlive() && other.pendingEmpressTag() != null) {
                        seatCarriedEmpress(server, other);
                        break;
                    }
                }
            }
            return;
        }

        addCompositionToLocation(destination, migration.composition());

        // Add the biomass payload (the location's setter caps it).
        if (migration.biomassPayload() > 0) {
            destination.setBiomass(destination.biomass() + migration.biomassPayload());
        }

        // An empress carried by a succession convoy (EmpressSchism) is seated here as herself. Her own seat never
        // evacuates (it has a live founder), so only the succession convoy leaves her saved data here.
        if (migration.carriesEmpress() && destination.pendingEmpressTag() != null) {
            seatCarriedEmpress(server, destination);
        }

        Alien.LOGGER.info(
            "Migration {} arrived at location {} (lineage {}); composition + {} biomass payload delivered",
            migration.id(),
            migration.destinationLocationId(),
            migration.lineageFactionId(),
            migration.biomassPayload()
        );
    }

    /**
     * Raid arrival: the raid has reached the player's last-known position. Spawns one wave at the convoy's current
     * position. The raid convoy itself remains alive so despawned raiders can return to its composition.
     */
    private static boolean arriveRaid(MinecraftServer server, Convoy.Raid raid, LineageFactionData lineage) {
        var serverLevel = server.getLevel(raid.dimension());
        if (serverLevel == null) {
            Alien.LOGGER.info(
                "Raid {} reached its target position but destination dimension {} is unloaded — holding raid in flight",
                raid.id(),
                raid.dimension().location()
            );
            return false;
        }

        var spawnPos = new BlockPos(
            (int) Math.round(raid.currentPos().x),
            (int) Math.round(raid.currentPos().y),
            (int) Math.round(raid.currentPos().z)
        );

        if (!raid.materializedMembers().isEmpty()) {
            return false;
        }
        if (raid.lossConfirmed()) {
            return false;
        }

        var targetPlayer = server.getPlayerList().getPlayer(raid.targetPlayerId());
        // No wave while the target is offline or in another dimension: there is no one here to spawn around, and the
        // spawn search would run again every tick for nothing (see LineageConvoyTickTask.returnHomeReason).
        if (targetPlayer == null || !targetPlayer.level().dimension().equals(raid.dimension())) {
            return false;
        }
        var breakStartedTick = raid.waveBreakStartedTick();
        var compositionCount = raid.composition().getCount();
        var nextWaveIndex = raid.nextWaveIndex();
        var spawnedCount = ConvoyMaterialization.spawnNextRaidWave(
            serverLevel,
            raid,
            RaidWaveProfileRegistry.forRaid(raid, lineage),
            spawnPos,
            targetPlayer,
            server.overworld().getGameTime()
        );
        if (
            spawnedCount > 0
                || raid.waveBreakStartedTick() != breakStartedTick
                || raid.composition().getCount() != compositionCount
                || raid.nextWaveIndex() != nextWaveIndex
        ) {
            lineage.markDirty();
        }
        if (spawnedCount <= 0) {
            return false;
        }

        Alien.LOGGER.info(
            "Raid {} arrived at {} — spawned wave {} with {} attackers targeting player {}",
            raid.id(),
            spawnPos,
            raid.nextWaveIndex(),
            spawnedCount,
            raid.targetPlayerId()
        );
        return false;
    }

    private static void arriveReturningRaid(MinecraftServer server, Convoy.Raid raid, LineageFactionData lineage) {
        ConvoyMemberTracker.recallMaterializedMembers(server, raid);

        var destination = raid.returnLocationId() == null ? null : HiveLocationRegistry.INSTANCE.get(raid.returnLocationId());
        // A home nuked into another lineage counts as gone, as for reinforcements: its bank refuses these members.
        if (destination == null || !ownedBy(destination, raid)) {
            destination = nearestAliveLocation(lineage, raid);
        }

        if (destination == null) {
            Alien.LOGGER.info(
                "Raid {} completed and returned, but no live lineage location remains — disbanding {} member(s)",
                raid.id(),
                raid.composition().getCount()
            );
            return;
        }

        addCompositionToLocation(destination, raid.composition());
        Alien.LOGGER.info(
            "Raid {} returned home to location {} with {} member(s)",
            raid.id(),
            destination.id(),
            raid.composition().getCount()
        );
    }

    /**
     * Spawns every QUEENS-tagged member of an arriving composition as a real entity bound to the destination, removing
     * her from the composition before {@code addCompositionToLocation} runs. A living founder is never overwritten (a
     * second royal joins as an ordinary member). Queens can't be banked, so one whose spawn is refused is lost from the
     * composition; a daughter's saved data (UUID, genes, name) is put back on the hive rather than thrown away.
     */
    private static void materializeFounderQueens(
        MinecraftServer server,
        HiveLocation destinationLocation,
        EntityReserves composition
    ) {
        var level = server.getLevel(destinationLocation.dimension());

        if (level == null) {
            return;
        }

        for (var entityType : List.copyOf(composition.getAvailableEntityTypes())) {
            if (!entityType.is(AlienEntityTypeTags.QUEENS)) {
                continue;
            }

            // One pass per queen: a composition can carry two of the same type.
            for (var remaining = composition.getCount(entityType); remaining > 0; remaining--) {
                // A placeholder centre in open air is lowered onto the ground before she appears, but only while
                // nothing is
                // built: a hive with structures keeps its centre. Never for a build-free hive (by its own saved mode):
                // its
                // band is centred on the queen, wherever the map put her.
                var groundCentre = com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.loweredOrNull(level, destinationLocation);
                if (groundCentre != null && destinationLocation.structurePieceByChunk().isEmpty()) {
                    Alien.LOGGER.info(
                        "Hive ground rule: daughter location {} had its centre {} blocks above the ground - lowered to {}",
                        destinationLocation.id(),
                        destinationLocation.centerPos().getY() - groundCentre.getY(),
                        groundCentre
                    );
                    destinationLocation.setCenterPos(groundCentre);
                }

                var spawnPos = destinationLocation.centerPos();

                // Built by hand rather than with EntityType.spawn, which returns the entity even when another mod
                // refused to add it: addFreshEntity says whether she is really in the world. (getEntity can't tell: it
                // only sees loaded chunks, and the site is usually unloaded.) A queen that never existed must not hold
                // the founder seat, or the hive would never decay.
                var created = entityType.create(level);
                var added = false;
                net.minecraft.nbt.CompoundTag saved = null;
                if (created instanceof Queen made) {
                    // A daughter handed off on the way arrives as herself (same UUID, genes, name); otherwise a new
                    // queen.
                    saved = destinationLocation.pendingFounderTag();
                    destinationLocation.setPendingFounderTag(null);
                    if (saved != null) {
                        made.load(saved);
                    }
                    made.moveTo(
                        spawnPos.getX() + 0.5,
                        spawnPos.getY(),
                        spawnPos.getZ() + 0.5,
                        level.random.nextFloat() * 360F,
                        0F
                    );
                    if (saved == null) {
                        made.finalizeSpawn(level, level.getCurrentDifficultyAt(spawnPos), MobSpawnType.STRUCTURE, null);
                    }
                    added = level.addFreshEntity(made);
                    // Her UUID can still be taken (a copy restored from an older save): she comes as a new queen
                    // instead.
                    if (!added && saved != null && !made.isRemoved()) {
                        made.setUUID(java.util.UUID.randomUUID());
                        added = level.addFreshEntity(made);
                    }
                }
                if (!added || !(created instanceof Queen queen)) {
                    if (created != null && !created.isRemoved()) {
                        created.discard();
                    }
                    // Keep her saved data on the hive instead of throwing it away with the refused spawn.
                    if (saved != null && destinationLocation.pendingFounderTag() == null) {
                        destinationLocation.setPendingFounderTag(saved);
                    }
                    // Queens are never banked (see addCompositionToLocation), so she is lost; the daughter stays
                    // founderless and decays like any queenless hive.
                    composition.add(entityType, -1);
                    Alien.LOGGER.warn(
                        "Hive: founder convoy carried {} but it did not spawn as a Queen at {} - the daughter hive {} has "
                            + "no queen",
                        entityType,
                        spawnPos,
                        destinationLocation.id()
                    );
                    continue;
                }

                // Use add(), not getBackingMap(), which is unmodifiable and throws. add() clamps at zero and zero
                // entries
                // are skipped, so decrementing is enough.
                composition.add(entityType, -1);

                queen.setPersistenceRequired();
                queen.getMoltingManager().skipToFullMaturity();

                // Only claim the founder seat if it is genuinely vacant.
                if (destinationLocation.founderId() == null) {
                    destinationLocation.setFounderId(queen.getUUID());
                }

                LocationMembership.join(destinationLocation, queen);

                // The location was minted at a placeholder Y with no queen chamber; tag her so DaughterHiveSiting picks
                // a
                // real underground site and commissions the chamber. Only when the seat is hers: a second royal (a
                // convoy
                // turned home to a hive that already has a founder) must not carry a tag for a hive she doesn't found,
                // or
                // her own hive would never get an eggsack.
                if (queen.getUUID().equals(destinationLocation.founderId())) {
                    queen.setPendingDaughterLocationId(destinationLocation.id().value().toString());
                }

                // A convoy daughter skips HiveLocationFoundingService, which announces the ones that found on foot.
                com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.announceArrival(level, queen);

                Alien.LOGGER.info(
                    "Hive: founder queen {} materialized at location {} ({}) - daughter hive is now alive",
                    queen.getUUID(),
                    destinationLocation.id(),
                    spawnPos
                );
            }
        }
    }

    /** Whether the location still belongs to the convoy's lineage (a nuke moves it into a new one). */
    private static boolean ownedBy(HiveLocation location, Convoy convoy) {
        return location.isAlive() && location.lineageFactionId().equals(convoy.lineageFactionId());
    }

    private static void addCompositionToLocation(HiveLocation location, EntityReserves composition) {
        for (var entityType : composition.getAvailableEntityTypes()) {
            var count = composition.getCount(entityType);
            if (count <= 0) {
                continue;
            }
            // Queens are unique and never banked: a banked queen would come out of reserves as a second queen.
            if (entityType.is(AlienEntityTypeTags.QUEENS)) {
                Alien.LOGGER.warn(
                    "Hive: {} x{} could not be seated and is not banked at location {}",
                    entityType,
                    count,
                    location.id()
                );
                continue;
            }
            location.localReserves().tryAdd(entityType, count);
        }
    }

    private static void refundToLocation(HiveLocation location, EntityReserves composition, String convoyId) {
        if (location == null || !location.isAlive()) {
            Alien.LOGGER.warn(
                "Hive: convoy {} could not refund {} member(s) because no live hive location was available",
                convoyId,
                composition.getCount()
            );
            return;
        }
        addCompositionToLocation(location, composition);
    }

    private static HiveLocation nearestAliveLocation(LineageFactionData lineage, Convoy convoy) {
        HiveLocation best = null;
        var bestDistance = Double.MAX_VALUE;
        for (var location : lineage.locationsById().values()) {
            if (!location.isAlive()) {
                continue;
            }
            var dx = location.centerPos().getX() - convoy.currentPos().x;
            var dz = location.centerPos().getZ() - convoy.currentPos().z;
            var distance = dx * dx + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = location;
            }
        }
        return best;
    }
}
