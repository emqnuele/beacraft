package com.example.beacraft;

import com.example.beacraft.skills.AttackSkill;
import com.example.beacraft.skills.Skill;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.Box;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedList;
import java.util.List;
import java.util.Queue;

public class SelfPreservationManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-self-preservation");

    // Queue to hold attackers in order of appearance
    private static final Queue<Integer> threatQueue = new LinkedList<>();

    // State for change detection
    private static int lastHurtTime = 0;
    private static float lastHealth = 20.0f;

    public static void reset(MinecraftClient client) {
        threatQueue.clear();
        if (client != null && client.player != null) {
            lastHurtTime = client.player.hurtTime;
            lastHealth = client.player.getHealth();
        } else {
            lastHurtTime = 0;
            lastHealth = 20.0f;
        }
    }

    public static void tick(MinecraftClient client) {
        if (client.player == null || client.world == null) {
            return;
        }

        // 1. Damage Detection & Threat Queuing
        detectDamageAndIdentifyThreat(client);

        // 2. Queue Processing
        processThreatQueue(client);

        // Update State
        lastHurtTime = client.player.hurtTime;
        lastHealth = client.player.getHealth();
    }

    private static void detectDamageAndIdentifyThreat(MinecraftClient client) {
        // Condition A: HurtTime rising edge (Visual/Engine indicator)
        boolean hurtTimeTrigger = client.player.hurtTime > 0 && client.player.hurtTime > lastHurtTime;

        // Condition B: Health drop (State indicator - Robust Check)
        float currentHealth = client.player.getHealth();
        boolean healthTrigger = currentHealth < lastHealth;

        // DEBUG: Log specific health updates to verify visibility
        if (Math.abs(currentHealth - lastHealth) > 0.01f) {
            LOGGER.info("State Update - Health: " + lastHealth + " -> " + currentHealth + " | HurtTime: "
                    + client.player.hurtTime);
        }

        if (hurtTimeTrigger || healthTrigger) {
            float damageTaken = Math.max(0, lastHealth - currentHealth);
            LOGGER.info("Damage Event Detected! Trigger: [HurtTime=" + hurtTimeTrigger + ", HealthDrop=" + healthTrigger
                    + "]");

            Entity attacker = getBestGuessAttacker(client);

            // Tell Bea she was hurt, whoever did it. Damage from a PLAYER is a
            // social event, not just a number going down: it means somebody made
            // a decision about her, and she should always get to react to that.
            broadcastCombat(client, attacker, damageTaken, currentHealth);

            if (attacker != null) {
                handleValidThreat(client, attacker, damageTaken);
            } else {
                LOGGER.warn("Damage taken, but could not identify attacker. Scanning for nearby candidates...");
            }
        }
    }

    private static void broadcastCombat(MinecraftClient client, Entity attacker, float damage, float health) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "combat");
        json.addProperty("event", "hurt");
        json.addProperty("damage", damage);
        json.addProperty("health", health);
        json.addProperty("ts", System.currentTimeMillis() / 1000L);

        if (attacker instanceof PlayerEntity) {
            json.addProperty("source", "player");
            JsonObject by = new JsonObject();
            by.addProperty("uuid", attacker.getUuid().toString());
            by.addProperty("name", attacker.getName().getString());
            by.addProperty("distance", Math.round(attacker.distanceTo(client.player) * 10.0) / 10.0);
            json.add("by", by);
        } else if (attacker != null) {
            json.addProperty("source", "mob");
            JsonObject by = new JsonObject();
            by.addProperty("name", attacker.getName().getString());
            by.addProperty("type", attacker.getType().getName().getString());
            by.addProperty("distance", Math.round(attacker.distanceTo(client.player) * 10.0) / 10.0);
            json.add("by", by);
        } else {
            // no attacker: fall damage, lava, drowning, starvation
            json.addProperty("source", "environment");
        }

        ActionManager.broadcast(json.toString());
    }

    private static Entity getBestGuessAttacker(MinecraftClient client) {
        // 1. Direct Engine Attribution
        Entity attacker = client.player.getAttacker();
        if (attacker != null) {
            LOGGER.info("Engine identified attacker: " + attacker.getName().getString());
            if (isValidThreat(attacker, client.player)) {
                return attacker;
            }
        }

        // 2. Guilt by Proximity (Heuristic)
        // If engine failed, assume the closest Hostile Mob or Player is the culprit.
        // We only check a small radius (6 blocks).
        Box searchBox = client.player.getBoundingBox().expand(6.0, 4.0, 6.0);
        List<Entity> nearby = client.world.getOtherEntities(client.player, searchBox);

        Entity bestCandidate = null;
        double closestDist = 999.0;

        for (Entity e : nearby) {
            // Check if it is a threat (Mob/Player)
            if (isValidThreat(e, client.player)) {
                double dist = client.player.distanceTo(e);

                // Prioritize very close entities
                if (dist < closestDist) {
                    closestDist = dist;
                    bestCandidate = e;
                }
            }
        }

        if (bestCandidate != null) {
            LOGGER.info("Heuristic identified attacker (Guilt by Proximity): " + bestCandidate.getName().getString()
                    + " dist: " + closestDist);
        }

        return bestCandidate;
    }

    private static void handleValidThreat(MinecraftClient client, Entity attacker, float damageTaken) {
        // Add to queue if not already present (prevent spamming)
        if (!threatQueue.contains(attacker.getId())) {
            LOGGER.info("SelfPreservation: Logic Identified Threat: " + attacker.getName().getString() + " [ID: "
                    + attacker.getId() + "]");
            threatQueue.add(attacker.getId());
        }

        // Immediate Reaction Check:
        Skill currentSkill = ActionManager.getCurrentSkill();
        boolean isAlreadyFighting = (currentSkill instanceof AttackSkill);

        if (!isAlreadyFighting) {
            triggerDefense(client, attacker, damageTaken);
        } else {
            LOGGER.info("Already fighting. Added threat to queue.");
        }
    }

    private static boolean isValidThreat(Entity attacker, PlayerEntity player) {
        if (attacker == null)
            return false;
        if (!attacker.isAlive())
            return false;
        if (attacker.equals(player))
            return false;

        // Explicitly allowed types
        if (attacker instanceof Monster)
            return true;
        if (attacker instanceof PlayerEntity)
            return true;

        // Also allow generic MobEntity if they aren't purely passive?
        // Let's rely on standard "Monster" logic for now to avoid attacking sheep.
        // If a Wolf attacks, it's not a Monster.
        // We can check if it is an instance of 'Angerable' and 'hasAngerTime'?
        // Or simply: check if it is NOT a passive animal.
        // But for safety, let's stick to Monster + Player.
        // If user complains about Wolves/Golems, we can add them.

        return false;
    }

    private static void processThreatQueue(MinecraftClient client) {
        if (threatQueue.isEmpty())
            return;

        // Peek the current target
        Integer targetId = threatQueue.peek();
        Entity target = client.world.getEntityById(targetId);

        // Cleanup: If threat is dead, gone, or too far -> Remove and Continue
        if (target == null || !target.isAlive() || target.distanceTo(client.player) > 20) {
            threatQueue.poll();
            LOGGER.info("SelfPreservation: Threat " + targetId + " removed (Dead/Gone/Far).");
            return;
        }

        // Logic: Are we currently attacking THIS target?
        // NOTE: We need to check if we are truly attacking.
        Skill currentSkill = ActionManager.getCurrentSkill();

        // If we are currently executing AttackSkill
        if (currentSkill instanceof AttackSkill) {
            return; // Let it finish
        }

        // If we are NOT attacking -> START ATTACKING HEAD OF QUEUE
        LOGGER.info("Queue Processing: Engaging next target " + targetId);
        triggerDefense(client, target, 0.0f);
    }

    private static void triggerDefense(MinecraftClient client, Entity target, float associatedDamage) {
        LOGGER.warn("SelfPreservation: Engaging Emergency Defense -> " + target.getName().getString());

        // 1. JSON Notification (As per User Spec)
        JsonObject alert = new JsonObject();
        alert.addProperty("status", "ENGAGED_AUTO_ACTION");
        alert.addProperty("reason", "Under Attack");

        JsonObject event = new JsonObject();
        event.addProperty("type", "self_preservation_triggered");
        event.addProperty("attacker", target.getType().getName().getString());
        event.addProperty("attacker_id", target.getId());
        event.addProperty("damage_taken", associatedDamage);

        alert.add("event", event);
        alert.addProperty("current_action", "attack_entity");

        ActionManager.broadcast(alert.toString());

        // 2. Silent Stop + Override
        // We stop silently first so startSkill doesn't broadcast "INTERRUPTED"
        ActionManager.stop(true);

        JsonObject params = new JsonObject();
        params.addProperty("target", target.getId());

        // This will start AttackSkill (stop() inside will see null and do nothing)
        ActionManager.startSkill(new AttackSkill(), params);
    }
}
