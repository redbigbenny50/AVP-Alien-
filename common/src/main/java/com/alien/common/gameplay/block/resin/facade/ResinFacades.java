package com.alien.common.gameplay.block.resin.facade;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.spawning.HiveLocationSpawnGate;
import com.alien.common.gameplay.level.saveddata.PlayerPlacedResinData;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.block.AlienFacades;
import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Strain rules for resin facades, and the swaps (all via {@link #swap}) that keep shape, pose and disguise when the
 * strain changes. Placed in a hive it takes the hive's strain, outside it stays neutral until a hive's territory
 * reaches it; a strain's resin disguise gives that strain; hive conversions keep the shape; burnt or frozen facades
 * become neutral, disguised as basalt or netherrack.
 */
public final class ResinFacades {

    private ResinFacades() {}

    /** Copies a facade's pose (facing, half, disguised) onto another facade block. */
    public static BlockState withPose(BlockState from, Block to) {
        var result = to.defaultBlockState();

        if (from.hasProperty(FacadeBlock.FACING)) {
            result = result.setValue(FacadeBlock.FACING, from.getValue(FacadeBlock.FACING));
        }

        if (from.hasProperty(FacadeBlock.HALF)) {
            result = result.setValue(FacadeBlock.HALF, from.getValue(FacadeBlock.HALF));
        }

        // A sideways slope stays sideways when converted to another strain.
        if (from.hasProperty(FacadeBlock.SIDEWAYS) && result.hasProperty(FacadeBlock.SIDEWAYS)) {
            result = result.setValue(FacadeBlock.SIDEWAYS, from.getValue(FacadeBlock.SIDEWAYS));
        }

        // A stair facade keeps its bend when it changes strain.
        if (from.hasProperty(FacadeBlock.STAIRS_SHAPE) && result.hasProperty(FacadeBlock.STAIRS_SHAPE)) {
            result = result.setValue(FacadeBlock.STAIRS_SHAPE, from.getValue(FacadeBlock.STAIRS_SHAPE));
        }

        if (from.hasProperty(FacadeBlock.DISGUISED)) {
            result = result.setValue(FacadeBlock.DISGUISED, from.getValue(FacadeBlock.DISGUISED));
        }

        // A lit disguise (e.g. a sea lantern) keeps shining when converted to another strain.
        if (from.hasProperty(FacadeBlock.LIGHT) && result.hasProperty(FacadeBlock.LIGHT)) {
            result = result.setValue(FacadeBlock.LIGHT, from.getValue(FacadeBlock.LIGHT));
        }

        return result;
    }

    /** The facade a neutral facade becomes when placed here: the strain of the hive that owns this chunk, if any. */
    public static Block placementBlock(Level level, BlockPos pos, com.blib.api.common.block.v1.facade.FacadeShape shape) {
        return AlienFacades.block(hiveStrain(level, pos), shape);
    }

    /** Neutral and undisguised: take the strain of a hive whose territory now covers it. */
    public static void claimByHive(ServerLevel level, BlockPos pos, BlockState state) {
        if (
            !(state.getBlock() instanceof ResinFacadeBlock facade) || facade.getVariant() != null || state.getValue(FacadeBlock.DISGUISED)
        ) {
            return;
        }

        var strain = hiveStrain(level, pos);

        if (strain == null) {
            return;
        }

        level.setBlock(pos, withPose(state, AlienFacades.block(strain, facade.getFacadeShape())), Block.UPDATE_ALL);
        // Player-placed: the hive must never take its breaking for a breach in its own walls.
        PlayerPlacedResinData.getOrCreate(level).record(pos);
    }

    /** After disguising: a disguise of a strain's resin gives the facade that strain. Any other block keeps its own. */
    public static void matchDisguiseStrain(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);

        if (!(state.getBlock() instanceof ResinFacadeBlock facade) || !state.getValue(FacadeBlock.DISGUISED)) {
            return;
        }

        if (!(level.getBlockEntity(pos) instanceof FacadeBlockEntity entity) || entity.getDisguise() == null) {
            return;
        }

        var type = AlienVariantTypes.getForOrNull(entity.getDisguise());

        if (type == null || type.variant() == facade.getVariant()) {
            return;
        }

        swap(level, pos, state, AlienFacades.block(type.variant(), facade.getFacadeShape()), null);
    }

    /**
     * Hive conversions (strain normalisation, the irradiation sweep): the same shape in {@code target}'s strain,
     * keeping its pose. A disguise of resin converts to the matching block of the new strain, and the block given back
     * on removal converts with it; any other disguise stays as it is.
     */
    public static void convertStrain(Level level, BlockPos pos, BlockState state, AlienVariant target) {
        if (!(state.getBlock() instanceof ResinFacadeBlock facade)) {
            return;
        }

        BlockState disguise = null;

        if (
            state.getValue(FacadeBlock.DISGUISED) && level.getBlockEntity(pos) instanceof FacadeBlockEntity entity && entity
                .getDisguise() != null
        ) {
            disguise = resinCounterpart(entity.getDisguise(), target);
        }

        swap(level, pos, state, AlienFacades.block(target, facade.getFacadeShape()), disguise);
    }

    /**
     * Burnt (basalt) or, for nether resin, frozen (netherrack): a neutral facade of the same shape and pose disguised
     * as that material. Nothing is stored to give back for that disguise; the old held block drops (by the facade's own
     * removal when burnt, here when frozen).
     */
    public static void burnOrFreeze(Level level, BlockPos pos, BlockState state, boolean frozen) {
        if (!(state.getBlock() instanceof ResinFacadeBlock facade)) {
            return;
        }

        if (level.getBlockEntity(pos) instanceof FacadeBlockEntity entity) {
            var held = entity.clearDisguise();

            if (!held.isEmpty()) {
                Block.popResource(level, pos, held);
            }
        }

        // Burnt or frozen, it wears basalt or netherrack, and their light (none), not the old disguise's.
        var scorched = (frozen ? Blocks.NETHERRACK : Blocks.BASALT).defaultBlockState();
        var neutral = FacadeBlock.withDisguise(withPose(state, AlienFacades.block(null, facade.getFacadeShape())), scorched);
        level.setBlock(pos, neutral, Block.UPDATE_ALL);

        if (level.getBlockEntity(pos) instanceof FacadeBlockEntity entity) {
            entity.setDisguise(scorched, ItemStack.EMPTY);
        }
    }

    /**
     * Burning, from inside the burning facade's own removal. Deferred because vanilla deletes the block entity at this
     * position after this hook, which would be the new facade's. {@code tell} queues it for the next server task.
     */
    public static void burnLater(ServerLevel level, BlockPos pos, BlockState state) {
        var server = level.getServer();
        var at = pos.immutable();

        server.tell(new net.minecraft.server.TickTask(server.getTickCount(), () -> {
            if (!level.isLoaded(at)) {
                return;
            }

            burnOrFreeze(level, at, state, false);
            com.alien.common.gameplay.hive.structure.HiveBurnCooldown.onConverted(level, at);
        }));
    }

    /**
     * Swaps the facade at {@code pos} for {@code target} in the same pose, keeping its disguise and the block stored to
     * give back. {@code newDisguise}, when given, replaces the disguise (the stored block converts with it).
     */
    private static void swap(Level level, BlockPos pos, BlockState state, Block target, @Nullable BlockState newDisguise) {
        if (state.is(target)) {
            return;
        }

        BlockState disguise = null;
        var returnItem = ItemStack.EMPTY;

        if (level.getBlockEntity(pos) instanceof FacadeBlockEntity entity) {
            disguise = entity.getDisguise();
            // Taken out first, so the old facade's removal does not also drop it.
            returnItem = entity.clearDisguise();
        }

        if (newDisguise != null && disguise != null && newDisguise != disguise) {
            disguise = newDisguise;

            if (!returnItem.isEmpty()) {
                returnItem = new ItemStack(newDisguise.getBlock());
            }
        }

        level.setBlock(pos, withPose(state, target), Block.UPDATE_ALL);

        if (disguise != null && level.getBlockEntity(pos) instanceof FacadeBlockEntity entity) {
            entity.setDisguise(disguise, returnItem);
        }
    }

    /** The strain of the live hive that owns this chunk, or null outside any hive (or a hive with no strain yet). */
    private static @Nullable AlienVariant hiveStrain(Level level, BlockPos pos) {
        var location = HiveLocationSpawnGate.locationContaining(level, pos);

        return location == null ? null : location.lineageVariantOrNull();
    }

    /**
     * The same resin block in another strain, by the shared naming ({@code smooth_resin}, {@code smooth_nether_resin},
     * ...). Anything that is not one of the four strains' resin comes back unchanged.
     */
    private static BlockState resinCounterpart(BlockState disguise, AlienVariant target) {
        if (AlienVariantTypes.getForOrNull(disguise) == null) {
            return disguise;
        }

        var key = BuiltInRegistries.BLOCK.getKey(disguise.getBlock());
        var normal = key.getPath().replaceFirst("(nether|aberrant|irradiated)_resin", "resin");
        var wanted = target == AlienVariant.NORMAL
            ? normal
            : normal.replaceFirst("resin", target.name().toLowerCase(Locale.ROOT) + "_resin");
        var id = ResourceLocation.fromNamespaceAndPath(key.getNamespace(), wanted);

        if (!BuiltInRegistries.BLOCK.containsKey(id)) {
            return disguise;
        }

        return BuiltInRegistries.BLOCK.get(id).defaultBlockState();
    }
}
