package com.example.beacraft;

import com.example.beacraft.skills.AttackSkill;
import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.Hurts;
import com.example.beacraft.utils.Reflexes;
import com.example.beacraft.utils.Threats;
import com.example.beacraft.skills.Skill;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedList;
import java.util.Queue;

public class SelfPreservationManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-self-preservation");

    // Queue to hold attackers in order of appearance
    private static final Queue<Integer> threatQueue = new LinkedList<>();

    // who she fights back against, and who she has let go for now
    private static final Threats threats = new Threats();
    // the fight she started, to see how it ended
    private static AttackSkill fight;
    private static int fightTarget = -1;

    // every blow, paired with the damage event that names its cause
    private static final Hurts<DamageSource> hurts = new Hurts<>();
    // the last damage event seen: each one the server sends is a new object
    private static DamageSource lastSource;

    public static void reset(Minecraft client) {
        threatQueue.clear();
        threats.clear();
        fight = null;
        fightTarget = -1;
        if (client != null && client.player != null) {
            lastSource = client.player.getLastDamageSource();
            hurts.reset(client.player.getHealth());
        } else {
            lastSource = null;
            hurts.reset(20.0f);
        }
    }

    public static void tick(Minecraft client) {
        if (client.player == null || client.level == null) {
            return;
        }

        noticeFightEnded(client);

        // 1. Damage Detection & Threat Queuing
        detectDamage(client);

        // 2. Queue Processing
        processThreatQueue(client);
    }

    private static void detectDamage(Minecraft client) {
        DamageSource source = client.player.getLastDamageSource();
        DamageSource fresh = source != null && source != lastSource ? source : null;
        if (source != null) {
            lastSource = source;
        }
        for (Hurts.Hit<DamageSource> hit : hurts.tick(fresh, client.player.getHealth())) {
            onHit(client, hit);
        }
    }

    private static void onHit(Minecraft client, Hurts.Hit<DamageSource> hit) {
        DamageSource source = hit.source();
        // only what the game names is to blame: a fall, lava or a drop nothing explains
        // never lands on whoever happens to stand nearest
        Entity attacker = source != null ? source.getEntity() : null;
        LOGGER.info("Hurt: " + Fmt.num(hit.damage()) + " damage, " + Fmt.num(hit.health()) + " health left, "
                + (source == null ? "no cause given by the game"
                        : "cause " + typeId(source) + (attacker != null ? " by " + attacker.getName().getString() : "")));

        // Tell Bea she was hurt, and by what. Damage from a PLAYER is a
        // social event, not just a number going down: it means somebody made
        // a decision about her, and she should always get to react to that.
        broadcastCombat(client, hit);

        if (!isValidThreat(attacker, client.player)) {
            return;
        }
        long now = System.currentTimeMillis();
        threats.hit(attacker.getId(), now);
        if (hit.damage() > 0 && Reflexes.shouldFlee(hit.health(), hasWeapon(client))) {
            flee(client, attacker);
            return;
        }
        boolean isPlayer = attacker instanceof Player;
        if (!threats.shouldEngage(attacker.getId(), isPlayer, now)) {
            LOGGER.info("Not fighting back against " + attacker.getName().getString() + ": "
                    + threats.whyNot(attacker.getId(), isPlayer, now));
            return;
        }
        handleValidThreat(client, attacker, hit.damage());
    }

    private static void broadcastCombat(Minecraft client, Hurts.Hit<DamageSource> hit) {
        JsonObject json = new JsonObject();
        json.addProperty("type", "combat");
        json.addProperty("event", "hurt");
        json.addProperty("damage", hit.damage());
        json.addProperty("health", hit.health());
        json.addProperty("ts", System.currentTimeMillis() / 1000L);

        DamageSource source = hit.source();
        if (source == null) {
            // health went down and the game sent nothing that says why: said as such, never guessed
            json.addProperty("source", "unknown");
            ActionManager.broadcast(json.toString());
            return;
        }

        JsonObject cause = new JsonObject();
        cause.addProperty("id", typeId(source));
        cause.addProperty("msg_id", source.type().msgId());
        String text = deathMessage(source, client);
        if (text != null) {
            cause.addProperty("text", text);
        }
        json.add("cause", cause);

        Entity by = source.getEntity();
        Entity direct = source.getDirectEntity();
        if (by instanceof Player) {
            json.addProperty("source", "player");
            JsonObject who = describe(client, by);
            who.addProperty("uuid", by.getUUID().toString());
            json.add("by", who);
        } else if (by != null) {
            json.addProperty("source", "mob");
            json.add("by", describe(client, by));
        } else {
            // nobody behind it: a fall, lava, fire, drowning, starving, a cactus
            json.addProperty("source", "environment");
        }
        // what actually struck her, when it is not the one behind it: an arrow, a trident, a fireball
        if (direct != null && direct != by) {
            json.add("direct", describe(client, direct));
        }
        if (by == null && direct == null && source.getSourcePosition() != null) {
            var at = source.getSourcePosition();
            JsonObject pos = new JsonObject();
            pos.addProperty("x", Math.round(at.x * 10.0) / 10.0);
            pos.addProperty("y", Math.round(at.y * 10.0) / 10.0);
            pos.addProperty("z", Math.round(at.z * 10.0) / 10.0);
            json.add("at", pos);
        }

        ActionManager.broadcast(json.toString());
    }

    private static JsonObject describe(Minecraft client, Entity e) {
        JsonObject who = new JsonObject();
        who.addProperty("name", e.getName().getString());
        who.addProperty("type", e.getType().getDescription().getString());
        who.addProperty("type_id", BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString());
        who.addProperty("distance", Math.round(e.distanceTo(client.player) * 10.0) / 10.0);
        return who;
    }

    /** The damage type as the game names it: minecraft:fall, minecraft:arrow, minecraft:player_attack. */
    public static String typeId(DamageSource source) {
        return source.typeHolder().unwrapKey()
                .map(key -> key.identifier().toString())
                .orElse(source.type().msgId());
    }

    /** What the death screen would say of this blow: "Bea fell from a high place". */
    public static String deathMessage(DamageSource source, Minecraft client) {
        try {
            String text = source.getLocalizedDeathMessage(client.player).getString();
            return text == null || text.isBlank() || text.startsWith("death.") ? null : text;
        } catch (RuntimeException e) {
            return null;
        }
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
        // the queue lines up the next attacker once a fight is over; it never takes the body from a
        // request (a new blow does that), or every request was cut short while a mob stood out of reach
        if (ActionManager.isOnRequest() || ActionManager.isHeldCritically()) {
            return;
        }
        if (!threats.shouldEngage(targetId, target instanceof Player, System.currentTimeMillis())) {
            threatQueue.poll();
            LOGGER.info("SelfPreservation: Threat " + targetId + " dropped from the queue ("
                    + threats.whyNot(targetId, target instanceof Player, System.currentTimeMillis()) + ").");
            return;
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
        AttackSkill attack = new AttackSkill();
        if (ActionManager.startReflex("defend", attack, params, "self_defence: " + who,
                "defending against " + who + (associatedDamage > 0
                        ? " after taking " + com.example.beacraft.utils.Fmt.num(associatedDamage) + " damage" : ""))) {
            fight = attack;
            fightTarget = target.getId();
        }
    }

    /**
     * A fight that is over without the attacker dead, and not because she was
     * asked to do something else, went nowhere: that attacker is left alone for
     * a while instead of being fought again on the next tick.
     */
    private static void noticeFightEnded(Minecraft client) {
        if (fight == null || ActionManager.getCurrentSkill() == fight) {
            return;
        }
        Entity target = client.level.getEntity(fightTarget);
        boolean ended = target == null || !target.isAlive();
        // stopped from outside (a request, a stop, the watchdog): the next blow starts it again, nothing
        // else does. Read off the fight itself: a request that arrives in the same tick is not a reason
        boolean replaced = !fight.isFinished();
        if (ended || !replaced) {
            threats.fightEnded(fightTarget, ended, System.currentTimeMillis());
            threatQueue.remove(fightTarget);
        }
        if (!ended && !replaced) {
            LOGGER.info("SelfPreservation: the fight with " + target.getName().getString() + " ended with it alive ("
                    + fight.getResult() + "); leaving it alone for " + (Threats.COOLDOWN_MS / 1000) + " s");
        }
        fight = null;
        fightTarget = -1;
    }
}
