package com.alien.common.gameplay.command;

import com.alien.Alien;
import com.alien.common.network.payload.S2CPlantedFeetPayload;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/**
 * {@code /avp plantedfeet on|off}: toggles procedural planted limbs for the player who runs it - facehuggers and the
 * xenomorph castes (see XenomorphPlantedLimbs). Off by default and not saved.
 */
public final class PlantedFeetCommand {

    private PlantedFeetCommand() {}

    /** {@return the {@code plantedfeet} branch of {@code /avp}} */
    public static LiteralArgumentBuilder<CommandSourceStack> create() {
        return Commands.literal("plantedfeet")
            .then(Commands.literal("on").executes(context -> set(context.getSource(), true)))
            .then(Commands.literal("off").executes(context -> set(context.getSource(), false)));
    }

    private static int set(CommandSourceStack source, boolean on) {
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Run this as a player: the legs are drawn on your own client."));
            return 0;
        }
        Alien.MOD.networking().sendToClient(player, new S2CPlantedFeetPayload(on));
        source.sendSuccess(
            () -> Component.literal(
                on
                    ? "Planted feet ON - facehuggers step on the real ground, walls and ceilings; drones, runners, "
                        + "prowlers, bursters, warriors, spitters and praetorians plant their feet when walking and their "
                        + "hands and feet on walls and ceilings; boilers plant their feet (your client only)."
                    : "Planted feet OFF - facehugger and xenomorph limbs play their animations."
            ),
            false
        );
        return 1;
    }
}
