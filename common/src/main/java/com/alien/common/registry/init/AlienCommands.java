package com.alien.common.registry.init;

import com.alien.Alien;
import com.alien.common.gameplay.command.count.CountCommand;
import com.alien.common.gameplay.command.hive.NearestHiveCommand;
import com.alien.common.gameplay.hive.command.HiveDebugCommands;
import com.blib.api.common.registry.v1.impl.BLibCommandRegistry;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public class AlienCommands {

    private static final BLibCommandRegistry REGISTRY = Alien.MOD.registries().createCommandRegistry();

    /** Short command root: /avp. */
    private static final String SHORT_ROOT = "avp";

    public static void initialize() {
        // One hive node in the tree; NearestHiveCommand hangs off it.
        REGISTRY.register(root(SHORT_ROOT));

        // The long root is a full duplicate, not a redirect: redirects behave like different nodes for suggestions and
        // tree walks, and existing macros and command blocks still use the old path.
        REGISTRY.register(root(Alien.MOD.id()));
    }

    /**
     * The command tree, built fresh per root: a built LiteralArgumentBuilder node can't be shared between
     * registrations.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> root(String rootName) {
        // The op check is on each command, not on /avp: Brigadier merges every mod's /avp into one node and keeps the
        // first registration's check, which would lock non-ops out of the open commands.
        return LiteralArgumentBuilder.<CommandSourceStack>literal(rootName)
            .then(opOnly(CountCommand.create()))
            .then(opOnly(com.alien.common.gameplay.command.TailPhysicsCommand.create()))
            .then(opOnly(com.alien.common.gameplay.command.PlantedFeetCommand.create()))
            .then(opOnly(HiveDebugCommands.create().then(NearestHiveCommand.create())));
    }

    private static <T extends com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, T>> T opOnly(T builder) {
        var own = builder.getRequirement();
        return builder.requires(source -> source.hasPermission(Commands.LEVEL_GAMEMASTERS) && own.test(source));
    }
}
