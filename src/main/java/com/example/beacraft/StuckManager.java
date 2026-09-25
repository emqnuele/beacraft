package com.example.beacraft;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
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
    private static Vec3 lastCheckPos = null;
    private static int stagnationTimer = 0;

    // State - Oscillation
    private static float lastYaw = 0;
    private static int oscillationCounter = 0;
    private static int oscillationWindowTimer = 0;

    public static void reset(Minecraft client) {
        resetState(client);
    }

    public static void tick(Minecraft client) {
        if (client.player == null)
            return;

        String currentAction = ActionManager.getCurrentPhase();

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
        return action.equals("move_to") || action.equals("find_block");
    }

    private static void resetState(Minecraft client) {
        if (client.player != null) {
            lastCheckPos = client.player.position();
            lastYaw = client.player.getYRot();
        }
        stagnationTimer = 0;
        oscillationCounter = 0;
        oscillationWindowTimer = 0;
    }

    private static void checkPositionStagnation(Minecraft client, String currentAction) {
        // Exemption: If mining, we are naturally still.
        if (client.gameMode != null && client.gameMode.isDestroying()) {
            stagnationTimer = 0;
            lastCheckPos = client.player.position();
            return;
        }

        stagnationTimer++;

        if (stagnationTimer >= STUCK_CHECK_INTERVAL) {
            Vec3 currentPos = client.player.position();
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

    private static void checkVisualOscillation(Minecraft client, String currentAction) {
        float currentYaw = client.player.getYRot();
        // 359 to 1 is a two-degree turn, not a swing of 358
        float deltaYaw = Math.abs(net.minecraft.util.Mth.wrapDegrees(currentYaw - lastYaw));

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

    private static String describe(String reason) {
        return reason.equals("POSITION_STAGNATION") ? "no progress for 10 s" : "the head kept swinging back and forth";
    }

    private static void triggerInterrupt(String reason, Minecraft client, String actionName) {
        Vec3 pos = client.player.position();
        String where = com.example.beacraft.utils.Fmt.pos((int) Math.floor(pos.x), (int) Math.floor(pos.y),
                (int) Math.floor(pos.z));
        // once per walk, a few steps aside and a fresh plan before the walk is given up
        if (ActionManager.getCurrentSkill() instanceof com.example.beacraft.skills.MoveSkill move && move.nudge(client)) {
            LOGGER.info("StuckManager: nudging the walk at " + where + " (" + reason + ")");
            ActionManager.reportReflex("unstuck", "stepped aside at " + where + " after " + describe(reason)
                    + ", and planned the walk again", null);
            resetState(client);
            return;
        }
        String interrupted = ActionManager.interrupt("stuck: " + reason + " at " + where);
        ActionManager.reportReflex("unstuck", actionName + " stopped: " + describe(reason) + " at " + where,
                interrupted);
    }
}
