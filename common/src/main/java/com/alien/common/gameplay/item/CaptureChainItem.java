package com.alien.common.gameplay.item;

import com.alien.common.gameplay.block.capture.anchor.AnchorBlock;
import com.alien.common.gameplay.block.entity.capture.anchor.AnchorBlockEntity;
import com.alien.common.gameplay.capture.CaptureChainInteraction;
import com.alien.common.gameplay.capture.CaptureHoldManager;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.NotNull;

/**
 * The capture chain: right-click a mob to hold it ({@link CaptureHoldManager} reels it in and limits its distance),
 * again to let go. Binding a held mob to a capture {@link AnchorBlock} uses one chain; sneak-right-clicking the anchor
 * releases the mob and drops the chain back, like a lead. Not a vanilla leash.
 */
public class CaptureChainItem extends Item {

    public static final String ANCHOR_TOO_FAR_KEY = "message.avp_alien.capture_chain.anchor_too_far";

    public static final String NO_ROOM_KEY = "message.avp_alien.capture_chain.no_room";

    public CaptureChainItem(Properties properties) {
        super(properties);
    }

    @Override
    public @NotNull InteractionResult interactLivingEntity(
        @NotNull ItemStack stack,
        @NotNull Player player,
        @NotNull LivingEntity target,
        @NotNull InteractionHand hand
    ) {
        // Fallback for mobs whose own right-click doesn't consume the interaction; mobs that would swallow it (e.g.
        // villager trading) are handled earlier by the loader interaction events with the same logic.
        InteractionResult result = CaptureChainInteraction.tryHold(player, target, hand);
        if (result != InteractionResult.PASS) {
            return result;
        }
        return super.interactLivingEntity(stack, player, target, hand);
    }

    @Override
    public @NotNull InteractionResult useOn(@NotNull UseOnContext context) {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        Player player = context.getPlayer();
        if (
            player == null
                || !(level.getBlockState(pos).getBlock() instanceof AnchorBlock)
                || !(level.getBlockEntity(pos) instanceof AnchorBlockEntity anchor)
        ) {
            return super.useOn(context);
        }
        if (level.isClientSide || !(level instanceof ServerLevel serverLevel)) {
            return InteractionResult.SUCCESS;
        }

        // Sneak: release any existing chain. The physical chain frees and drops back as an item (lead-style).
        if (player.isShiftKeyDown()) {
            if (anchor.hasChain()) {
                // It comes back as the metal it went on as.
                var anchorMetal = anchor.getChainMetal();
                anchor.release("player " + player.getGameProfile().getName() + " took the chain off with a capture chain in hand");
                Block.popResource(serverLevel, pos, com.alien.common.gameplay.capture.CaptureChainMetal.stack(anchorMetal));
                return InteractionResult.CONSUME;
            }
            return InteractionResult.PASS;
        }

        // Already chained: leave it.
        if (anchor.hasChain()) {
            return InteractionResult.PASS;
        }

        // Hand the mob the player is currently holding over to the anchor.
        Mob held = CaptureHoldManager.heldBy(serverLevel, player);
        if (held != null) {
            // A queen's anchor must be within 24 blocks of the established centre. Refused before bind(), so the anchor
            // never thinks it holds a queen the bind manager turned away; she stays in the player's hand.
            if (held instanceof Queen queen) {
                var binds = queen.getBindManager();
                if (!binds.hasRoomForChain() || !binds.canAttachFrom(pos)) {
                    player.displayClientMessage(
                        Component.translatableWithFallback(
                            binds.hasRoomForChain() ? ANCHOR_TOO_FAR_KEY : NO_ROOM_KEY,
                            binds.hasRoomForChain() ? "Anchor too far" : "She can't take any more chains"
                        ),
                        true
                    );
                    return InteractionResult.FAIL;
                }
            }
            // The anchor takes the metal of the chain in hand.
            anchor.bind(held, com.alien.common.gameplay.capture.CaptureChainMetal.of(context.getItemInHand()));
            CaptureHoldManager.release(held);
            if (!player.getAbilities().instabuild) {
                context.getItemInHand().shrink(1);
            }
            return InteractionResult.CONSUME;
        }
        return InteractionResult.PASS;
    }
}
