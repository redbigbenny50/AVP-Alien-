package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.ovomorph.EggCarryDiag;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 🚨 TEMPORARY - Nov 22 egg-carrying diagnostic ({@link EggCarryDiag}). Changes nothing; it only writes log lines.
 * <p>
 * This is where a right-click on an entity first lands on the server, before the loader's interact events and so before
 * any other mod can cancel it. It notes that the click arrived, and afterwards whether the egg ever saw it.
 * <p>
 * ⚠ handleInteract runs twice for each packet: once on the network thread, where it immediately re-queues itself for
 * the server thread (PacketUtils.ensureRunningOnSameThread throws to leave), and then for real. Only the server-thread
 * run is looked at, and the thread is checked before any field here is touched.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class MixinServerGamePacketListenerImpl_EggCarryDiag {

    @Shadow
    public ServerPlayer player;

    @Unique
    private boolean avp_alien$eggDiagWatching;

    @Unique
    private int avp_alien$eggDiagCallsBefore;

    @Inject(method = "handleInteract", at = @At("HEAD"))
    private void avp_alien$eggDiagClickArrived(ServerboundInteractPacket packet, CallbackInfo ci) {
        if (!player.server.isSameThread()) {
            return;
        }

        avp_alien$eggDiagCallsBefore = EggCarryDiag.mobInteractCalls();
        avp_alien$eggDiagWatching = EggCarryDiag.onEntityClick(player, packet);
    }

    @Inject(method = "handleInteract", at = @At("RETURN"))
    private void avp_alien$eggDiagClickHandled(ServerboundInteractPacket packet, CallbackInfo ci) {
        if (!player.server.isSameThread() || !avp_alien$eggDiagWatching) {
            return;
        }

        avp_alien$eggDiagWatching = false;

        if (EggCarryDiag.mobInteractCalls() == avp_alien$eggDiagCallsBefore) {
            EggCarryDiag.onEntityClickBlocked(player, packet);
        }
    }
}
