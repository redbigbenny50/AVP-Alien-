package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.spawning.HiveLocationSpawnGate;
import com.alien.common.gameplay.hive.structure.HiveChamberSlots;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.sensor.Sensors;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

public class EggLayingSensors {

    public static final StateKey.Sensed<Boolean> CAN_LAY_EGG = StateKey.sensed("can_lay_egg");

    private static final double MIN_HORIZONTAL_OVOMORPH_SPACING_BLOCKS = 2.0;

    private static final double VERTICAL_OVOMORPH_CHECK_BLOCKS = 4.0;

    /**
     * Whether this queen lays by the captive rule: one slot in front of her, anywhere, never into a hive's bank. True
     * for an inhibited queen or one chained or held, since capture severs her from her hive.
     */
    public static boolean isCaptiveBreeder(EggLayer eggLayer) {
        if (eggLayer.isInhibited()) {
            return true;
        }
        return eggLayer.asEntity() instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen
            && com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isCaptive(queen);
    }

    public static <T extends EggLayer> Sensor.Mono<T, Boolean> canLayEgg() {
        return Sensors.map(
            CAN_LAY_EGG,
            eggLayer -> {
                if (!eggLayer.isEggLayCooldownReady()) {
                    return false;
                }

                if (
                    !eggLayer.asEntity().isAlive()
                        || !eggLayer.hasOvipositor()
                        || !AlienVariantTypes.getFor(eggLayer.getVariant()).canReproduce()
                ) {
                    return false;
                }

                // A captive breeder lays wherever she is chained: no hive, claim or resin needed. Checked before the
                // location
                // lookup, since a queen in a player's cell isn't in a hive location. Her single slot plus small cap is
                // all she gets.
                var location = HiveLocationSpawnGate.locationContaining(eggLayer.asEntity().level(), eggLayer.asEntity().blockPosition());

                if (isCaptiveBreeder(eggLayer)) {
                    // A captive ignores whatever hive she stands in: she must not pay eggs into that hive's reserves.
                    return layZoneClearForCaptive(eggLayer);
                }

                if (location == null) {
                    return false;
                }
                // A physical egg needs ring/bed room and a clear spot; a reserve lay needs only bank room, so a ring
                // choked by
                // un-hauled eggs still banks instead of stopping production.
                boolean physicalRoom = hasPhysicalOvomorphCapacity(eggLayer, location);
                boolean reserveRoom = hasReserveOvomorphCapacity(eggLayer, location);
                return (physicalRoom && noEggsNearby(eggLayer)) || reserveRoom;
            }
        );
    }

    /** Eggs the queen keeps producing into the reserve once the hive is physically saturated. */
    public static final int RESERVE_EGG_CAP = 100;

    /** A captive breeder's tiny reserve cap, used while her single lay spot is blocked. */
    public static final int CAPTIVE_RESERVE_EGG_CAP = 5;

    /** Physical eggs allowed around the queen herself, on top of the nursery beds. */
    public static final int QUEEN_RING_EGG_CAP = 10;

    /**
     * Physical egg capacity for a hive with no royal to ask; the count falls back to the location's lineage variant.
     * The restock path must use this too, or eggs pile up until the entity cram limit kills them.
     */
    public static boolean hasPhysicalOvomorphCapacity(Level level, HiveLocation location) {
        var variant = location.lineageVariantOrNull();

        if (variant == null) {
            return false; // no lineage variant to count against; refuse rather than lay blindly
        }

        return hasPhysicalOvomorphCapacity(level, variant, location);
    }

    /**
     * Whether another physical egg fits: the queen's ring plus a bedful per built egg chamber (10 + 6 per chamber), so
     * the lay action can choose between spawning an egg and banking one.
     */
    public static boolean hasPhysicalOvomorphCapacity(EggLayer eggLayer, HiveLocation location) {
        return hasPhysicalOvomorphCapacity(eggLayer.asEntity().level(), eggLayer.getVariant(), location);
    }

    private static boolean hasPhysicalOvomorphCapacity(Level level, AlienVariant fallbackVariant, HiveLocation location) {
        int chambers = 0;
        for (var pieceId : location.structurePieceByChunk().values()) {
            if (pieceId.contains("chamber_egg")) {
                chambers++;
            }
        }
        // Build-free: no chambers can exist, so the cap is configured: the queen's cluster size plus, if enabled, the
        // outlying clusters (buildFreeEggClusterAmount x buildFreeEggClusterSize).
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            var buildFreeConfig = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.config();
            // Counts the egg clusters that exist now (in claimed chunks), not the configured amount: otherwise, until
            // they are claimed, the eggs they would hold all piled into the queen's clutch. Only clusters whose eggs
            // are loaded count, since only loaded eggs are counted against the cap; an unloaded cluster's room let the
            // queen lay its eggs again where she is.
            var clusters = com.alien.common.gameplay.hive.config.BuildFreeClusters
                .eggClusterChunks(location, new net.minecraft.world.level.ChunkPos(location.centerPos()))
                .stream()
                .filter(
                    chunk -> !(level instanceof net.minecraft.server.level.ServerLevel serverLevel)
                        || serverLevel.areEntitiesLoaded(chunk.toLong())
                )
                .count();
            var buildFreeCap = Math.max(0, buildFreeConfig.buildFreeQueenEggClusterSize())
                + clusters * Math.max(1, buildFreeConfig.buildFreeEggClusterSize());
            return countSameVariantOvomorphs(level, location, fallbackVariant) < buildFreeCap;
        }

        int cap = location.isEndStyleHive()
            // End-style: a flat physical limit of 20 around her; there are no egg chambers to extend it.
            ? com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.STANDING_EGG_CAP
            : QUEEN_RING_EGG_CAP + HiveChamberSlots.EGG_BEDS_PER_CHAMBER * chambers;
        return countSameVariantOvomorphs(level, location, fallbackVariant) < cap;
    }

    /** Whether the reserve egg bank is below {@link #RESERVE_EGG_CAP}. */
    public static boolean hasReserveOvomorphCapacity(EggLayer eggLayer, HiveLocation location) {
        if (location.isEndStyleHive()) {
            return false; // end-style: no eggs in the reserve, only adults
        }
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            variant = eggLayer.getVariant();
        }
        var type = Ovomorph.getType(variant, false);
        return type != null && location.localReserves().getCount(type) < RESERVE_EGG_CAP;
    }

    /**
     * Memoised per hive for one second: in build-free this is an entity query over the whole territory, run every tick
     * the queen waits for room. A stale count can only let one egg past the cap, and that one banks into the reserve.
     */
    private static int countSameVariantOvomorphs(Level level, HiveLocation location, AlienVariant fallbackVariant) {
        return EGG_COUNT.get(location, level, () -> scanSameVariantOvomorphs(level, location, fallbackVariant));
    }

    private static final com.alien.common.gameplay.entity.living.alien.xenomorph.ai.SensorMemo<HiveLocation, Integer> EGG_COUNT =
        new com.alien.common.gameplay.entity.living.alien.xenomorph.ai.SensorMemo<>(20);

    private static int scanSameVariantOvomorphs(Level level, HiveLocation location, AlienVariant fallbackVariant) {
        if (location.claimedChunks().isEmpty()) {
            return 0;
        }

        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            variant = fallbackVariant;
        }

        var normalType = Ovomorph.getType(variant, false);
        var royalType = Ovomorph.getType(variant, true);
        if (normalType == null && royalType == null) {
            return 0;
        }

        var bounds = claimedChunkBounds(level, location);
        return level.getEntitiesOfClass(
            Ovomorph.class,
            bounds,
            entity -> isSameVariantOvomorph(entity.getType(), normalType, royalType)
                && location.claimedChunks().contains(new ChunkPos(entity.blockPosition()))
        ).size();
    }

    private static AABB claimedChunkBounds(Level level, HiveLocation location) {
        var minX = Integer.MAX_VALUE;
        var minZ = Integer.MAX_VALUE;
        var maxX = Integer.MIN_VALUE;
        var maxZ = Integer.MIN_VALUE;

        for (var chunk : location.claimedChunks()) {
            var chunkMinX = chunk.x * 16;
            var chunkMinZ = chunk.z * 16;
            minX = Math.min(minX, chunkMinX);
            minZ = Math.min(minZ, chunkMinZ);
            maxX = Math.max(maxX, chunkMinX + 15);
            maxZ = Math.max(maxZ, chunkMinZ + 15);
        }

        return new AABB(minX, level.getMinBuildHeight(), minZ, maxX + 1, level.getMaxBuildHeight(), maxZ + 1);
    }

    private static boolean isSameVariantOvomorph(
        EntityType<?> type,
        EntityType<? extends Ovomorph> normalType,
        EntityType<? extends Ovomorph> royalType
    ) {
        return type == normalType || type == royalType;
    }

    public static boolean noEggsNearby(EggLayer eggLayer) {
        var eggPos = eggLayer.getEggLayingPosition();
        var halfSize = MIN_HORIZONTAL_OVOMORPH_SPACING_BLOCKS;

        var searchBox = new AABB(
            eggPos.x - halfSize,
            eggPos.y - VERTICAL_OVOMORPH_CHECK_BLOCKS,
            eggPos.z - halfSize,
            eggPos.x + halfSize,
            eggPos.y + 5,
            eggPos.z + halfSize
        );

        return eggLayer.asEntity()
            .level()
            .getEntitiesOfClass(
                Ovomorph.class,
                searchBox,
                entity -> entity.getType().is(AlienEntityTypeTags.OVOMORPHS) && entity.isRooted.get()
            )
            .isEmpty();
    }

    /**
     * Whether the captive's single lay slot (the gEggHole block) is free. One block, not a zone: she has no hive, so
     * egg spacing doesn't apply; an egg sitting there stops her until it is removed.
     */
    public static boolean layZoneClearForCaptive(EggLayer eggLayer) {
        var eggPos = eggLayer.getEggLayingPosition();
        var searchBox = new AABB(net.minecraft.core.BlockPos.containing(eggPos));
        return eggLayer.asEntity()
            .level()
            .getEntitiesOfClass(
                Ovomorph.class,
                searchBox,
                entity -> entity.getType().is(AlienEntityTypeTags.OVOMORPHS)
            )
            .isEmpty();
    }

    /**
     * Whether a captive breeder's reserve bank ({@link #CAPTIVE_RESERVE_EGG_CAP}) still has room. Unused: captives no
     * longer hold the personal claim that bank lived in. Kept because it is public.
     */
    public static boolean hasCaptiveReserveCapacity(EggLayer eggLayer, HiveLocation location) {
        var variant = location.lineageVariantOrNull();
        if (variant == null) {
            variant = eggLayer.getVariant();
        }
        var type = Ovomorph.getType(variant, false);
        return type != null && location.localReserves().getCount(type) < CAPTIVE_RESERVE_EGG_CAP;
    }

    private EggLayingSensors() {
        throw new UnsupportedOperationException();
    }
}
