package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import java.util.HashMap;
import java.util.Map;

/**
 * Retints any normal-strain resin inside a non-normal hive to that hive's strain. Runs after every stamp as a safety
 * net, since several routes have put normal resin into strain hives (a momentarily null lineage variant, normal vents
 * in strain piece NBTs, builders using their own variant). Wrong-strain resin is not just cosmetic: it is invisible to
 * {@code isStandingOnVariantResin} and the per-strain resin tags.
 */
public final class HiveStrainNormalisation {

    /**
     * Derived from the id rather than a hand-written table: each strain block is its normal counterpart with the strain
     * inserted before {@code resin} ({@code resin_slab} to {@code nether_resin_slab}, {@code ribbed_resin} to
     * {@code ribbed_nether_resin}), so new resin families are picked up for free.
     */
    private static final Map<String, Block> CACHE = new HashMap<>();

    private HiveStrainNormalisation() {}

    public static void normalise(ServerLevel level, HiveLocation location, BoundingBox box) {
        var variant = location.lineageVariantOrNull();

        if (variant == null || variant == AlienVariant.NORMAL) {
            return; // a normal hive wants normal resin, and a strainless one has no answer yet
        }

        var strain = variant.name().toLowerCase(java.util.Locale.ROOT);
        var pos = new BlockPos.MutableBlockPos();
        var converted = 0;

        for (var x = box.minX(); x <= box.maxX(); x++) {
            for (var y = box.minY(); y <= box.maxY(); y++) {
                for (var z = box.minZ(); z <= box.maxZ(); z++) {
                    pos.set(x, y, z);

                    var state = level.getBlockState(pos);

                    // The NORMAL_RESIN tag is the gate: only normal-strain resin is in it, so anything else (player
                    // blocks, stone)
                    // is left alone.
                    if (!state.is(AlienBlockTags.NORMAL_RESIN)) {
                        continue;
                    }

                    // A resin facade converts in its own shape, keeping its pose and disguise; a plain block swap would
                    // drop the disguise.
                    if (state.getBlock() instanceof com.alien.common.gameplay.block.resin.facade.ResinFacadeBlock) {
                        com.alien.common.gameplay.block.resin.facade.ResinFacades.convertStrain(level, pos, state, variant);
                        converted++;
                        continue;
                    }

                    var replacement = strainCounterpart(state.getBlock(), strain);

                    if (replacement == null) {
                        continue;
                    }

                    // copyProperties keeps slab halves, stair shapes, waterlogging and vent facing; defaultBlockState()
                    // would flatten them.
                    // Keeps a node's cursors and a vent's kind and owner too.
                    com.alien.common.gameplay.entity.living.alien.ResinManager.swapKeepingBlockEntity(
                        level,
                        pos.immutable(),
                        copyProperties(state, replacement.defaultBlockState()),
                        2
                    );
                    converted++;
                }
            }
        }

        if (converted > 0) {
            com.alien.Alien.LOGGER.info(
                "Hive: retinted {} normal-strain block(s) to {} inside a stamped piece at {}",
                converted,
                strain,
                box.getCenter()
            );
        }
    }

    private static @org.jetbrains.annotations.Nullable Block strainCounterpart(Block normal, String strain) {
        var key = BuiltInRegistries.BLOCK.getKey(normal);
        var path = key.getPath();

        if (!path.contains("resin")) {
            return null;
        }

        var wanted = path.replaceFirst("resin", strain + "_resin");

        return CACHE.computeIfAbsent(wanted, id -> {
            var located = ResourceLocation.fromNamespaceAndPath(key.getNamespace(), id);

            return BuiltInRegistries.BLOCK.containsKey(located) ? BuiltInRegistries.BLOCK.get(located) : null;
        });
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static BlockState copyProperties(BlockState from, BlockState to) {
        var result = to;

        for (var property : from.getProperties()) {
            if (result.hasProperty(property)) {
                result = result.setValue(
                    (net.minecraft.world.level.block.state.properties.Property) property,
                    (Comparable) from.getValue(property)
                );
            }
        }

        return result;
    }
}
