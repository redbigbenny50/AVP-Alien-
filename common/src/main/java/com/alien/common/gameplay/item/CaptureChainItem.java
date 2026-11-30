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
 * The capture chain — a heavy-duty restraint used to chain a mob to a capture {@link AnchorBlock}.
 * <p>
 * Right-click a mob to take hold of it: it is registered with {@link CaptureHoldManager}, which reels it toward you and
 * restricts its distance. Right-click the same mob again to let it go. This is deliberately <em>not</em> a vanilla
 * leash — there is no rope to render through the vanilla pipeline. Binding a held mob to an anchor consumes one capture
 * chain; sneak-right-clicking the anchor releases the mob and drops the capture chain back as an item (lead-style).
 * Merely grabbing/letting go of a mob does not consume anything.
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
        // Fallback path for mobs whose own right-click does not consume the interaction. Mobs that would otherwise
        // swallow it first (e.g. villager trading) are handled earlier by the loader interaction events, which call
        // the same CaptureChainInteraction logic before the mob's interact runs.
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
                // Oct 22 - it comes back as the metal it went on as.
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
            // \u2b50 Oct 3 - [stated] "if you try to place a chain on an anchor thats detected as farther than 24 from
            // the
            // center it will say anchor too far. if youre adding additional after shes caught same rule cant be further
            // than 24 from the established center." Refused BEFORE bind(): the anchor must never think it holds a
            // queen whose bind manager turned the chain away. She stays in the player's hand to try another anchor.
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
            // Oct 22 - the chain that goes onto the anchor is the one in hand, so the anchor takes its metal.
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
