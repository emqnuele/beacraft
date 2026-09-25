package com.example.beacraft;

import com.example.beacraft.skills.*;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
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
            "goto_player", "follow_player", "give_item", "pickup_items", "build", "scan", "view_container",
            "move_away", "go_to_surface")));

    /**
     * Actions that only read, speak or turn the head. They run next to whatever
     * the body is doing and never stop it: her own chat line used to end the walk
     * she was on.
     */
    private static final Set<String> CONCURRENT_ACTIONS = Collections.unmodifiableSet(new LinkedHashSet<>(List.of(
            "chat", "check_death_log", "request_screenshot", "look_at", "scan")));

    // a glance while the body is busy: long enough to be seen, short enough not to steer the walk
    private static final int SIDE_BUDGET_TICKS = 20;

    public static Set<String> knownActions() {
        return KNOWN_ACTIONS;
    }

    public static Set<String> concurrentActions() {
        return CONCURRENT_ACTIONS;
    }

    private static Skill currentSkill = null;
    private static String currentActionName = "idle";
    // the agent's request id, echoed on every answer; null while a reflex has the body
    private static String currentRequestId = null;
    // which reflex owns the body, when no request does
    private static String currentReflex = null;
    // what a compound skill is doing right now (find_block walking, then mining);
    // the stuck watchdog reads this, the answer keeps the action's own name
    private static String currentPhase = null;
    // ticks the current skill has run, for the watchdog
    private static int ticksRunning = 0;

    private static final class SideTask {
        final String action;
        final String id;
        final Skill skill;
        int ticks = 0;

        SideTask(String action, String id, Skill skill) {
            this.action = action;
            this.id = id;
            this.skill = skill;
        }
    }

    private static final List<SideTask> sideTasks = new ArrayList<>();

    public static Skill getCurrentSkill() {
        return currentSkill;
    }

    public static String getCurrentActionName() {
        return currentActionName != null ? currentActionName : "idle";
    }

    /** What the body is doing this moment: the running phase of a compound skill, else the action. */
    public static String getCurrentPhase() {
        return currentPhase != null ? currentPhase : getCurrentActionName();
    }

    public static void updatePhase(String phase) {
        currentPhase = phase;
    }

    public static String getCurrentRequestId() {
        return currentRequestId;
    }

    public static boolean isBusy() {
        return currentSkill != null;
    }

    /** Is the body doing something the agent asked for (not a reflex, not idle)? */
    public static boolean isOnRequest() {
        return currentSkill != null && currentRequestId != null;
    }

    /**
     * The body acting on its own: eating, defending itself.
     *
     * <p>Whatever request was running is interrupted and told why; the reflex
     * itself is announced as an event, never as an answer to anything.
     *
     * @param why the reason the interrupted request is given
     * @param what the sentence the agent reads about the reflex
     */
    public static void startReflex(String reflex, Skill skill, JsonObject params, String why, String what) {
        String interruptedId = currentRequestId;
        interruptAll(why);
        LOGGER.info("Reflex " + reflex + ": " + what);
        currentSkill = skill;
        currentActionName = "reflex_" + reflex;
        currentRequestId = null;
        currentReflex = reflex;
        currentPhase = null;
        ticksRunning = 0;
        broadcast(Protocol.reflex(reflex, "started", what, interruptedId));
        skill.start(params, Minecraft.getInstance());
    }

    /** A reflex that acts in one go (no skill of its own): one event, already over. */
    public static void reportReflex(String reflex, String what, String interruptedId) {
        broadcast(Protocol.reflex(reflex, "finished", what, interruptedId));
    }

    public static void handleCommand(String message) {
        String action = "unknown";
        String requestId = null;
        try {
            if (server == null || !server.hasActiveConnections()) {
                LOGGER.warn("Ignoring command because automation is disabled (no active WebSocket connection).");
                return;
            }

            JsonObject json = gson.fromJson(message, JsonObject.class);
            if (!json.has("action"))
                return;

            action = json.get("action").getAsString();
            requestId = json.has("id") && !json.get("id").isJsonNull() ? json.get("id").getAsString() : null;
            JsonObject params = json.has("parameters") ? json.getAsJsonObject("parameters") : new JsonObject();

            // checked before stopping anything: an action this build does not
            // have must not also kill the skill that was running
            if (!KNOWN_ACTIONS.contains(action)) {
                LOGGER.warn("Unknown action: " + action);
                answer(action, requestId, "FAILURE_UNKNOWN_ACTION",
                        "this build of the mod does not know '" + action + "': it is older than the agent driving it");
                return;
            }

            LOGGER.info("Executing action: " + action + (requestId != null ? " [" + requestId + "]" : ""));

            if (CONCURRENT_ACTIONS.contains(action)) {
                runConcurrent(action, requestId, params);
                return;
            }

            if (action.equals("stop_moving")) {
                String stopped = interruptAll("stopped by request");
                answer(action, requestId, "SUCCESS", stopped == null ? "nothing was running" : "stopped " + stopped);
                return;
            }

            Skill newSkill = create(action, params);
            if (newSkill == null) {
                // declared in KNOWN_ACTIONS but not wired here: a bug in this file
                LOGGER.error("Action '" + action + "' is declared but not implemented.");
                answer(action, requestId, "FAILURE_NOT_IMPLEMENTED", "declared but not wired to a skill");
                return;
            }

            interrupt("replaced by " + action);
            currentSkill = newSkill;
            currentActionName = action;
            currentRequestId = requestId;
            currentReflex = null;
            currentPhase = null;
            ticksRunning = 0;
            currentSkill.start(params, Minecraft.getInstance());

        } catch (Exception e) {
            LOGGER.error("Failed to run command: " + message, e);
            answer(action, requestId, "FAILURE_EXCEPTION", "the mod failed to run " + action + ": " + e);
        }
    }

    private static Skill create(String action, JsonObject params) {
        switch (action) {
            case "move_to":
                return new MoveSkill();
            case "move_away":
                return new MoveAwaySkill();
            case "go_to_surface":
                return new GoToSurfaceSkill();
            case "mine_block":
                return new MineSkill();
            case "place_block":
                return new PlaceSkill();
            case "select_slot":
                return new InventorySkill();
            case "find_block":
                return new FindSkill();
            case "pillar_up":
                return new PillarSkill();
            case "mine_down":
                return new MineDownSkill();
            case "bridge":
                return new BridgeSkill();
            case "craft_item":
                return new CraftingSkill();
            case "use_block":
                return new InteractBlockSkill();
            case "smelt_item":
                return new SmeltSkill();
            case "store_item":
                params.addProperty("mode", "store"); // Inject mode
                return new ContainerSkill();
            case "retrieve_item":
                params.addProperty("mode", "retrieve"); // Inject mode
                return new ContainerSkill();
            case "view_container":
                // it walks and opens a screen, and a screen releases every held key: not a side task
                params.addProperty("mode", "view");
                return new ContainerSkill();
            case "equip_item":
                return new EquipSkill();
            case "discard_item":
                return new DiscardSkill();
            case "eat_food":
                return new EatSkill();
            case "attack_entity":
                return new AttackSkill();

            // --- playing WITH people, not just near them ---
            case "goto_player":
                params.addProperty("once", true);
                return new FollowSkill();
            case "follow_player":
                params.addProperty("once", false);
                return new FollowSkill();
            case "give_item":
                return new GiveSkill();
            case "pickup_items":
                return new PickupSkill();
            case "build":
                return new BuildSkill();
            case "stop_moving":
                // answered before any skill is made: it stops, it does not start
                return null;
            default:
                return null;
        }
    }

    /** Actions that run beside the body's current one and answer on their own. */
    private static void runConcurrent(String action, String requestId, JsonObject params) {
        Minecraft client = Minecraft.getInstance();
        switch (action) {
            case "chat":
                side(action, requestId, new ChatSkill(), params);
                break;
            case "look_at":
                side(action, requestId, new LookSkill(), params);
                break;
            case "scan":
                side(action, requestId, new ScanSkill(), params);
                break;
            case "check_death_log":
                answer(action, requestId, "SUCCESS", DeathManager.describeLastDeath(), DeathManager.lastDeathDetails());
                break;
            case "request_screenshot":
                com.example.beacraft.utils.ScreenshotUtils.capture(client, data -> {
                    if (data == null) {
                        answer(action, requestId, "FAILURE_NO_FRAME", "there was no frame to capture");
                        return;
                    }
                    JsonObject details = new JsonObject();
                    details.addProperty("data", data);
                    answer(action, requestId, "SUCCESS", "screenshot taken", details);
                });
                break;
            default:
                answer(action, requestId, "FAILURE_NOT_IMPLEMENTED", "declared concurrent but not wired");
        }
    }

    private static void side(String action, String requestId, Skill skill, JsonObject params) {
        skill.start(params, Minecraft.getInstance());
        if (skill.isFinished()) {
            finishSide(new SideTask(action, requestId, skill));
            return;
        }
        sideTasks.add(new SideTask(action, requestId, skill));
    }

    private static void finishSide(SideTask task) {
        Skill s = task.skill;
        s.stop(Minecraft.getInstance());
        broadcast(Protocol.finished(task.action, task.id, s.getResult(), s.message(), s.log(),
                s.getFeedback(), null));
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

    public static void broadcast(JsonObject json) {
        broadcast(Protocol.wire(json));
    }

    private static void answer(String action, String requestId, String result, String message) {
        answer(action, requestId, result, message, null);
    }

    private static void answer(String action, String requestId, String result, String message, JsonObject details) {
        broadcast(Protocol.finished(action, requestId, result, message, List.of(), details, null));
    }

    /**
     * Take the body off whatever it is doing, and tell whoever asked for it why.
     *
     * @return the request id that was interrupted, or null when none was
     */
    public static String interrupt(String reason) {
        if (currentSkill == null) {
            return null;
        }
        Skill skill = currentSkill;
        String action = currentActionName;
        String requestId = currentRequestId;
        String reflex = currentReflex;
        currentSkill = null;
        currentActionName = "idle";
        currentRequestId = null;
        currentReflex = null;
        currentPhase = null;

        skill.stop(Minecraft.getInstance());
        if (requestId != null) {
            // an agent request is always told it ended, and why: silence here is a
            // caller that waits out its whole timeout, or gets someone else's answer
            broadcast(Protocol.finished(action, requestId, "INTERRUPTED",
                    "interrupted (" + reason + ")", skill.log(), skill.getFeedback(), reason));
        } else if (reflex != null) {
            broadcast(Protocol.reflex(reflex, "finished", reflex + " cut short: " + reason, null));
        }
        return requestId;
    }

    /**
     * {@link #interrupt} plus every glance and word still in flight: for the
     * moments that need the whole body (death, a clutch, a fight, a stop).
     *
     * @return the name of the main action that was stopped, or null
     */
    public static String interruptAll(String reason) {
        String stopped = currentSkill != null ? currentActionName : null;
        interrupt(reason);
        for (SideTask task : new ArrayList<>(sideTasks)) {
            task.skill.stop(Minecraft.getInstance());
            broadcast(Protocol.finished(task.action, task.id, "INTERRUPTED",
                    "interrupted (" + reason + ")", task.skill.log(), task.skill.getFeedback(), reason));
        }
        sideTasks.clear();
        return stopped;
    }

    // Called every client tick (Main Thread)
    public static void tick(Minecraft client) {
        if (client.player == null)
            return;

        if (currentSkill != null) {
            idleTimer = 0; // Reset timer on activity
            centerYaw = client.player.getYRot(); // Reset idle center

            Skill skill = currentSkill;
            skill.tick(client);
            if (skill == currentSkill && !skill.isFinished() && overBudget()) {
                expire(client);
            }
            // the tick itself may have handed the body to someone else
            if (skill == currentSkill && skill.isFinished()) {
                LOGGER.info("Skill " + skill.getClass().getSimpleName() + " finished. Result: " + skill.getResult());
                String action = currentActionName;
                String requestId = currentRequestId;
                String reflex = currentReflex;
                currentSkill = null;
                currentActionName = "idle";
                currentRequestId = null;
                currentReflex = null;
                currentPhase = null;
                skill.stop(client);

                if (requestId != null) {
                    broadcast(Protocol.finished(action, requestId, skill.getResult(), skill.message(),
                            skill.log(), skill.getFeedback(), null));
                } else if (reflex != null) {
                    String how = skill.message();
                    broadcast(Protocol.reflex(reflex, "finished",
                            (how.isBlank() ? reflex : how) + " (" + skill.getResult() + ")", null));
                }
            }
        }

        tickSide(client);

        if (currentSkill == null && sideTasks.isEmpty()) {
            // Passive Idle Behavior
            handleIdle(client);
        }
    }

    private static boolean overBudget() {
        int budget = com.example.beacraft.utils.Budgets.ticks(
                currentReflex != null ? "reflex_" + currentReflex : currentActionName);
        return budget > 0 && ++ticksRunning > budget;
    }

    /**
     * The action ran past its budget: stop it and say what it was doing. The
     * agent's own wait is longer, so this answer always reaches it.
     */
    private static void expire(Minecraft client) {
        Skill skill = currentSkill;
        String action = currentActionName;
        String requestId = currentRequestId;
        String reflex = currentReflex;
        int seconds = com.example.beacraft.utils.Budgets.seconds(reflex != null ? "reflex_" + reflex : action);
        currentSkill = null;
        currentActionName = "idle";
        currentRequestId = null;
        currentReflex = null;
        currentPhase = null;
        skill.stop(client);
        String progress = skill.describeProgress();
        String doing = progress.isBlank() ? skill.message() : progress;
        String why = "gave up after " + seconds + " s" + (doing.isBlank() ? "" : ": " + doing);
        LOGGER.warn(action + " " + why);
        if (requestId != null) {
            broadcast(Protocol.finished(action, requestId, "FAILURE_TIMEOUT", why, skill.log(), skill.getFeedback(),
                    null));
        } else if (reflex != null) {
            broadcast(Protocol.reflex(reflex, "finished", reflex + " " + why, null));
        }
    }

    private static void tickSide(Minecraft client) {
        Iterator<SideTask> it = sideTasks.iterator();
        while (it.hasNext()) {
            SideTask task = it.next();
            task.skill.tick(client);
            task.ticks++;
            // only a glance is cut short: it turns the head, and the head steers the walk
            boolean glance = task.action.equals("look_at");
            if (task.skill.isFinished() || (glance && currentSkill != null && task.ticks >= SIDE_BUDGET_TICKS)) {
                it.remove();
                finishSide(task);
            }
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

    private static void handleIdle(Minecraft client) {
        float currentYaw = client.player.getYRot();
        float currentPitch = client.player.getXRot();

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

        client.player.setYRot(newYaw);
        client.player.setXRot(newPitch);

        lastYaw = newYaw;
        lastPitch = newPitch;
    }
}
