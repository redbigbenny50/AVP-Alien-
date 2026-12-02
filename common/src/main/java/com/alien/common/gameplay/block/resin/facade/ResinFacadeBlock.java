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
 * ⭐ A RESIN FACADE: the BLib facade in resin. [stated] Nov 3: "the same 11 shapes also as RESIN facades in avp_alien -
 * same X-frame shape, one neutral colour; the resin placed into it decides its strain; xenos treat them as hive resin
 * (repair, climb, strain rules); an undisguised one takes the strain of the hive it's placed in."
 * <p>
 * <b>Five sets of the 11 shapes.</b> The NEUTRAL set ({@link #getVariant()} null) is the craftable item and belongs to
 * no strain. The four strain sets are named and tagged exactly like that strain's resin ({@code resin_facade_slope},
 * {@code nether_resin_facade_slope} ...), so every hive rule that reads the resin tags or maps resin by name treats a
 * strain facade as that strain's resin with no special case: acid, burning, nether freezing, irradiation, strain
 * normalisation, "standing on my own resin" and spawn denial. Strain sets have no items: every one gives back the
 * neutral facade of its shape.
 * </p>
 * <b>Strain</b> ({@link ResinFacades}): placed inside a hive it becomes the hive's strain; placed outside it stays
 * neutral until a hive's territory reaches it; disguised with a strain's resin it takes that strain.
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

    /**
     * Nov 7 - [stated] "the alien facades should only work with the resin blocks": a resin facade takes only a full
     * resin block (any strain - plain, ribbed, bone, etched, stretched, tendril, bricks, smooth), never glass, stone or
     * any other block. Taking a strain's resin still gives the facade that strain.
     */
    @Override
    public boolean acceptsDisguise(BlockState disguise) {
        return canDisguiseAs(disguise) && disguise.is(AlienBlockTags.RESIN);
    }

    /** [stated] Dec 1: only plastic facades go over other mods' pipes and cables; resin stays hive building. */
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
