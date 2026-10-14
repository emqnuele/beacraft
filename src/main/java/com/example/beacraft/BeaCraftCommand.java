package com.example.beacraft;

import com.example.beacraft.utils.Planners;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.common.NeoForge;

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
        NeoForge.EVENT_BUS.addListener(RegisterClientCommandsEvent.class, event -> event.getDispatcher().register(
                Commands.literal("beacraft")
                        .then(Commands.literal("baritone")
                                .then(Commands.literal("off")
                                        .executes(context -> set(context.getSource(), Planners.Mode.OFF)))
                                .then(Commands.literal("plan")
                                        .executes(context -> set(context.getSource(), Planners.Mode.PLAN)))
                                .then(Commands.literal("full")
                                        .executes(context -> set(context.getSource(), Planners.Mode.FULL)))
                                .executes(context -> status(context.getSource())))));
    }

    private static int set(CommandSourceStack source, Planners.Mode wanted) {
        Planners.setMode(wanted);
        if (wanted != Planners.Mode.OFF && !Planners.baritoneInstalled()) {
            reply(source, "Baritone is not installed, so BeaCraft keeps planning on its own.");
            return 1;
        }
        reply(source, switch (wanted) {
            case OFF -> "BeaCraft plans and walks on its own.";
            case PLAN -> "Baritone plans the route, BeaCraft walks it.";
            case FULL -> "Baritone plans and walks it, parkour included.";
        });
        return 1;
    }

    private static int status(CommandSourceStack source) {
        String installed = Planners.baritoneInstalled() ? "installed" : "not installed";
        reply(source, "Baritone is " + installed + ", mode "
                + Planners.mode() + "; routes come from " + Planners.activeName() + ".");
        return 1;
    }

    private static void reply(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text), false);
    }
}
