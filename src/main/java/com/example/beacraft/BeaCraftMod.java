package com.example.beacraft;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;

// client only: a server never loads it, and a server without it never refuses a player who has it
@Mod(value = BeaCraftMod.MOD_ID, dist = Dist.CLIENT)
public class BeaCraftMod {
    public static final String MOD_ID = "beacraft";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    // the agent refuses to drive a mod whose protocol it does not know, which is
    // the whole point: a stale jar used to just answer nothing and time out.
    public static final int PROTOCOL_VERSION = Protocol.VERSION;

    private static final Gson GSON = new Gson();
    private static final com.example.beacraft.utils.Guard GUARD = new com.example.beacraft.utils.Guard(LOGGER);

    private SimpleWebSocketServer server;

    private int tickCounter = 0;
    private boolean automationEnabled = false;

    public BeaCraftMod() {
        LOGGER.info("Initializing BeaCraft " + modVersion() + " on Minecraft " + gameVersion());

        startWebSocketServer();

        // Bea's ears: without this she can write in game chat but never read it
        ChatListener.register();
        BeaCraftCommand.register();

        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class,
                event -> onClientTick(net.minecraft.client.Minecraft.getInstance()));
    }

    private void onClientTick(net.minecraft.client.Minecraft client) {
        if (client.player == null)
            return;
        GUARD.run("baritone setup", com.example.beacraft.utils.Planners::prepare);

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

        // each part of the body on its own: one that throws must not take the others, or the game, down
        GUARD.run("self-preservation", () -> SelfPreservationManager.tick(client));
        GUARD.run("actions", () -> ActionManager.tick(client));
        GUARD.run("auto-eat", () -> AutoEatManager.tick(client));
        GUARD.run("clutch", () -> GravityDefyerManager.tick(client));
        GUARD.run("death", () -> DeathManager.tick(client));
        GUARD.run("stuck watchdog", () -> StuckManager.tick(client));

        // the state packet, once a second
        tickCounter++;
        if (tickCounter >= 20) {
            tickCounter = 0;
            GUARD.run("state packet", () -> {
                // join/leave come from diffing the tab list: the system chat line
                // carries no uuid and a server can reword or suppress it
                ChatListener.tickPlayerList(client);
                String jsonPacket = GameStateGatherer.captureGamePacket(client);
                if (server != null && server.hasActiveConnections()) {
                    server.broadcast(jsonPacket);
                }
            });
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
        com.example.beacraft.utils.MinecraftWorldOracle.forget();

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
        return ModList.get().getModContainerById(modId)
                .map(container -> container.getModInfo().getVersion().toString())
                .orElse("unknown");
    }
}
