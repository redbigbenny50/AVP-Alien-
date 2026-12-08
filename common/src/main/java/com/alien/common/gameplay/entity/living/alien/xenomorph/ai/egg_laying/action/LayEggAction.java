package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.action;

import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayingSensors;
import com.alien.common.gameplay.hive.spawning.HiveLocationSpawnGate;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.compatibility.avp_human.AVPHuman;
import com.alien.compatibility.avp_human.GeneManagerProxy;
import com.human.common.model.GeneCarrier;
import com.human.common.util.GeneIntegrityUtil;
import com.just.ai.goap.action.Action;
import net.minecraft.sounds.SoundSource;

public class LayEggAction {

    public static Action.Signal perform(Action.Context<? extends EggLayer> context) {
        var eggLayer = context.getActor();

        eggLayer.resetEggLayCooldown();

        var level = eggLayer.asEntity().level();
        var variant = shouldBeAberrant(eggLayer) ? AlienVariant.ABERRANT : eggLayer.getVariant();
        var ovomorphType = Ovomorph.getType(variant, false);

        // A physically saturated hive banks eggs into the reserve (up to RESERVE_EGG_CAP) instead of the world.
        var location = HiveLocationSpawnGate.locationContaining(level, eggLayer.asEntity().blockPosition());

        // A physical egg needs bed/ring room and a clear spot; otherwise it goes to the reserve bank, and if that is
        // full too the lay aborts. A captive breeder ignores the hive entirely: she lays into her one slot when it is
        // clear, and otherwise does nothing.
        var captiveBreeder = EggLayingSensors.isCaptiveBreeder(eggLayer);
        if (captiveBreeder) {
            location = null;
            if (ovomorphType == null || !EggLayingSensors.layZoneClearForCaptive(eggLayer)) {
                return Action.Signal.ABORT;
            }
        }

        var canPlacePhysical = captiveBreeder
            || (location != null
                && ovomorphType != null
                && EggLayingSensors.hasPhysicalOvomorphCapacity(eggLayer, location)
                && EggLayingSensors.noEggsNearby(eggLayer));

        if (!canPlacePhysical) {
            // Non-captive divert to reserve (the captive case returned above).
            if (location != null && ovomorphType != null && location.localReserves().addReturningMember(ovomorphType, 1)) {
                level.playSound(null, eggLayer.asEntity(), AlienSoundEvents.ENTITY_OVOMORPH_LAID.get(), SoundSource.HOSTILE, 1.0F, 1.0F);
                return Action.Signal.CONTINUE;
            }
            return Action.Signal.ABORT;
        }

        var ovomorph = ovomorphType == null ? null : ovomorphType.create(level);

        if (ovomorph == null) {
            return Action.Signal.ABORT;
        }

        // Snap to the block centre on X/Z so the egg doesn't straddle a seam; Y stays as computed.
        var layPosition = eggLayer.getEggLayingPosition();
        // End-style placement: the egg lands on the nearest free spot of the hive's resin around the royal (radius 8);
        // with no resin nearby it falls back to the normal exit spot.
        var endLocation = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.getByChunk(
            level.dimension(),
            eggLayer.asEntity().chunkPosition()
        );
        if (!captiveBreeder && endLocation != null && endLocation.isEndStyleHive()) {
            var resinSpot = findFreeResinSpotNear(level, eggLayer.asEntity().blockPosition(), eggLayer.getVariant());
            if (resinSpot != null) {
                layPosition = new net.minecraft.world.phys.Vec3(
                    resinSpot.getX() + 0.5,
                    resinSpot.getY(),
                    resinSpot.getZ() + 0.5
                );
            }
        }
        // Drop the egg to the first solid footing below: the lay point is at the royal's own Y, and a seated royal sits
        // well above the floor.
        var groundedY = groundedLayY(level, layPosition);

        // The egg replaces any resin vein in its cell (veins have no collision and would clip through it).
        clearResinVeinAt(level, net.minecraft.core.BlockPos.containing(layPosition.x, groundedY, layPosition.z));

        ovomorph.setPos(
            Math.floor(layPosition.x) + 0.5,
            groundedY,
            Math.floor(layPosition.z) + 0.5
        );
        ovomorph.setPersistenceRequired();
        ovomorph.isRooted.set(false);

        switch (eggLayer.getGeneManager()) {
            case GeneManagerProxy.EMPTY ignored -> { /* NO-OP */ }
            case GeneManagerProxy.Wrapper wrapper -> wrapper.transfer(ovomorph.getGeneManager(), false);
        }

        level.playSound(null, eggLayer.asEntity(), AlienSoundEvents.ENTITY_OVOMORPH_LAID.get(), SoundSource.HOSTILE, 1.0F, 1.0F);
        level.addFreshEntity(ovomorph);

        // Every physical lay also banks a reserve egg (within the cap), so stock grows with the visible eggs. A captive
        // banks nothing (location is null for her).
        if (location != null && EggLayingSensors.hasReserveOvomorphCapacity(eggLayer, location)) {
            location.localReserves().addReturningMember(ovomorphType, 1);
        }

        return Action.Signal.CONTINUE;
    }

    private static boolean shouldBeAberrant(EggLayer eggLayer) {
        if (!AVPHuman.MOD.isLoaded() || !(eggLayer instanceof GeneCarrier geneCarrier)) {
            return false;
        }

        var geneDecayLevel = GeneIntegrityUtil.getGeneDecayLevel(geneCarrier);

        return switch (geneDecayLevel) {
            case FATAL, VOLATILE -> true;
            case STABLE -> false;
            case UNSTABLE -> {
                var totalGeneIntegrity = Math.abs(GeneIntegrityUtil.getTotalGeneticIntegrity(geneCarrier));
                var chance = totalGeneIntegrity - Math.floor(totalGeneIntegrity);

                yield eggLayer.asEntity().getRandom().nextDouble() < chance;
            }
        };
    }

    private LayEggAction() {
        throw new UnsupportedOperationException();
    }

    /**
     * Removes a resin vein in the cell an egg is about to fill (cosmetic: veins don't collide). UPDATE_CLIENTS only,
     * like other hive placement, to avoid neighbour-update floods.
     */
    private static void clearResinVeinAt(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (!level.getBlockState(pos).is(com.alien.common.registry.tag.AlienBlockTags.RESIN_VEINS)) {
            return;
        }

        level.setBlock(
            pos,
            net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),
            net.minecraft.world.level.block.Block.UPDATE_CLIENTS
        );
    }

    /**
     * Drops a lay position to the first solid footing below, searching at most GROUND_SEARCH_DEPTH blocks; otherwise
     * keeps the original height rather than dropping the egg down a shaft.
     */
    private static double groundedLayY(net.minecraft.world.level.Level level, net.minecraft.world.phys.Vec3 layPosition) {
        var cursor = net.minecraft.core.BlockPos.containing(layPosition);

        for (var drop = 0; drop < GROUND_SEARCH_DEPTH; drop++) {
            var below = cursor.below();

            if (!level.getBlockState(below).getCollisionShape(level, below).isEmpty()) {
                return cursor.getY();
            }

            cursor = below;
        }

        return layPosition.y;
    }

    /** How far below the lay point to look for a floor. */
    private static final int GROUND_SEARCH_DEPTH = 8;

    /** Nearest open, standable cell whose floor is the hive's own resin, spiralling out to radius 8. */
    private static net.minecraft.core.BlockPos findFreeResinSpotNear(
        net.minecraft.world.level.Level level,
        net.minecraft.core.BlockPos center,
        com.alien.common.model.alien.variant.AlienVariant variant
    ) {
        var resinTag = switch (variant) {
            case NORMAL -> com.alien.common.registry.tag.AlienBlockTags.NORMAL_RESIN;
            case NETHER -> com.alien.common.registry.tag.AlienBlockTags.NETHER_RESIN;
            case ABERRANT -> com.alien.common.registry.tag.AlienBlockTags.ABERRANT_RESIN;
            case IRRADIATED -> com.alien.common.registry.tag.AlienBlockTags.IRRADIATED_RESIN;
        };
        for (int r = 1; r <= 8; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue; // ring only - nearest first
                    }
                    for (int dy = -2; dy <= 2; dy++) {
                        var pos = center.offset(dx, dy, dz);
                        if (
                            level.getBlockState(pos.below()).is(resinTag)
                                && level.getBlockState(pos).isAir()
                                && level.getBlockState(pos.above()).isAir()
                        ) {
                            return pos;
                        }
                    }
                }
            }
        }
        return null;
    }
}
