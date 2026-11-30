package com.alien.mixin.client;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarryDiag;
import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarrying;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 🚨 TEMPORARY - Nov 22 egg-carrying diagnostic ({@link EggCarryDiag}). Changes nothing; it only writes log lines, to
 * the PLAYER'S OWN latest.log.
 * <p>
 * Minecraft.startUseItem is where the game turns a right-click into "use this entity", "use this block" or "use the
 * item in the air", from whatever the crosshair is on. This notes what it was on - the one thing the server cannot
 * know. A held button repeats every 4 ticks, so the same answer is only written again after a second.
 */
@Mixin(Minecraft.class)
public abstract class MixinMinecraft_EggCarryDiag {

    @Unique
    private String avp_alien$eggDiagLast = "";

    @Unique
    private long avp_alien$eggDiagLastAt = Long.MIN_VALUE;

    @Inject(method = "startUseItem", at = @At("HEAD"))
    private void avp_alien$eggDiagRightClick(CallbackInfo ci) {
        var minecraft = (Minecraft) (Object) this;
        var player = minecraft.player;

        if (player == null || minecraft.level == null) {
            return;
        }

        var carried = EggCarrying.carriedBy(player);
        var hit = minecraft.hitResult;
        var aimedEntity = hit instanceof EntityHitResult entityHit ? entityHit.getEntity() : null;

        if (carried == null && !(aimedEntity instanceof Ovomorph)) {
            return;
        }

        String aim;
        if (aimedEntity != null) {
            aim = "ENTITY " + EggCarryDiag.name(aimedEntity) + (aimedEntity == carried ? " (the egg in their arms)" : "");
        } else if (hit instanceof BlockHitResult blockHit && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
            aim = "BLOCK " + minecraft.level.getBlockState(blockHit.getBlockPos()).getBlock().getDescriptionId()
                + " at " + blockHit.getBlockPos().toShortString();
        } else {
            aim = "NOTHING (air)";
        }

        var line = "aim=" + aim
            + " crouch=" + player.isShiftKeyDown()
            + " clientKnowsItCarries=" + EggCarryDiag.name(carried)
            + " hand=" + EggCarryDiag.hand(player)
            + " handsBusy=" + player.isHandsBusy()
            + " breakingBlock=" + (minecraft.gameMode != null && minecraft.gameMode.isDestroying());
        var now = minecraft.level.getGameTime();

        if (line.equals(avp_alien$eggDiagLast) && now - avp_alien$eggDiagLastAt < 20L) {
            return;
        }

        avp_alien$eggDiagLast = line;
        avp_alien$eggDiagLastAt = now;
        EggCarryDiag.log("CLIENT right-click: {}", line);
    }
}
