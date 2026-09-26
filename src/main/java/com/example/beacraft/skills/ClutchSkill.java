package com.example.beacraft.skills;

import com.example.beacraft.utils.Fmt;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Landing a long fall in water: the bucket goes down just before the ground
 * comes up, and back into the bucket once she is standing in it.
 *
 * <p>It runs as a reflex that owns the body: a request that arrives mid-fall is
 * told the body is busy instead of cutting the clutch short, and the hand she
 * had before comes back only once it is over. What the answer says happened is
 * what the world shows: the water placed, the bucket full again.
 */
public class ClutchSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-clutch");

    // ticks to hit the ground once the water is down, before giving up on the landing
    private static final int LANDING_TICKS = 100;
    // ticks for the server to settle the water and the landing before the bucket goes back in
    private static final int SETTLE_TICKS = 5;
    private static final int PLACE_TRIES = 4;
    private static final int PICKUP_TRIES = 3;
    private static final double REACH_DOWN = 5.0;

    private enum State { PLACE, FALLING, SETTLE, PICKUP, VERIFY, FINISHED }

    private State state = State.FINISHED;
    private String result = "SUCCESS";
    private String message = "";
    private final List<String> log = new ArrayList<>();

    private int slot = -1;
    private int originalSlot = -1;
    private double fall;
    private BlockPos water;
    private int timer;
    private int tries;
    private boolean inWater;

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (client.player == null || client.gameMode == null || !params.has("slot")) {
            finish("FAILURE_INVALID_ARGS", "nothing to clutch with.");
            return;
        }
        slot = params.get("slot").getAsInt();
        fall = params.has("fall") ? params.get("fall").getAsDouble() : 0.0;
        originalSlot = client.player.getInventory().getSelectedSlot();
        state = State.PLACE;
        tries = 0;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || client.player == null || client.level == null || client.gameMode == null) {
            return;
        }
        if (timer > 0) {
            timer--;
            return;
        }
        switch (state) {
            case PLACE -> place(client);
            case FALLING -> falling(client);
            case SETTLE -> state = State.PICKUP;
            case PICKUP -> pickup(client);
            case VERIFY -> verify(client);
            default -> { }
        }
    }

    private void place(Minecraft client) {
        if (client.player.onGround() || client.player.isInWater()) {
            finish("FAILURE_TOO_LATE", "landed before the water went down, after a fall of " + Fmt.num(fall) + " blocks.");
            return;
        }
        if (client.player.getInventory().getItem(slot).getItem() != Items.WATER_BUCKET) {
            finish("FAILURE_NO_ITEM", "the water bucket was not in the hotbar any more.");
            return;
        }
        client.player.getInventory().setSelectedSlot(slot);
        client.player.setXRot(90.0f);
        client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
        client.player.swing(InteractionHand.MAIN_HAND);
        if (client.player.getMainHandItem().getItem() == Items.BUCKET) {
            water = sourceBelow(client);
            log.add("placed water" + (water != null ? " at " + Fmt.pos(water) : "") + " falling "
                    + Fmt.num(fall) + " blocks");
            timer = 0;
            tries = 0;
            state = State.FALLING;
            return;
        }
        if (++tries >= PLACE_TRIES) {
            finish("FAILURE_NOT_PLACED", "the water would not go down: the ground was out of reach.");
        }
    }

    private void falling(Minecraft client) {
        if (client.player.onGround() || client.player.isInWater()) {
            inWater = client.player.isInWater();
            log.add("landed at " + Fmt.pos(client.player.blockPosition()) + (inWater ? " in the water" : " beside the water"));
            tries = 0;
            timer = SETTLE_TICKS;
            state = State.SETTLE;
            return;
        }
        if (++tries > LANDING_TICKS) {
            finish("FAILURE_NOT_LANDED", "the water went down but she never landed in it.");
        }
    }

    private void pickup(Minecraft client) {
        if (client.player.getMainHandItem().getItem() != Items.BUCKET) {
            finish("FAILURE_NO_ITEM", "landed, but the empty bucket was not in her hand to take the water back.");
            return;
        }
        client.player.setXRot(90.0f);
        client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
        client.player.swing(InteractionHand.MAIN_HAND);
        timer = SETTLE_TICKS;
        state = State.VERIFY;
    }

    private void verify(Minecraft client) {
        if (client.player.getMainHandItem().getItem() == Items.WATER_BUCKET) {
            finish("SUCCESS", "landed a fall of " + Fmt.num(fall) + " blocks " + (inWater ? "in water" : "beside the water")
                    + " and took the water back.");
            return;
        }
        if (++tries < PICKUP_TRIES) {
            state = State.PICKUP;
            return;
        }
        finish("FAILURE_NOT_RECOVERED", "landed a fall of " + Fmt.num(fall) + " blocks, but the water"
                + (water != null ? " stayed at " + Fmt.pos(water) : " stayed where it went down")
                + " and the bucket is empty.");
    }

    // the source block the bucket just made, looking straight down
    private static BlockPos sourceBelow(Minecraft client) {
        Vec3 eyes = client.player.getEyePosition();
        BlockHitResult hit = client.level.clip(new ClipContext(eyes, eyes.add(0, -REACH_DOWN, 0),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.SOURCE_ONLY, client.player));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        LOGGER.info("clutch: " + why);
    }

    @Override
    public void stop(Minecraft client) {
        if (client.player != null && originalSlot >= 0 && originalSlot != slot && client.player.isAlive()) {
            client.player.getInventory().setSelectedSlot(originalSlot);
        }
        if (state != State.FINISHED) {
            result = "INTERRUPTED";
            message = "the clutch was cut short" + (water != null ? "; the water stayed at " + Fmt.pos(water) : "") + ".";
            state = State.FINISHED;
        }
    }

    @Override
    public boolean holdsHead() {
        return state != State.FINISHED;
    }

    @Override
    public boolean isFinished() {
        return state == State.FINISHED;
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
    public String describeProgress() {
        return "landing a fall (" + state.name().toLowerCase(java.util.Locale.ROOT) + ")";
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        json.addProperty("fall", fall);
        return json;
    }
}
