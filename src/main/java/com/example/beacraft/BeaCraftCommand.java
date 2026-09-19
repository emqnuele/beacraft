package com.example.beacraft;

import com.example.beacraft.utils.Planners;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

/**
 * The in-game switch for the planner: {@code /beacraft baritone on|off}.
 *
 * <p>It is a client command, so nothing is sent to the server and it works on
 * any server Bea plays on.
 */
public final class BeaCraftCommand {

    private BeaCraftCommand() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommands.literal("beacraft")
                        .then(ClientCommands.literal("baritone")
                                .then(ClientCommands.literal("off")
                                        .executes(context -> set(context.getSource(), Planners.Mode.OFF)))
                                .then(ClientCommands.literal("plan")
                                        .executes(context -> set(context.getSource(), Planners.Mode.PLAN)))
                                .then(ClientCommands.literal("full")
                                        .executes(context -> set(context.getSource(), Planners.Mode.FULL)))
                                .executes(context -> status(context.getSource())))));
    }

    private static int set(FabricClientCommandSource source, Planners.Mode wanted) {
        Planners.setMode(wanted);
        if (wanted != Planners.Mode.OFF && !Planners.baritoneInstalled()) {
            source.sendFeedback(Component.literal(
                    "Baritone is not installed, so BeaCraft keeps planning on its own."));
            return 1;
        }
        source.sendFeedback(Component.literal(switch (wanted) {
            case OFF -> "BeaCraft plans and walks on its own.";
            case PLAN -> "Baritone plans the route, BeaCraft walks it.";
            case FULL -> "Baritone plans and walks it, parkour included.";
        }));
        return 1;
    }

    private static int status(FabricClientCommandSource source) {
        String installed = Planners.baritoneInstalled() ? "installed" : "not installed";
        source.sendFeedback(Component.literal("Baritone is " + installed + ", mode "
                + Planners.mode() + "; routes come from " + Planners.activeName() + "."));
        return 1;
    }
}
