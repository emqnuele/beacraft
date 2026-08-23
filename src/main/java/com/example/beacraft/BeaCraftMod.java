package com.example.beacraft;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;

public class BeaCraftMod implements ModInitializer {
    public static final String MOD_ID = "beacraft";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
    private SimpleWebSocketServer server;

    private int tickCounter = 0;
    private boolean automationEnabled = false;

    @Override
    public void onInitialize() {
        LOGGER.info("Initializing BeaCraft Mod...");

        startWebSocketServer();

        // Bea's ears: without this she can write in game chat but never read it
        try {
            ChatListener.register();
        } catch (NoClassDefFoundError e) {
            LOGGER.error("ClientReceiveMessageEvents not found: in-game chat will not be heard.");
        }

        // Register Client Tick
        // Note: For a strictly correct Fabric mod, client-specific code should be in a
        // ClientModInitializer
        // but for this specific Agent project, we bind it here assuming
        // Singleplayer/Local usage.
        try {
            net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                    .register(this::onClientTick);
        } catch (NoClassDefFoundError e) {
            LOGGER.error("ClientTickEvents not found. Are you running on a Server without Fabric API?");
        }
    }

    private void onClientTick(net.minecraft.client.MinecraftClient client) {
        if (client.player == null)
            return;

        boolean connected = server != null && server.hasActiveConnections();

        if (!connected) {
            if (automationEnabled) {
                deactivateAutomation(client);
            }
            return;
        }

        if (!automationEnabled) {
            activateAutomation(client);
        }

        // 0. Self Preservation (Passive Defense)
        SelfPreservationManager.tick(client);

        // 1. Legs (Movement logic)
        ActionManager.tick(client);

        // 1.5. Stomach (Auto Eat)
        AutoEatManager.tick(client);

        // 1.8. Gravity Defyer (Auto MLG)
        GravityDefyerManager.tick(client);

        // 1.9. Death Handler
        DeathManager.tick(client);

        // 1.95. Stuck Anti-Stuck Watchdog
        StuckManager.tick(client);

        // 2. Eyes (Lidar/Data sending) - Every 20 ticks (approx 1 second)
        tickCounter++;
        if (tickCounter >= 20) {
            tickCounter = 0;
            try {
                // join/leave come from diffing the tab list: the system chat line
                // carries no uuid and a server can reword or suppress it
                ChatListener.tickPlayerList(client);
                String jsonPacket = GameStateGatherer.captureGamePacket(client);
                if (server != null && connected) {
                    server.broadcast(jsonPacket); // Broadcast to Python middleware
                }
            } catch (Exception e) {
                LOGGER.error("Error generating game packet", e);
            }
        }
    }

    private void activateAutomation(net.minecraft.client.MinecraftClient client) {
        automationEnabled = true;
        tickCounter = 0;

        AutoEatManager.reset();
        SelfPreservationManager.reset(client);
        StuckManager.reset(client);
        GravityDefyerManager.reset();
        DeathManager.reset();
        ChatListener.reset();

        LOGGER.info("WebSocket client connected. Automation enabled.");
    }

    private void deactivateAutomation(net.minecraft.client.MinecraftClient client) {
        automationEnabled = false;
        tickCounter = 0;

        ActionManager.stop(true);

        AutoEatManager.reset();
        SelfPreservationManager.reset(client);
        StuckManager.reset(client);
        GravityDefyerManager.reset();
        DeathManager.reset();

        LOGGER.info("No WebSocket client connected. Automation disabled.");
    }

    private void startWebSocketServer() {
        int port = 8080;
        try {
            // Loopback only. This socket can drive the minecraft client: bound to
            // 0.0.0.0 it let anyone on the same network play as Bea, with no
            // authentication whatsoever. The brain runs on this machine.
            String host = System.getProperty("beacraft.host", "127.0.0.1");
            server = new SimpleWebSocketServer(new InetSocketAddress(host, port));
            server.setReuseAddr(true);
            server.start();
            LOGGER.info("WebSocket Server started on " + host + ":" + port);
            ActionManager.setServer(server);
        } catch (Exception e) {
            LOGGER.error("Failed to start WebSocket server on port " + port, e);
        }
    }
}
