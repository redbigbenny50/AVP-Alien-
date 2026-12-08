package com.alien.common.gameplay.capture;

import com.alien.common.gameplay.item.CaptureChainItem;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;

/**
 * Shared "grab a mob with the capture chain" logic, called from the loader interaction events (Fabric
 * {@code UseEntityCallback}, NeoForge {@code PlayerInteractEvent.EntityInteract}), which fire before the mob's own
 * right-click so a trade window cannot swallow it. Returns a consuming result when handled, else
 * {@link InteractionResult#PASS}. Mirrors {@link CaptureChainItem}: grab an un-held mob or let go of your own.
 */
public final class CaptureChainInteraction {

    private CaptureChainInteraction() {}

    public static InteractionResult tryHold(Player player, Entity target, InteractionHand hand) {
        if (!(player.getItemInHand(hand).getItem() instanceof CaptureChainItem)) {
            return InteractionResult.PASS;
        }
        if (!(target instanceof Mob mob) || target == player) {
            return InteractionResult.PASS;
        }
        if (mob.getType().is(AlienEntityTypeTags.CAPTURE_CHAIN_BLACKLIST)) {
            // Bosses and other blacklisted mobs cannot be grabbed or chained.
            return InteractionResult.PASS;
        }
        // Held by another player: don't interfere with their hold.
        if (CaptureHoldManager.isHeld(mob) && !CaptureHoldManager.isHeldBy(mob, player)) {
            return InteractionResult.PASS;
        }
        if (!player.level().isClientSide && player.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            // Sneak on a chained mob: break the chain and drop the capture chain back (lead-style release).
            if (player.isShiftKeyDown() && MobChainManager.isLinked(mob)) {
                // It comes back as the metal it went on as.
                var linkMetal = MobChainManager.metalOf(mob);
                MobChainManager.unlink(mob);
                net.minecraft.world.level.block.Block.popResource(serverLevel, mob.blockPosition(), CaptureChainMetal.stack(linkMetal));
                return InteractionResult.SUCCESS;
            }
            // BLib's shared capture rules (e.g. only shackles hold a yautja unless shackled or frozen solid) apply
            // before this mob is held or chained; letting go of your own hold is never blocked. The reason shows above
            // the hotbar.
            if (
                !CaptureHoldManager.isHeldBy(mob, player)
                    && !com.blib.api.common.capture.v1.CaptureRules.allow(
                        player,
                        mob,
                        com.blib.api.common.capture.v1.CaptureRules.TOOL_CAPTURE_CHAIN
                    )
            ) {
                return InteractionResult.CONSUME;
            }
            // Already holding a different mob: chain the two together, consuming one capture chain.
            Mob heldOther = CaptureHoldManager.heldBy(serverLevel, player);
            if (
                heldOther != null
                    && !heldOther.getUUID().equals(mob.getUUID())
                    && !MobChainManager.isLinked(mob)
                    && !MobChainManager.isLinked(heldOther)
            ) {
                // A queen is never chained to another mob: the chain is spent and snaps, and a held queen goes free.
                var queen = heldOther instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen q
                    ? q
                    : mob instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen q2 ? q2 : null;
                if (queen != null) {
                    CaptureHoldManager.release(heldOther);
                    com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.announceShacklesBroken(queen);
                    if (!player.getAbilities().instabuild) {
                        player.getItemInHand(hand).shrink(1);
                    }
                    return InteractionResult.SUCCESS;
                }
                // The chain in hand is the one that joins them, so the link takes its metal.
                MobChainManager.link(heldOther, mob, CaptureChainMetal.of(player.getItemInHand(hand)));
                CaptureHoldManager.release(heldOther);
                if (!player.getAbilities().instabuild) {
                    player.getItemInHand(hand).shrink(1);
                }
                return InteractionResult.SUCCESS;
            }
            // Otherwise toggle the simple hold.
            if (CaptureHoldManager.isHeldBy(mob, player)) {
                CaptureHoldManager.release(mob);
            } else {
                CaptureHoldManager.hold(mob, player, CaptureChainMetal.of(player.getItemInHand(hand)));
            }
        }
        return InteractionResult.sidedSuccess(player.level().isClientSide);
    }
}
