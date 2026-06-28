package com.example.beacraft;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class StuckManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-stuck");

    // Config
    private static final double STUCK_THRESHOLD_BLOCKS = 0.5;
    private static final int STUCK_CHECK_INTERVAL = 200; // 10 seconds (20 TPS * 10)
    private static final float YAW_OSCILLATION_THRESHOLD = 45.0f;
    private static final int OSCILLATION_LIMIT = 4;
    private static final int OSCILLATION_WINDOW = 20; // 1 second

    // State - Stagnation
    private static Vec3d lastCheckPos = null;
    private static int stagnationTimer = 0;

    // State - Oscillation
    private static float lastYaw = 0;
    private static int oscillationCounter = 0;
    private static int oscillationWindowTimer = 0;

    public static void reset(MinecraftClient client) {
        resetState(client);
    }

    public static void tick(MinecraftClient client) {
        if (client.player == null)
            return;

        String currentAction = ActionManager.getCurrentActionName();

        // 1. Rules of Engagement
        if (!shouldMonitor(currentAction)) {
            // Sleep Mode
            resetState(client);
            return;
        }

        // 2. Heuristics
        checkPositionStagnation(client, currentAction);
        checkVisualOscillation(client, currentAction);
    }

    private static boolean shouldMonitor(String action) {
        // Active only for movement-heavy tasks
        return action.equals("move_to") ||
                action.equals("find_block") ||
                action.startsWith("programmatic_MoveSkill") ||
                action.startsWith("programmatic_FindSkill");
    }

    private static void resetState(MinecraftClient client) {
        if (client.player != null) {
            lastCheckPos = client.player.getPos();
            lastYaw = client.player.getYaw();
        }
        stagnationTimer = 0;
        oscillationCounter = 0;
        oscillationWindowTimer = 0;
    }

    private static void checkPositionStagnation(MinecraftClient client, String currentAction) {
        // Exemption: If mining, we are naturally still.
        if (client.interactionManager != null && client.interactionManager.isBreakingBlock()) {
            stagnationTimer = 0;
            lastCheckPos = client.player.getPos();
            return;
        }

        stagnationTimer++;

        if (stagnationTimer >= STUCK_CHECK_INTERVAL) {
            Vec3d currentPos = client.player.getPos();
            if (lastCheckPos == null)
                lastCheckPos = currentPos;

            double dist = currentPos.distanceTo(lastCheckPos);

            if (dist < STUCK_THRESHOLD_BLOCKS) {
                LOGGER.warn("StuckManager: POSITION_STAGNATION detected. Moved " + dist + " in 10s.");
                triggerInterrupt("POSITION_STAGNATION", client, currentAction);
            }

            // Reset cycle
            lastCheckPos = currentPos;
            stagnationTimer = 0;
        }
    }

    private static void checkVisualOscillation(MinecraftClient client, String currentAction) {
        float currentYaw = client.player.getYaw();
        float deltaYaw = Math.abs(currentYaw - lastYaw);

        if (deltaYaw > YAW_OSCILLATION_THRESHOLD) {
            oscillationCounter++;
        }

        oscillationWindowTimer++;
        if (oscillationWindowTimer >= OSCILLATION_WINDOW) {
            // Evaluate
            if (oscillationCounter > OSCILLATION_LIMIT) {
                LOGGER.warn("StuckManager: VISUAL_OSCILLATION detected. " + oscillationCounter + " jumps in 1s.");
                triggerInterrupt("VISUAL_OSCILLATION", client, currentAction);
            }

            // Reset window
            oscillationCounter = 0;
            oscillationWindowTimer = 0;
        }

        lastYaw = currentYaw;
    }

    private static void triggerInterrupt(String reason, MinecraftClient client, String actionName) {
        // 1. Stop Everything (Silently)
        ActionManager.stop(true);

        // 2. Construct JSON
        JsonObject alert = new JsonObject();
        alert.addProperty("status", "INTERRUPTED");

        JsonObject event = new JsonObject();
        event.addProperty("type", "stuck");
        event.addProperty("reason", reason);

        Vec3d pos = client.player.getPos();
        JsonObject coordinates = new JsonObject();
        coordinates.addProperty("x", pos.x);
        coordinates.addProperty("y", pos.y);
        coordinates.addProperty("z", pos.z);

        event.add("coordinates", coordinates);
        event.addProperty("last_action", actionName);

        alert.add("event", event);

        ActionManager.broadcast(alert.toString());
    }
}
