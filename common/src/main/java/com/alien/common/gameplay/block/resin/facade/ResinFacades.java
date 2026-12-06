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
 * ⭐ THE STRAIN RULES FOR RESIN FACADES ([stated] Nov 3 and Nov 4), and the block swaps that keep a facade's shape, pose
 * and disguise when its strain changes. Every swap goes through {@link #swap}: the stored disguise block is taken out
 * of the old block entity first (so the old facade's removal does not drop it) and handed to the new one.
 * <ul>
 * <li><b>Placed inside a hive:</b> the hive's strain ({@link #placementBlock}). <b>Outside:</b> neutral, until a hive's
 * territory reaches it ({@link #claimByHive}, from the neutral facade's random tick).</li>
 * <li><b>Disguised with a strain's resin:</b> that strain ({@link #matchDisguiseStrain}).</li>
 * <li><b>Hive conversions</b> (strain normalisation, irradiation): the same shape in the new strain; a resin disguise
 * converts with it ({@link #convertStrain}).</li>
 * <li><b>Burnt, or nether resin frozen:</b> [stated] Nov 4 "keep the facade shape, disguised as basalt/netherrack". It
 * becomes a NEUTRAL facade (burnt resin is no longer resin) disguised as basalt or netherrack
 * ({@link #burnOrFreeze}).</li>
 * </ul>
 * [stated] Nov 4: drones rebuild a facade "only if its part of the structures design" - which is what upkeep's re-stamp
 * already does for any authored block, and a player-placed facade is cleared from a hive's open space like any player
 * block. No hive piece contains facades today, so nothing here needs to rebuild anything.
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

        // Nov 7 - a sideways slope stays sideways when the hive converts it to another strain.
        if (from.hasProperty(FacadeBlock.SIDEWAYS) && result.hasProperty(FacadeBlock.SIDEWAYS)) {
            result = result.setValue(FacadeBlock.SIDEWAYS, from.getValue(FacadeBlock.SIDEWAYS));
        }

        // Dec 6 - a stair facade keeps its bend when it changes strain.
        if (from.hasProperty(FacadeBlock.STAIRS_SHAPE) && result.hasProperty(FacadeBlock.STAIRS_SHAPE)) {
            result = result.setValue(FacadeBlock.STAIRS_SHAPE, from.getValue(FacadeBlock.STAIRS_SHAPE));
        }

        if (from.hasProperty(FacadeBlock.DISGUISED)) {
            result = result.setValue(FacadeBlock.DISGUISED, from.getValue(FacadeBlock.DISGUISED));
        }

        // Nov 7 - a lit disguise (a sea lantern) keeps shining when the hive converts the facade to another strain.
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
        // A player put it here: the hive must never take its breaking for a breach in its own walls (Oct 9 rule).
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
     * Burnt (basalt) or, for nether resin, frozen (netherrack): a NEUTRAL facade of the same shape and pose, disguised
     * as the burnt material. The burnt disguise was never a block anyone put in, so nothing is stored to give back for
     * it; whatever block the facade held drops, both when burnt (its own removal drops it) and when frozen (dropped
     * here).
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

        // Nov 7 - burnt or frozen, it wears basalt or netherrack: their light (none), not the old disguise's.
        var scorched = (frozen ? Blocks.NETHERRACK : Blocks.BASALT).defaultBlockState();
        var neutral = FacadeBlock.withDisguise(withPose(state, AlienFacades.block(null, facade.getFacadeShape())), scorched);
        level.setBlock(pos, neutral, Block.UPDATE_ALL);

        if (level.getBlockEntity(pos) instanceof FacadeBlockEntity entity) {
            entity.setDisguise(scorched, ItemStack.EMPTY);
        }
    }

    /**
     * Burning, from inside the burning facade's own removal. ⚠ NOT DONE ON THE SPOT: vanilla's removal finishes after
     * this hook and then deletes the block entity at this position - which would be the new facade's, losing its basalt
     * look. {@code tell} queues it for the next server task ({@code execute} would run it immediately on the server
     * thread).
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
     * The same resin block in another strain, by the naming every strain follows ({@code smooth_resin},
     * {@code smooth_nether_resin} ...). Anything that is not one of the four strains' resin is returned unchanged.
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
