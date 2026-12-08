package com.alien.common.network.handler;

import com.alien.common.gameplay.entity.living.alien.parasite.HuggerStruggle;
import com.alien.common.gameplay.hive.party.HostStruggle;
import com.alien.common.network.payload.C2SHostStruggleMashPayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * One mash packet serves both struggles (carried by a drone, or a facehugger on your face). They can't run at once and
 * each ignores a mash unless it is active, so the packet is offered to both.
 */
public final class HostStruggleMashHandler {

    private HostStruggleMashHandler() {}

    public static void handle(C2SHostStruggleMashPayload payload, Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            HostStruggle.onMash(serverPlayer);
            HuggerStruggle.onMash(serverPlayer);
        }
    }
}
