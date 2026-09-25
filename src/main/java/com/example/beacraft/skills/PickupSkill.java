package com.example.beacraft.skills;

import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.Inventories;
import com.example.beacraft.utils.Steering;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Walks over the items lying around her, nearest first, until none are left.
 *
 * <p>Breaking a block from arm's length leaves its drop on the ground: the stone
 * was mined, the cobblestone never reached the inventory, and anything counting
 * the inventory went looking for more stone.
 */
public class PickupSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-pickup");

    public static final double DEFAULT_RADIUS = 6.0;
    // three seconds per item: a drop she cannot get to in that time is not worth the walk
    private static final int ITEM_BUDGET_TICKS = 60;
    // near enough that the pickup box (player box grown by one block) has it
    private static final double TOUCH = 0.7;
    // beyond this a straight walk is a guess; the path mover takes over
    private static final double STRAIGHT_WALK = 3.0;
    // a drop from a treetop is still falling when the last log breaks
    private static final int SETTLE_TICKS = 20;
    private int settle = SETTLE_TICKS;

    private double radius = DEFAULT_RADIUS;
    private ItemEntity target;
    private int ticksOnTarget;
    private MoveSkill move;
    private final Set<Integer> skipped = new HashSet<>();
    private Map<String, Integer> before;
    private final List<String> log = new ArrayList<>();
    private String result = "SUCCESS";
    private String message = "";
    private boolean finished = false;
    private boolean full = false;

    @Override
    public void start(JsonObject params, Minecraft client) {
        radius = params.has("radius") ? Math.max(1.0, Math.min(16.0, params.get("radius").getAsDouble()))
                : DEFAULT_RADIUS;
        before = client.player != null ? Inventories.counts(client.player.getInventory()) : Map.of();
    }

    @Override
    public void tick(Minecraft client) {
        if (finished || client.player == null || client.level == null) {
            return;
        }
        if (settle > 0) {
            settle--;
            return;
        }
        if (target == null || !target.isAlive()) {
            target = nextItem(client);
            ticksOnTarget = 0;
            stopMove(client);
            if (target == null) {
                finish(client);
                return;
            }
        }
        if (!Inventories.hasRoomFor(client.player.getInventory(), target.getItem())) {
            full = true;
            log.add("no room for " + target.getItem().getCount() + " " + Hands.id(target.getItem()));
            skipped.add(target.getId());
            target = null;
            return;
        }
        if (++ticksOnTarget > ITEM_BUDGET_TICKS) {
            log.add("left " + Hands.id(target.getItem()) + " at "
                    + Fmt.pos(target.blockPosition()) + ": could not get to it");
            skipped.add(target.getId());
            target = null;
            return;
        }

        Vec3 at = target.position();
        double flat = Steering.flatDistance(client.player.position(), at);
        if (flat <= TOUCH && Math.abs(at.y - client.player.getY()) < 1.5) {
            Steering.release(client);
            return; // the game picks it up on its own from here
        }
        if (flat > STRAIGHT_WALK) {
            if (move == null) {
                move = new MoveSkill();
                JsonObject p = new JsonObject();
                p.addProperty("x", at.x);
                p.addProperty("y", at.y);
                p.addProperty("z", at.z);
                p.addProperty("allowPillaring", false);
                p.addProperty("allowBridging", false);
                move.start(p, client);
            }
            move.tick(client);
            if (move.isFinished()) {
                move = null;
            }
            return;
        }
        stopMove(client);
        Steering.walkTowards(client, at);
    }

    private ItemEntity nextItem(Minecraft client) {
        Vec3 me = client.player.position();
        AABB area = client.player.getBoundingBox().inflate(radius, 3.0, radius);
        return client.level.getEntitiesOfClass(ItemEntity.class, area,
                        e -> e.isAlive() && !skipped.contains(e.getId()))
                .stream()
                .min(Comparator.comparingDouble(e -> e.position().distanceToSqr(me)))
                .orElse(null);
    }

    private void stopMove(Minecraft client) {
        if (move != null) {
            move.stop(client);
            move = null;
        }
    }

    private void finish(Minecraft client) {
        Steering.release(client);
        Map<String, Integer> got = Inventories.gained(before, Inventories.counts(client.player.getInventory()));
        String picked = Inventories.describe(got);
        message = picked.isEmpty() ? "there was nothing to pick up" : "picked up " + picked;
        if (full) {
            message += "; the inventory is full";
        }
        LOGGER.info(message);
        finished = true;
    }

    /** What ended up in her inventory while this ran. */
    public String picked() {
        return message;
    }

    @Override
    public void stop(Minecraft client) {
        stopMove(client);
        if (!finished && client.player != null) {
            finish(client);
        }
        Steering.release(client);
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public String getResult() {
        return result;
    }

    @Override
    public String message() {
        return message;
    }

    @Override
    public List<String> log() {
        return log;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        return json;
    }
}
