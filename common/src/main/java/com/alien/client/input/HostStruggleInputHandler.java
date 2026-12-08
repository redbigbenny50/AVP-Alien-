package com.alien.client.input;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.parasite.HuggerStruggle;
import com.alien.common.network.payload.C2SHostStruggleMashPayload;
import net.minecraft.client.Minecraft;

/**
 * Client half of the struggle bar: while the player rides an alien (only possible when grabbed) or is being
 * face-hugged, every fresh press of jump or attack is reported to the server as one mash.
 * <p>
 * Both keys are consumed here, otherwise a left-click would swing at the carrying alien (which
 * {@code MixinProjectileUtil_AllowHittingVehicle} allows) and skip the bar. Rate-limiting lives on the server.
 */
public final class HostStruggleInputHandler {

    private static boolean jumpWasDown;

    private static boolean attackWasDown;

    private HostStruggleInputHandler() {}

    public static void handle(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null || minecraft.screen != null) {
            jumpWasDown = false;
            attackWasDown = false;
            return;
        }

        // Two struggles share this input: being carried off (we are riding an alien) and being face-hugged (a parasite
        // is riding us). The server decides which one a mash actually feeds.
        var carried = minecraft.player.getVehicle() instanceof com.alien.common.gameplay.entity.living.alien.Alien;
        var hugged = HuggerStruggle.isBeingHugged(minecraft.player);

        if (!carried && !hugged) {
            jumpWasDown = false;
            attackWasDown = false;
            return;
        }

        var jumpDown = minecraft.options.keyJump.isDown();
        var attackDown = minecraft.options.keyAttack.isDown();

        var mashed = (jumpDown && !jumpWasDown) || (attackDown && !attackWasDown);

        jumpWasDown = jumpDown;
        attackWasDown = attackDown;

        if (mashed) {
            Alien.MOD.networking().sendToServer(C2SHostStruggleMashPayload.INSTANCE);
        }

        while (minecraft.options.keyAttack.consumeClick()) {
            // Swallow the swing: the click is a struggle input, not an attack on the drone carrying us.
        }

        while (minecraft.options.keyJump.consumeClick()) {
            // Swallow the jump: it is a struggle input.
        }
    }
}
