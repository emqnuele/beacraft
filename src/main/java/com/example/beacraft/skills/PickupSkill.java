package com.example.beacraft.skills;

import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.Inventories;
import com.example.beacraft.utils.Pickups;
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
    // three seconds of walking straight per item: a drop she cannot get to in that time is not worth it
    private static final int ITEM_BUDGET_TICKS = 60;
    // beyond this a straight walk is a guess; the path mover takes over
    private static final double STRAIGHT_WALK = 3.0;
    // a straight walk that has not gained this much in STALL_TICKS is pressing against something
    private static final double GAIN = 0.1;
    private static final int STALL_TICKS = 10;
    // walks with the path mover, which digs and steps down into holes, per item
    private static final int MAX_WALKS = 2;
    private static final int MAX_WALK_TICKS = 200;
    // a drop from a treetop is still falling when the last log breaks
    private static final int SETTLE_TICKS = 20;
    private int settle = SETTLE_TICKS;

    private double radius = DEFAULT_RADIUS;
    private ItemEntity target;
    private int ticksOnTarget;
    private int walks;
    private int walkTicks;
    private double bestFlat;
    private int sinceGain;
    private MoveSkill move;
    private final Set<Integer> skipped = new HashSet<>();
    // given up on: named at the end only if still lying there, since walking to the next one can sweep it up
    private final List<ItemEntity> left = new ArrayList<>();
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
            walks = 0;
            bestFlat = Double.MAX_VALUE;
            sinceGain = 0;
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
        if (Pickups.touches(client.player.getBoundingBox(), target.getBoundingBox())) {
            stopMove(client);
            Steering.release(client);
            return; // the game picks it up on its own from here
        }
        if (move != null) {
            move.tick(client);
            if (move.isFinished() || ++walkTicks > MAX_WALK_TICKS) {
                stopMove(client);
                bestFlat = Double.MAX_VALUE;
                sinceGain = 0;
            }
            return;
        }

        Vec3 at = target.position();
        double flat = Steering.flatDistance(client.player.position(), at);
        if (flat < bestFlat - GAIN) {
            bestFlat = flat;
            sinceGain = 0;
        } else {
            sinceGain++;
        }
        // a drop down a hole, up on a ledge, behind leaves or far off is a walk, not a straight line
        boolean straight = flat <= STRAIGHT_WALK && Math.abs(at.y - client.player.getY()) < 0.5 && sinceGain < STALL_TICKS;
        if (!straight && walks < MAX_WALKS) {
            walkTo(client, target);
            return;
        }
        if (++ticksOnTarget > ITEM_BUDGET_TICKS) {
            left.add(target);
            skipped.add(target.getId());
            target = null;
            Steering.release(client);
            return;
        }
        Steering.walkTowards(client, at);
    }

    private void walkTo(Minecraft client, ItemEntity item) {
        Steering.release(client);
        move = new MoveSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", item.getX());
        p.addProperty("y", item.getY());
        p.addProperty("z", item.getZ());
        p.addProperty("allowPillaring", false);
        p.addProperty("allowBridging", false);
        move.start(p, client);
        walks++;
        walkTicks = 0;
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
        for (ItemEntity item : left) {
            if (item.isAlive()) {
                log.add("left " + Hands.id(item.getItem()) + " at " + Fmt.pos(item.blockPosition()) + ": could not get to it");
            }
        }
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
