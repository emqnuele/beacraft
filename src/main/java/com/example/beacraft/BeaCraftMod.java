package com.example.beacraft;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;

public class BeaCraftMod implements ClientModInitializer {
    public static final String MOD_ID = "beacraft";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    // the agent refuses to drive a mod whose protocol it does not know, which is
    // the whole point: a stale jar used to just answer nothing and time out.
    public static final int PROTOCOL_VERSION = Protocol.VERSION;

    private static final Gson GSON = new Gson();

    private SimpleWebSocketServer server;

    private int tickCounter = 0;
    private boolean automationEnabled = false;

    @Override
    public void onInitializeClient() {
        LOGGER.info("Initializing BeaCraft " + modVersion() + " on Minecraft " + gameVersion());

        startWebSocketServer();

        // Bea's ears: without this she can write in game chat but never read it
        ChatListener.register();
        BeaCraftCommand.register();

        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK
                .register(this::onClientTick);
    }

    private void onClientTick(net.minecraft.client.Minecraft client) {
        if (client.player == null)
            return;
        com.example.beacraft.utils.Planners.prepare();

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

    private void activateAutomation(net.minecraft.client.Minecraft client) {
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

    private void deactivateAutomation(net.minecraft.client.Minecraft client) {
        automationEnabled = false;
        tickCounter = 0;

        ActionManager.interruptAll("the agent disconnected");

        AutoEatManager.reset();
        SelfPreservationManager.reset(client);
        StuckManager.reset(client);
        GravityDefyerManager.reset();
        DeathManager.reset();

        LOGGER.info("No WebSocket client connected. Automation disabled.");
    }

    private void startWebSocketServer() {
        // Loopback only by default. This socket can drive the minecraft client:
        // bound to 0.0.0.0 it lets anyone on the same network play as Bea, with
        // no authentication whatsoever. The brain runs on this machine.
        BeaCraftConfig config = BeaCraftConfig.load();
        com.example.beacraft.utils.Planners.configure(
                com.example.beacraft.utils.Planners.Mode.parse(config.baritoneMode(),
                        com.example.beacraft.utils.Planners.Mode.FULL),
                config.baritoneDebugRender());
        try {
            server = new SimpleWebSocketServer(
                    new InetSocketAddress(config.host(), config.port()), handshake());
            server.setReuseAddr(true);
            server.start();
            LOGGER.info("WebSocket Server starting on " + config.host() + ":" + config.port());
            ActionManager.setServer(server);
        } catch (Exception e) {
            LOGGER.error("Failed to start WebSocket server on " + config.host() + ":" + config.port(), e);
        }
    }

    /**
     * What the mod says about itself the moment an agent connects.
     *
     * Without this a two month old jar is indistinguishable from a current one:
     * it connects, answers nothing to half the commands, and every action times
     * out sixty seconds later with no explanation.
     */
    private String handshake() {
        JsonObject json = new JsonObject();
        json.addProperty("status", "CONNECTED");
        json.addProperty("message", "Welcome to BeaCraft");
        json.addProperty("protocol", PROTOCOL_VERSION);
        json.addProperty("mod_version", modVersion());
        json.addProperty("mc_version", gameVersion());
        json.addProperty("planner", com.example.beacraft.utils.Planners.activeName());
        json.addProperty("baritone_installed", com.example.beacraft.utils.Planners.baritoneInstalled());

        JsonArray actions = new JsonArray();
        for (String action : ActionManager.knownActions()) {
            actions.add(action);
        }
        json.add("actions", actions);

        JsonArray concurrent = new JsonArray();
        for (String action : ActionManager.concurrentActions()) {
            concurrent.add(action);
        }
        json.add("concurrent", concurrent);

        // how long each action may run, so the agent always waits longer than the mod works
        JsonObject budgets = new JsonObject();
        budgets.addProperty("default", com.example.beacraft.utils.Budgets.DEFAULT_SECONDS);
        com.example.beacraft.utils.Budgets.table().forEach(budgets::addProperty);
        json.add("budgets", budgets);

        return GSON.toJson(json);
    }

    private static String modVersion() {
        return versionOf(MOD_ID);
    }

    private static String gameVersion() {
        return versionOf("minecraft");
    }

    // asked of the loader rather than of minecraft: no mapping to break when
    // the mod is loaded, wrongly, on another game version
    private static String versionOf(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }
}
