package com.alien.common.gameplay.block.jelly;

import com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A floor jelly vat that fills with royal or scourge jelly. {@link #JELLY_TYPE} fixes which jelly it holds; the fill
 * level (0..9) lives in {@link JellyVatBlockEntity} and picks the fill bone the block-entity renderer shows. No facing:
 * the model is symmetric. The blockstate points at {@code builtin/entity}.
 */
public class JellyVatBlock extends BaseEntityBlock {

    public static final EnumProperty<JellyType> JELLY_TYPE = EnumProperty.create("jelly_type", JellyType.class);

    // Sits within the block footprint, tall enough for the vat body; small inset so it reads as a vessel on the floor.
    private static final VoxelShape SHAPE = Block.box(2.0, 0.0, 2.0, 14.0, 14.0, 14.0);

    public JellyVatBlock(BlockBehaviour.Properties properties) {
        super(properties);
        this.registerDefaultState(this.defaultBlockState().setValue(JELLY_TYPE, JellyType.ROYAL));
    }

    @Override
    protected @NotNull MapCodec<? extends BaseEntityBlock> codec() {
        return simpleCodec(JellyVatBlock::new);
    }

    @Override
    protected @NotNull VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return SHAPE;
    }

    @Override
    protected @NotNull VoxelShape getOcclusionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return Shapes.empty();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(JELLY_TYPE);
    }

    @Override
    public BlockEntity newBlockEntity(@NotNull BlockPos pos, @NotNull BlockState state) {
        return new JellyVatBlockEntity(pos, state);
    }

    /**
     * Player-placed vats are visible to the hive as jelly storage (groundwork; the economy will consume this later).
     */
    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (
            !level.isClientSide
                && placer instanceof Player
                && level.getBlockEntity(pos) instanceof JellyVatBlockEntity vat
        ) {
            vat.setHiveVisible(true);
            vat.adoptHiveStrain();
        }
    }

    /**
     * Right-click with raw jelly adds one level (the first fill commits the type); a jelly block fills an empty vat to
     * full. Empty hand is {@link #useWithoutItem} (withdraw everything).
     */
    @Override
    protected @NotNull ItemInteractionResult useItemOn(
        ItemStack stack,
        BlockState state,
        Level level,
        BlockPos pos,
        Player player,
        InteractionHand hand,
        BlockHitResult hit
    ) {
        if (!(level.getBlockEntity(pos) instanceof JellyVatBlockEntity vat)) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        JellyType rawType = JellyItems.typeOfRawItem(stack);
        JellyType blockType = JellyItems.typeOfBlockItem(stack);

        // Not a jelly item -> let empty-hand / default handling run.
        if (rawType == null && blockType == null) {
            return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
        }

        JellyType incoming = rawType != null ? rawType : blockType;

        // Type lock: a committed vat only accepts its own type.
        if (!vat.canAccept(incoming)) {
            return ItemInteractionResult.FAIL;
        }
        // Already full: nothing to add.
        if (vat.isFull()) {
            return ItemInteractionResult.FAIL;
        }
        // A jelly block only fills an empty vat; on top of existing layers it would destroy them.
        if (blockType != null && vat.getFillLevel() > 0) {
            return ItemInteractionResult.FAIL;
        }

        if (!level.isClientSide) {
            vat.commitType(incoming);
            if (rawType != null) {
                vat.addOneLevel();
            } else {
                vat.setFillLevel(JellyVatBlockEntity.MAX_FILL);
            }
            if (!player.getAbilities().instabuild) {
                stack.shrink(1);
            }
        }
        return ItemInteractionResult.sidedSuccess(level.isClientSide);
    }

    /** Empty-hand right-click withdraws the vat's entire contents and leaves it empty and re-typeable. */
    @Override
    protected @NotNull InteractionResult useWithoutItem(
        BlockState state,
        Level level,
        BlockPos pos,
        Player player,
        BlockHitResult hit
    ) {
        if (!(level.getBlockEntity(pos) instanceof JellyVatBlockEntity vat) || vat.isEmpty()) {
            return InteractionResult.PASS;
        }
        if (!level.isClientSide) {
            JellyType type = vat.getJellyType();
            int fill = vat.getFillLevel();
            for (ItemStack drop : contentsFor(type, fill)) {
                player.getInventory().placeItemBackInInventory(drop);
            }
            vat.emptyAndUncommit();
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    /**
     * Silk touch drops the vat and its contents. A normal break drops only the contents (one raw jelly per level, or
     * one jelly block when full) and destroys the vat.
     */
    @Override
    public void playerDestroy(
        Level level,
        Player player,
        BlockPos pos,
        BlockState state,
        @Nullable BlockEntity blockEntity,
        ItemStack tool
    ) {
        // Silk touch returns the vat itself. The contents drop in onRemove, however the vat goes.
        if (!level.isClientSide && blockEntity instanceof JellyVatBlockEntity && hasSilkTouch(level, tool)) {
            popResource(level, pos, new ItemStack(this));
        }
        // Award tool damage / stats without the default block drop (we handled drops above).
        player.awardStat(net.minecraft.stats.Stats.BLOCK_MINED.get(this));
        player.causeFoodExhaustion(0.005F);
    }

    /**
     * The stored jelly drops whenever the vat goes: a player, an explosion, a command, the hive or another mod. Only a
     * player's break used to drop it, so any other removal deleted it.
     */
    @Override
    protected void onRemove(
        @org.jetbrains.annotations.NotNull BlockState state,
        @org.jetbrains.annotations.NotNull Level level,
        @org.jetbrains.annotations.NotNull BlockPos pos,
        @org.jetbrains.annotations.NotNull BlockState newState,
        boolean movedByPiston
    ) {
        // Not on a move (a Sable ship): the jelly travels with the block entity's data; dropping it too would duplicate
        // it.
        if (
            !state.is(newState.getBlock()) && !movedByPiston && !level.isClientSide && level.getBlockEntity(
                pos
            ) instanceof JellyVatBlockEntity vat
        ) {
            for (ItemStack drop : contentsFor(vat.getJellyType(), vat.getFillLevel())) {
                popResource(level, pos, drop);
            }
        }

        super.onRemove(state, level, pos, newState, movedByPiston);
    }

    /** The item stacks representing {@code fill} levels of {@code type}: a full block at MAX_FILL, else raw items. */
    private static java.util.List<ItemStack> contentsFor(JellyType type, int fill) {
        if (fill <= 0) {
            return java.util.List.of();
        }
        if (fill >= JellyVatBlockEntity.MAX_FILL) {
            return java.util.List.of(new ItemStack(JellyItems.fullBlock(type)));
        }
        return java.util.List.of(new ItemStack(JellyItems.rawItem(type), fill));
    }

    private static boolean hasSilkTouch(Level level, ItemStack tool) {
        var silk = level.registryAccess().registryOrThrow(Registries.ENCHANTMENT).getHolderOrThrow(Enchantments.SILK_TOUCH);
        return EnchantmentHelper.getItemEnchantmentLevel(silk, tool) > 0;
    }
}
