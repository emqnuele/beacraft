package com.example.beacraft;

import com.example.beacraft.skills.*;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class ActionManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-action");
    private static final Gson gson = new Gson();

    /**
     * Every action this build understands, announced in the handshake.
     *
     * One list drives both what the agent is told it can ask for and what is
     * accepted below, so a mod that is older than the brain says so out loud
     * instead of swallowing the command.
     */
    private static final Set<String> KNOWN_ACTIONS = Collections.unmodifiableSet(new LinkedHashSet<>(List.of(
            "move_to", "stop_moving", "look_at", "mine_block", "place_block", "select_slot",
            "find_block", "pillar_up", "mine_down", "bridge", "craft_item", "use_block",
            "smelt_item", "store_item", "retrieve_item", "equip_item", "discard_item",
            "eat_food", "attack_entity", "check_death_log", "request_screenshot", "chat",
            "goto_player", "follow_player", "give_item")));

    public static Set<String> knownActions() {
        return KNOWN_ACTIONS;
    }

    private static Skill currentSkill = null;
    private static String currentActionName = "idle";

    public static Skill getCurrentSkill() {
        return currentSkill;
    }

    public static String getCurrentActionName() {
        return currentActionName != null ? currentActionName : "idle";
    }

    public static void updateCurrentAction(String name) {
        currentActionName = name;
        // Optional: Broadcast update immediately?
        // No, the tick loop sends GamePacket which includes this.
        // But if we want instant feedback we could.
        // For now, just updating the state variable is enough for the next GamePacket.
    }

    public static boolean isBusy() {
        return currentSkill != null;
    }

    public static void startSkill(Skill newSkill, JsonObject params) {
        if (newSkill != null) {
            stop(); // Stop previous
            LOGGER.info("Starting skill programmatically: " + newSkill.getClass().getSimpleName());
            currentSkill = newSkill;
            currentActionName = "programmatic_" + newSkill.getClass().getSimpleName();
            currentSkill.start(params, MinecraftClient.getInstance());
        }
    }

    public static void handleCommand(String message) {
        try {
            if (server == null || !server.hasActiveConnections()) {
                LOGGER.warn("Ignoring command because automation is disabled (no active WebSocket connection).");
                return;
            }

            JsonObject json = gson.fromJson(message, JsonObject.class);
            if (!json.has("action"))
                return;

            String action = json.get("action").getAsString();
            JsonObject params = json.has("parameters") ? json.getAsJsonObject("parameters") : new JsonObject();

            // checked before stopping anything: an action this build does not
            // have must not also kill the skill that was running
            if (!KNOWN_ACTIONS.contains(action)) {
                LOGGER.warn("Unknown action: " + action);
                broadcastFailure(action, "FAILURE_UNKNOWN_ACTION",
                        "this build of the mod does not know '" + action + "': it is older than the agent driving it");
                return;
            }

            LOGGER.info("Executing action: " + action);

            // Stop previous skill
            stop();

            Skill newSkill = null;

            switch (action) {
                case "move_to":
                    newSkill = new MoveSkill();
                    break;

                case "stop_moving":
                    // Algorithm already stopped above.
                    return;

                case "look_at":
                    newSkill = new LookSkill();
                    break;

                case "mine_block":
                    newSkill = new MineSkill();
                    break;

                case "place_block":
                    newSkill = new PlaceSkill();
                    break;

                case "select_slot":
                    newSkill = new InventorySkill();
                    break;

                case "find_block":
                    newSkill = new FindSkill();
                    break;

                case "pillar_up":
                    newSkill = new PillarSkill();
                    break;

                case "mine_down":
                    newSkill = new MineDownSkill();
                    break;

                case "bridge":
                    newSkill = new BridgeSkill();
                    break;

                case "craft_item":
                    newSkill = new CraftingSkill();
                    break;
                case "use_block":
                    newSkill = new InteractBlockSkill();
                    break;
                case "smelt_item":
                    newSkill = new SmeltSkill();
                    break;
                case "store_item":
                    params.addProperty("mode", "store"); // Inject mode
                    newSkill = new ContainerSkill();
                    break;
                case "retrieve_item":
                    params.addProperty("mode", "retrieve"); // Inject mode
                    newSkill = new ContainerSkill();
                    break;
                case "equip_item":
                    newSkill = new EquipSkill();
                    break;
                case "discard_item":
                    newSkill = new DiscardSkill();
                    break;
                case "eat_food":
                    newSkill = new EatSkill();
                    break;
                case "attack_entity":
                    newSkill = new AttackSkill();
                    break;
                case "check_death_log":
                    broadcast(DeathManager.getLastDeathInfo());
                    break;
                case "request_screenshot":
                    com.example.beacraft.utils.ScreenshotUtils.captureAndBroadcast(MinecraftClient.getInstance(),
                            server);
                    break;
                case "chat":
                    newSkill = new ChatSkill();
                    break;

                // --- playing WITH people, not just near them ---
                case "goto_player":
                    params.addProperty("once", true);
                    newSkill = new FollowSkill();
                    break;
                case "follow_player":
                    params.addProperty("once", false);
                    newSkill = new FollowSkill();
                    break;
                case "give_item":
                    newSkill = new GiveSkill();
                    break;

                default:
                    // declared in KNOWN_ACTIONS but not wired here: a bug in this file
                    LOGGER.error("Action '" + action + "' is declared but not implemented.");
                    broadcastFailure(action, "FAILURE_NOT_IMPLEMENTED", "declared but not wired to a skill");
            }

            if (newSkill != null) {
                currentSkill = newSkill;
                currentActionName = action;
                currentSkill.start(params, MinecraftClient.getInstance());
            }

        } catch (Exception e) {
            LOGGER.error("Failed to parse command: " + message, e);
        }
    }

    private static SimpleWebSocketServer server;

    public static void setServer(SimpleWebSocketServer s) {
        server = s;
    }

    public static void broadcast(String message) {
        if (server != null) {
            server.broadcast(message);
        }
    }

    private static void broadcastFailure(String action, String result, String message) {
        JsonObject json = new JsonObject();
        json.addProperty("status", "FINISHED");
        json.addProperty("action", action);
        json.addProperty("result", result);
        json.addProperty("message", message);
        broadcast(gson.toJson(json));
    }

    public static void stop() {
        stop(false);
    }

    public static void stop(boolean silent) {
        if (currentSkill != null) {
            currentSkill.stop(MinecraftClient.getInstance());
            // Broadcast interrupted?
            if (server != null && !silent) {
                server.broadcast("{\"status\": \"FINISHED\", \"action\": \"unknown\", \"result\": \"INTERRUPTED\"}");
            }
            currentSkill = null;
        }
        currentActionName = "idle";
    }

    // Called every client tick (Main Thread)
    public static void tick(MinecraftClient client) {
        if (client.player == null)
            return;

        if (currentSkill != null) {
            idleTimer = 0; // Reset timer on activity
            centerYaw = client.player.getYaw(); // Reset idle center

            currentSkill.tick(client);
            if (currentSkill.isFinished()) {
                LOGGER.info("Skill " + currentSkill.getClass().getSimpleName() + " finished. Result: "
                        + currentSkill.getResult());
                currentSkill.stop(client);

                // Broadcast success
                if (server != null) {
                    JsonObject result = new JsonObject();
                    result.addProperty("status", "FINISHED");
                    result.addProperty("result", currentSkill.getResult());
                    result.addProperty("action", currentActionName);

                    if (currentSkill.getFeedback() != null) {
                        result.add("details", currentSkill.getFeedback());
                    } else {
                        // Default feedback if none provided
                        result.addProperty("details", "Task completed");
                    }

                    server.broadcast(gson.toJson(result));
                }

                currentSkill = null;
                currentActionName = "idle";
            }
        } else {
            // Passive Idle Behavior
            handleIdle(client);
        }
    }

    private static int idleTimer = 0;
    private static float lastYaw = 0;
    private static float lastPitch = 0;

    // Human Idle Fields
    private static float centerYaw = 0; // The "forward" direction we settled on
    private static long lastIdleActionTime = 0;
    private static int nextIdleActionDelay = 0;
    private static float idleTargetYaw = 0;
    private static float idleTargetPitch = 0;
    private static final java.util.Random random = new java.util.Random();

    private static void handleIdle(MinecraftClient client) {
        float currentYaw = client.player.getYaw();
        float currentPitch = client.player.getPitch();

        // 1. Detect User Input (Reset if significant change > 3 deg)
        // If the user takes control, we back off immediately.
        float delta = Math.abs(currentYaw - lastYaw) + Math.abs(currentPitch - lastPitch);

        // Wrap degrees logic not strictly needed for this delta check if we assume
        // simple movement
        // But if we cross 360 it might be huge.
        // Let's rely on simple diff for now, user input is usually continuous.

        if (delta > 5.0f && idleTimer > 5) {
            // Logic: If WE moved the head last tick, delta is small (1-2 deg).
            // If USER whipped the mouse, delta is large.
            // Reset.
            idleTimer = 0;
            centerYaw = currentYaw;
            lastYaw = currentYaw;
            lastPitch = currentPitch;
            return;
        }

        idleTimer++;

        // 2. Grace Period & Setup
        if (idleTimer < 60) { // 3 seconds wait
            centerYaw = currentYaw; // Tracking where to base our idle look
            idleTargetYaw = currentYaw;
            idleTargetPitch = currentPitch;
            lastYaw = currentYaw;
            lastPitch = currentPitch;
            return;
        }

        // 3. Pick New Random Glance Target
        long now = System.currentTimeMillis();
        if (now - lastIdleActionTime > nextIdleActionDelay) {
            lastIdleActionTime = now;
            // Shorter glances: 2s to 5s
            nextIdleActionDelay = 2000 + random.nextInt(3000);

            // Pick a point relative to our "body" center
            // +/- 60 degrees yaw, +/- 20 degrees pitch
            float relativeYaw = (random.nextFloat() - 0.5f) * 100.0f;
            float relativePitch = (random.nextFloat() - 0.5f) * 30.0f;

            idleTargetYaw = centerYaw + relativeYaw;
            idleTargetPitch = relativePitch; // Pitch is absolute (0 is horizon)

            // 20% chance to recenter
            if (random.nextFloat() < 0.2f) {
                idleTargetYaw = centerYaw;
                idleTargetPitch = 0;
            }
        }

        // 4. Smoothly Rotate (Human-like speed: slower than action, faster than drift)
        // Use RotationUtils
        float newYaw = com.example.beacraft.utils.RotationUtils.smoothAngle(currentYaw, idleTargetYaw, 1.5f);
        float newPitch = com.example.beacraft.utils.RotationUtils.smoothAngle(currentPitch, idleTargetPitch, 1.0f);

        // 5. Add Micro-Breathing Noise
        // Sine wave based on time
        float timeVar = (float) (now % 100000) / 1000.0f; // Seconds
        newPitch += Math.sin(timeVar * 1.5f) * 0.15f; // Vertical breathing
        newYaw += Math.cos(timeVar * 0.8f) * 0.1f; // Slight sway

        client.player.setYaw(newYaw);
        client.player.setPitch(newPitch);

        lastYaw = newYaw;
        lastPitch = newPitch;
    }
}
