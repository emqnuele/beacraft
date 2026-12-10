package com.example.beacraft;

import com.example.beacraft.skills.*;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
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
            "goto_player", "follow_player", "give_item", "pickup_items", "build", "scan", "view_container",
            "move_away", "go_to_surface")));

    /**
     * Actions that only read, speak or turn the head. They run next to whatever
     * the body is doing and never stop it: her own chat line used to end the walk
     * she was on.
     */
    private static final Set<String> CONCURRENT_ACTIONS = Collections.unmodifiableSet(new LinkedHashSet<>(List.of(
            "chat", "check_death_log", "request_screenshot", "look_at", "scan")));

    public static Set<String> knownActions() {
        return KNOWN_ACTIONS;
    }

    public static Set<String> concurrentActions() {
        return CONCURRENT_ACTIONS;
    }

    // who has the body, and the answers that follow; the rules live there, the wiring here
    private static final ActionRunner RUNNER = new ActionRunner(ActionManager::broadcast, Minecraft::getInstance,
            DeathManager::whyNoRequests);

    public static Skill getCurrentSkill() {
        return RUNNER.skill();
    }

    public static String getCurrentActionName() {
        return RUNNER.action();
    }

    /** What the body is doing this moment: the running phase of a compound skill, else the action. */
    public static String getCurrentPhase() {
        return RUNNER.phase();
    }

    public static void updatePhase(String phase) {
        RUNNER.updatePhase(phase);
    }

    public static String getCurrentRequestId() {
        return RUNNER.requestId();
    }

    public static boolean isBusy() {
        return RUNNER.busy();
    }

    /** Is the body doing something the agent asked for (not a reflex, not idle)? */
    public static boolean isOnRequest() {
        return RUNNER.onRequest();
    }

    /** A reflex holds the body that nothing but death may take from it (landing a fall). */
    public static boolean isHeldCritically() {
        return RUNNER.holdsCritically();
    }

    /**
     * The body acting on its own: eating, defending itself.
     *
     * <p>Whatever request was running is interrupted and told why; the reflex
     * itself is announced as an event, never as an answer to anything.
     *
     * @param why the reason the interrupted request is given
     * @param what the sentence the agent reads about the reflex
     * @return false when a critical reflex already has the body
     */
    public static boolean startReflex(String reflex, Skill skill, JsonObject params, String why, String what) {
        return RUNNER.startReflex(reflex, skill, params, why, what, false);
    }

    /** A reflex that must not be cut short by a request: a request meanwhile is told the body is busy. */
    public static boolean startCriticalReflex(String reflex, Skill skill, JsonObject params, String why,
            String what) {
        return RUNNER.startReflex(reflex, skill, params, why, what, true);
    }

    /** A reflex that acts in one go (no skill of its own): one event, already over. */
    public static void reportReflex(String reflex, String what, String interruptedId) {
        RUNNER.reportReflex(reflex, what, interruptedId);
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
                String stopped = RUNNER.stopByRequest();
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

            RUNNER.request(action, requestId, newSkill, params);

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
        RUNNER.side(action, requestId, skill, params);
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
        RUNNER.answer(action, requestId, result, message, details);
    }

    /**
     * Take the body off whatever it is doing, and tell whoever asked for it why.
     *
     * @return the request id that was interrupted, or null when none was
     */
    public static String interrupt(String reason) {
        return RUNNER.interrupt(reason);
    }

    /**
     * {@link #interrupt} plus every glance and word still in flight: for the
     * moments that need the whole body (death, a stop, a lost connection).
     *
     * @return the name of the main action that was stopped, or null
     */
    public static String interruptAll(String reason) {
        return RUNNER.interruptAll(reason);
    }

    // Called every client tick (Main Thread)
    public static void tick(Minecraft client) {
        if (client.player == null)
            return;

        if (RUNNER.busy()) {
            idleTimer = 0; // Reset timer on activity
            centerYaw = client.player.getYRot(); // Reset idle center
        }
        RUNNER.tick();

        if (RUNNER.idle()) {
            // Passive Idle Behavior
            handleIdle(client);
        }
        // a reflex (a fight, a fall) and a skill mid-aim need the head exactly where they put it
        Skill skill = RUNNER.skill();
        boolean still = RUNNER.reflex() != null || skill != null && holdsHead(skill);
        com.example.beacraft.utils.Gaze.applySway(client, BeaCraftConfig.current().aimSway(), !still);
    }

    private static boolean holdsHead(Skill skill) {
        try {
            return skill.holdsHead();
        } catch (RuntimeException e) {
            return true;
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

    // how near somebody is to be worth looking at, and how often her eyes go to them rather than around
    private static final double PEOPLE_RANGE = 10.0;
    private static final float LOOK_AT_PEOPLE = 0.7f;
    private static boolean gazeAt = false;

    /** The eyes of the nearest player she can see from here, or null. */
    private static Vec3 nearestFace(Minecraft client) {
        net.minecraft.world.entity.player.Player nearest = null;
        double best = PEOPLE_RANGE;
        for (var other : client.level.players()) {
            double distance = other.distanceTo(client.player);
            if (other != client.player && !other.isSpectator() && distance <= best
                    && client.player.hasLineOfSight(other)) {
                nearest = other;
                best = distance;
            }
        }
        return nearest == null ? null : nearest.getEyePosition();
    }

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
            Vec3 face = random.nextFloat() < LOOK_AT_PEOPLE ? nearestFace(client) : null;
            gazeAt = face != null;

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

        // somebody near keeps moving: the eyes stay on them, not on where they were
        Vec3 face = gazeAt ? nearestFace(client) : null;
        if (face != null) {
            com.example.beacraft.utils.Gaze.turnTo(client, face);
            lastYaw = client.player.getYRot();
            lastPitch = client.player.getXRot();
            return;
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
