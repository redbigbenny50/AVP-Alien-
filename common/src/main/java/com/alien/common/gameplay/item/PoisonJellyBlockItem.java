package com.alien.common.gameplay.item;

import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.lifecycle.ForcedQueenSettlement;
import com.alien.common.registry.init.block.AlienBlocks;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Poison jelly, compressed: storage, and the survival way to make a new queen found a hive where she stands.
 * {@link ForcedQueenSettlement} waives only the surface rule; spacing, claims and rival lineages still refuse, and the
 * block isn't consumed on a refusal.
 */
public class PoisonJellyBlockItem extends BlockItem {

    public PoisonJellyBlockItem() {
        super(AlienBlocks.POISON_JELLY_BLOCK.get(), new Properties().stacksTo(64));
    }

    @Override
    public @NotNull InteractionResult interactLivingEntity(
        @NotNull ItemStack stack,
        @NotNull Player player,
        @NotNull LivingEntity target,
        @NotNull InteractionHand hand
    ) {
        // Queens and empresses: Empress doesn't extend Queen.
        if (!(target instanceof Queen) && !(target instanceof Empress)) {
            return InteractionResult.PASS;
        }

        var queen = (com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph) target;

        // The client can't know if she'll accept (server-side hive state), so it predicts the swing and the server
        // explains a refusal a tick later.
        if (player.level().isClientSide()) {
            return InteractionResult.SUCCESS;
        }

        if (!(player.level() instanceof ServerLevel serverLevel)) {
            return InteractionResult.PASS;
        }

        var refusal = ForcedQueenSettlement.force(serverLevel, queen, player);
        if (refusal != null) {
            // Chat, not the action bar, so the refusal reason stays readable.
            player.displayClientMessage(Component.literal(refusal).withStyle(ChatFormatting.RED), false);
            // Not consumed on a refusal.
            return InteractionResult.CONSUME;
        }

        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }

        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(
        @NotNull ItemStack stack,
        Item.@NotNull TooltipContext context,
        @NotNull List<Component> tooltip,
        @NotNull TooltipFlag flag
    ) {
        super.appendHoverText(stack, context, tooltip, flag);

        // Weyland-Yutani house voice, matching the field manual: dry, corporate, disclaiming liability.
        tooltip.add(
            Component.literal("Field trials confirm that a queen sickened quickly enough will, in her panic,")
                .withStyle(ChatFormatting.GRAY)
        );
        tooltip.add(
            Component.literal("found a hive precisely where she stands.")
                .withStyle(ChatFormatting.GRAY)
        );
        tooltip.add(
            Component.literal("Open ground no longer deters her; another hive's ground still does.")
                .withStyle(ChatFormatting.GRAY)
        );
        tooltip.add(
            Component.literal("The Company considers the resulting hive the operator's to enjoy.")
                .withStyle(ChatFormatting.DARK_GRAY)
        );
    }
}
