package com.alien.common.gameplay.block.resin.facade;

import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.tag.AlienBlockTags;
import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeBlockEntity;
import com.blib.api.common.block.v1.facade.FacadeShape;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * BLib's facade in resin. The neutral set ({@link #getVariant()} null) is the craftable item. The four strain sets are
 * named and tagged like that strain's resin, so every hive rule treats them as that resin; they have no items and drop
 * the neutral facade. Strain ({@link ResinFacades}): placed in a hive it takes the hive's strain, outside it stays
 * neutral until a hive's territory reaches it, and disguising it with a strain's resin gives it that strain.
 */
public class ResinFacadeBlock extends FacadeBlock {

    private final @Nullable AlienVariant variant;

    private final Supplier<? extends net.minecraft.world.level.ItemLike> neutralItem;

    public ResinFacadeBlock(
        FacadeShape shape,
        @Nullable AlienVariant variant,
        Supplier<? extends BlockEntityType<? extends FacadeBlockEntity>> blockEntityType,
        Supplier<? extends net.minecraft.world.level.ItemLike> neutralItem,
        Properties properties
    ) {
        super(shape, blockEntityType, properties);
        this.variant = variant;
        this.neutralItem = neutralItem;
    }

    /** Takes only full resin blocks (any strain) as a disguise; a strain's resin also gives the facade that strain. */
    @Override
    public boolean acceptsDisguise(BlockState disguise) {
        return canDisguiseAs(disguise) && disguise.is(AlienBlockTags.RESIN);
    }

    /** Only plastic facades cover other mods' pipes and cables; resin stays hive building. */
    @Override
    public boolean coversOtherModsPipes() {
        return false;
    }

    /** The strain, or null for a neutral facade. */
    public @Nullable AlienVariant getVariant() {
        return variant;
    }

    /** Placed inside a hive: that hive's strain. Outside: neutral. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        var placed = super.getStateForPlacement(context);

        if (variant != null || placed == null) {
            return placed;
        }

        var target = ResinFacades.placementBlock(context.getLevel(), context.getClickedPos(), getFacadeShape());

        return target == this ? placed : ResinFacades.withPose(placed, target);
    }

    /** An undisguised neutral facade checks now and then whether a hive's territory has reached it. */
    @Override
    protected boolean isRandomlyTicking(BlockState state) {
        return variant == null && !state.getValue(DISGUISED);
    }

    @Override
    protected void randomTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        ResinFacades.claimByHive(level, pos, state);
    }

    /** Disguising with a strain's resin gives the facade that strain. */
    @Override
    protected ItemInteractionResult useItemOn(
        ItemStack stack,
        BlockState state,
        Level level,
        BlockPos pos,
        Player player,
        InteractionHand hand,
        BlockHitResult hit
    ) {
        var result = super.useItemOn(stack, state, level, pos, player, hand, hit);

        if (!level.isClientSide && result.consumesAction()) {
            ResinFacades.matchDisguiseStrain(level, pos);
        }

        return result;
    }

    /** Every resin facade gives back the one neutral facade of its shape. */
    @Override
    public ItemStack getFacadeItem(BlockState state) {
        return new ItemStack(neutralItem.get());
    }

    @Override
    public ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state) {
        return new ItemStack(neutralItem.get());
    }
}
