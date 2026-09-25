package com.example.beacraft;

import com.example.beacraft.skills.AttackSkill;
import com.example.beacraft.utils.Reflexes;
import com.example.beacraft.skills.Skill;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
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

    public static void reset(Minecraft client) {
        threatQueue.clear();
        if (client != null && client.player != null) {
            lastHurtTime = client.player.hurtTime;
            lastHealth = client.player.getHealth();
        } else {
            lastHurtTime = 0;
            lastHealth = 20.0f;
        }
    }

    public static void tick(Minecraft client) {
        if (client.player == null || client.level == null) {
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

    private static void detectDamageAndIdentifyThreat(Minecraft client) {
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

            if (attacker != null && damageTaken > 0
                    && Reflexes.shouldFlee(currentHealth, hasWeapon(client))) {
                flee(client, attacker);
            } else if (attacker != null) {
                handleValidThreat(client, attacker, damageTaken);
            } else {
                LOGGER.warn("Damage taken, but could not identify attacker. Scanning for nearby candidates...");
            }
        }
    }

    private static void broadcastCombat(Minecraft client, Entity attacker, float damage, float health) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "combat");
        json.addProperty("event", "hurt");
        json.addProperty("damage", damage);
        json.addProperty("health", health);
        json.addProperty("ts", System.currentTimeMillis() / 1000L);

        if (attacker instanceof Player) {
            json.addProperty("source", "player");
            JsonObject by = new JsonObject();
            by.addProperty("uuid", attacker.getUUID().toString());
            by.addProperty("name", attacker.getName().getString());
            by.addProperty("distance", Math.round(attacker.distanceTo(client.player) * 10.0) / 10.0);
            json.add("by", by);
        } else if (attacker != null) {
            json.addProperty("source", "mob");
            JsonObject by = new JsonObject();
            by.addProperty("name", attacker.getName().getString());
            by.addProperty("type", attacker.getType().getDescription().getString());
            by.addProperty("distance", Math.round(attacker.distanceTo(client.player) * 10.0) / 10.0);
            json.add("by", by);
        } else {
            // no attacker: fall damage, lava, drowning, starvation
            json.addProperty("source", "environment");
        }

        ActionManager.broadcast(json.toString());
    }

    private static boolean hasWeapon(Minecraft client) {
        var inv = client.player.getInventory();
        for (int i = 0; i < com.example.beacraft.utils.Hands.SLOTS; i++) {
            if (!inv.getItem(i).isEmpty() && Reflexes.isWeapon(com.example.beacraft.utils.Hands.id(inv.getItem(i)))) {
                return true;
            }
        }
        return false;
    }

    /** Three hearts left and nothing to fight with: fighting on is how she dies. */
    private static void flee(Minecraft client, Entity attacker) {
        if (ActionManager.getCurrentSkill() instanceof com.example.beacraft.skills.MoveAwaySkill) {
            return; // already running
        }
        String who = attacker.getType().getDescription().getString();
        JsonObject params = new JsonObject();
        params.addProperty("distance", Reflexes.FLEE_DISTANCE);
        params.addProperty("from_x", attacker.getX());
        params.addProperty("from_z", attacker.getZ());
        threatQueue.clear();
        ActionManager.startReflex("flee", new com.example.beacraft.skills.MoveAwaySkill(), params,
                "fleeing: " + who,
                "running from " + who + " at " + com.example.beacraft.utils.Fmt.num(client.player.getHealth())
                        + " health with no weapon");
    }

    private static Entity getBestGuessAttacker(Minecraft client) {
        // 1. Direct Engine Attribution
        Entity attacker = client.player.getLastHurtByMob();
        if (attacker != null) {
            LOGGER.info("Engine identified attacker: " + attacker.getName().getString());
            if (isValidThreat(attacker, client.player)) {
                return attacker;
            }
        }

        // 2. Guilt by Proximity (Heuristic)
        // If engine failed, assume the closest Hostile Mob or Player is the culprit.
        // We only check a small radius (6 blocks).
        AABB searchBox = client.player.getBoundingBox().inflate(6.0, 4.0, 6.0);
        List<Entity> nearby = client.level.getEntities(client.player, searchBox);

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

    private static void handleValidThreat(Minecraft client, Entity attacker, float damageTaken) {
        // Add to queue if not already present (prevent spamming)
        if (!threatQueue.contains(attacker.getId())) {
            LOGGER.info("SelfPreservation: Logic Identified Threat: " + attacker.getName().getString() + " [ID: "
                    + attacker.getId() + "]");
            threatQueue.add(attacker.getId());
        }

        // Immediate Reaction Check:
        Skill currentSkill = ActionManager.getCurrentSkill();
        boolean isAlreadyFighting = currentSkill instanceof AttackSkill
                || currentSkill instanceof com.example.beacraft.skills.MoveAwaySkill;

        if (!isAlreadyFighting) {
            triggerDefense(client, attacker, damageTaken);
        } else {
            LOGGER.info("Already fighting. Added threat to queue.");
        }
    }

    private static boolean isValidThreat(Entity attacker, Player player) {
        if (attacker == null)
            return false;
        if (!attacker.isAlive())
            return false;
        if (attacker.equals(player))
            return false;

        // Explicitly allowed types
        if (attacker instanceof Monster)
            return true;
        if (attacker instanceof Player)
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

    private static void processThreatQueue(Minecraft client) {
        if (threatQueue.isEmpty())
            return;

        // Peek the current target
        Integer targetId = threatQueue.peek();
        Entity target = client.level.getEntity(targetId);

        // Cleanup: If threat is dead, gone, or too far -> Remove and Continue
        if (target == null || !target.isAlive() || target.distanceTo(client.player) > 20) {
            threatQueue.poll();
            LOGGER.info("SelfPreservation: Threat " + targetId + " removed (Dead/Gone/Far).");
            return;
        }

        // Logic: Are we currently attacking THIS target?
        // NOTE: We need to check if we are truly attacking.
        Skill currentSkill = ActionManager.getCurrentSkill();

        // fighting already, or running: the queue must not drag her back into it
        if (currentSkill instanceof AttackSkill || currentSkill instanceof com.example.beacraft.skills.MoveAwaySkill) {
            return; // Let it finish
        }

        // If we are NOT attacking -> START ATTACKING HEAD OF QUEUE
        LOGGER.info("Queue Processing: Engaging next target " + targetId);
        triggerDefense(client, target, 0.0f);
    }

    private static void triggerDefense(Minecraft client, Entity target, float associatedDamage) {
        LOGGER.warn("SelfPreservation: Engaging Emergency Defense -> " + target.getName().getString());

        String who = target.getType().getDescription().getString();
        JsonObject params = new JsonObject();
        params.addProperty("target", target.getId());

        // the request it cuts short is told so, and the fight is an event: it
        // used to answer for the walk it replaced, as a success, fifteen blocks short
        ActionManager.startReflex("defend", new AttackSkill(), params, "self_defence: " + who,
                "defending against " + who + (associatedDamage > 0
                        ? " after taking " + com.example.beacraft.utils.Fmt.num(associatedDamage) + " damage" : ""));
    }
}
