package com.example.beacraft;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

public class DeathManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-death");

    private enum State {
        ALIVE,
        DEAD_WAITING,
        RESPAWNING
    }

    // the death screen stays up this long: long enough to be seen on stream
    private static final int CINEMATIC_TICKS = 80;
    // a respawn the server has not answered in this long is asked for again
    private static final int RESPAWN_RETRY_TICKS = 100;

    private static State currentState = State.ALIVE;
    private static int timer = 0;
    private static int respawnTries = 0;

    // Black AABB (Snapshot)
    private static Vec3 lastDeathPos = null;
    private static String lastDimension = "";
    private static String lastKiller = "Unknown";
    // the damage type that killed her (minecraft:fall) and what the death screen said
    private static String lastCauseId = null;
    private static String lastMessage = null;
    private static List<String> lastLostItems = new ArrayList<>();
    private static long lastDeathTime = 0;

    public static void reset() {
        currentState = State.ALIVE;
        timer = 0;
        respawnTries = 0;
    }

    /** Why the body takes no request right now, or null: a dead body cannot walk anywhere. */
    public static String whyNoRequests() {
        Minecraft client = Minecraft.getInstance();
        boolean dying = client != null && client.player != null && client.player.isDeadOrDying();
        if (currentState == State.ALIVE && !dying) {
            return null;
        }
        return "you are dead and respawning; ask again once you are back";
    }

    public static void tick(Minecraft client) {
        if (client.player == null || client.level == null)
            return;

        switch (currentState) {
            case ALIVE:
                if (client.player.isDeadOrDying() || client.player.getHealth() <= 0) {
                    LOGGER.info("Death Detected! Initializing Black AABB Snapshot...");
                    snapshot(client);

                    String interrupted = ActionManager.getCurrentRequestId();
                    ActionManager.interruptAll("death");
                    ActionManager.broadcast(Protocol.reflex("respawn", "started",
                            "died to " + lastKiller + " at " + where(lastDeathPos) + "; respawning", interrupted));
                    currentState = State.DEAD_WAITING;
                    timer = CINEMATIC_TICKS;
                }
                break;

            case DEAD_WAITING:
                if (timer > 0) {
                    timer--;
                } else {
                    LOGGER.info("Cinematic wait over. Requesting Respawn...");
                    client.player.respawn();
                    respawnTries = 1;
                    currentState = State.RESPAWNING;
                    timer = RESPAWN_RETRY_TICKS;
                }
                break;

            case RESPAWNING:
                if (client.player.isAlive() && client.player.getHealth() > 0) {
                    LOGGER.info("Respawn confirmed. Sending Death Report.");
                    broadcastDeathEvent(client);
                    ActionManager.reportReflex("respawn",
                            "respawned at " + where(client.player.position()), null);
                    currentState = State.ALIVE;
                    respawnTries = 0;
                } else if (--timer <= 0) {
                    // a respawn packet the server dropped (lag, a reconnect) would leave her dead for good
                    respawnTries++;
                    LOGGER.warn("Still dead " + (RESPAWN_RETRY_TICKS / 20) + " s after asking to respawn; asking again ("
                            + respawnTries + ")");
                    client.player.respawn();
                    timer = RESPAWN_RETRY_TICKS;
                }
                break;
        }
    }

    private static void snapshot(Minecraft client) {
        // 1. Position
        lastDeathPos = client.player.position();
        String dimKey = client.level.dimension().identifier().toString();
        lastDimension = dimKey;

        // 2. Killer: what the game says killed her, never who stood nearest
        lastCauseId = null;
        lastMessage = null;
        DamageSource source = client.player.getLastDamageSource();
        if (source != null) {
            lastCauseId = SelfPreservationManager.typeId(source);
            lastMessage = SelfPreservationManager.deathMessage(source, client);
            Entity by = source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
            lastKiller = by != null ? by.getName().getString()
                    : lastCauseId.substring(lastCauseId.indexOf(':') + 1).replace('_', ' ');
        } else {
            lastKiller = "Unknown";
        }

        lastDeathTime = System.currentTimeMillis() / 1000L;

        // 3. Inventory (Snapshot everything before it's gone - effectively it's gone on
        // death packet usually)
        // But client.player.inventory might still have items in the tick of death?
        // Actually when isDead is true, inventory might be cleared by server sync.
        // Ideally we should catch it the TICK BEFORE or just assume we capture what we
        // can.
        // If it's empty, so be it.

        lastLostItems.clear();
        for (int i = 0; i < client.player.getInventory().getContainerSize(); i++) {
            ItemStack stack = client.player.getInventory().getItem(i);
            if (!stack.isEmpty()) {
                lastLostItems.add(stack.getHoverName().getString() + " x" + stack.getCount());
            }
        }
    }

    private static void broadcastDeathEvent(Minecraft client) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "death_event");
        // a status too: the packet carried a full account of the death — cause,
        // coordinates, what she lost — and none of it reached her because the
        // python side only dispatched on `status`
        json.addProperty("status", "DIED");
        json.addProperty("timestamp", lastDeathTime);

        JsonObject details = new JsonObject();
        details.addProperty("cause", lastKiller);
        if (lastCauseId != null) {
            details.addProperty("cause_id", lastCauseId);
        }
        if (lastMessage != null) {
            details.addProperty("message", lastMessage);
        }

        JsonObject pos = new JsonObject();
        if (lastDeathPos != null) {
            pos.addProperty("x", lastDeathPos.x);
            pos.addProperty("y", lastDeathPos.y);
            pos.addProperty("z", lastDeathPos.z);
        }
        details.add("death_pos", pos);
        details.addProperty("dimension", lastDimension);

        JsonArray items = new JsonArray();
        for (String itemStr : lastLostItems) {
            items.add(itemStr);
        }
        details.add("lost_items", items);

        json.add("details", details);

        JsonObject status = new JsonObject();
        status.addProperty("location", "respawn_point"); // We assume typical respawn
        JsonObject curPos = new JsonObject();
        curPos.addProperty("x", client.player.getX());
        curPos.addProperty("y", client.player.getY());
        curPos.addProperty("z", client.player.getZ());
        status.add("pos", curPos);
        status.addProperty("inventory", "empty"); // Usually empty after death

        json.add("current_status", status);

        ActionManager.broadcast(json.toString());
    }

    /** The last death as a sentence: where, to what, how long ago. */
    public static String describeLastDeath() {
        if (lastDeathPos == null) {
            return "you have not died since the game started";
        }
        long ago = Math.max(0, System.currentTimeMillis() / 1000L - lastDeathTime);
        String when = ago < 60 ? ago + " s ago" : (ago / 60) + " min ago";
        return "you died at " + where(lastDeathPos) + " in " + lastDimension + " to " + lastKiller + ", " + when;
    }

    /** The same, as data; null when there has been no death. */
    public static JsonObject lastDeathDetails() {
        if (lastDeathPos == null) {
            return null;
        }
        JsonObject json = new JsonObject();
        json.addProperty("timestamp", lastDeathTime);
        json.addProperty("killer", lastKiller);
        if (lastCauseId != null) {
            json.addProperty("cause_id", lastCauseId);
        }
        if (lastMessage != null) {
            json.addProperty("message", lastMessage);
        }
        json.addProperty("dimension", lastDimension);

        JsonObject pos = new JsonObject();
        pos.addProperty("x", lastDeathPos.x);
        pos.addProperty("y", lastDeathPos.y);
        pos.addProperty("z", lastDeathPos.z);
        json.add("coordinates", pos);
        return json;
    }

    private static String where(Vec3 p) {
        return com.example.beacraft.utils.Fmt.pos((int) Math.floor(p.x), (int) Math.floor(p.y), (int) Math.floor(p.z));
    }
}
