package com.alien.common.gameplay.command;

import com.alien.Alien;
import com.alien.common.network.payload.S2CTailPhysicsPayload;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

/**
 * {@code /avp tailphysics on|off}: switches the xenomorph spring tails, and the [TAIL-DIAG] log lines, on or off for
 * the player who runs it. Off is the default (every tail plays its clip exactly). Not saved; a restart turns it off.
 */
public final class TailPhysicsCommand {

    private TailPhysicsCommand() {}

    public static LiteralArgumentBuilder<CommandSourceStack> create() {
        return Commands.literal("tailphysics")
            .then(Commands.literal("on").executes(context -> set(context.getSource(), true)))
            .then(Commands.literal("off").executes(context -> set(context.getSource(), false)));
    }

    private static int set(CommandSourceStack source, boolean on) {
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Run this as a player: the tails are drawn on your own client."));
            return 0;
        }
        Alien.MOD.networking().sendToClient(player, new S2CTailPhysicsPayload(on));
        source.sendSuccess(
            () -> Component.literal(
                on
                    ? "Tail physics ON - [TAIL-DIAG] lines are going to your latest.log (xenos within 32 blocks)."
                    : "Tail physics OFF - tails play their animations exactly."
            ),
            false
        );
        return 1;
    }
}
