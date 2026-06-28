package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MineDownSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-minedown");

    private enum State {
        ALIGN,
        PREPARE,
        MINING,
        FALLING,
        FINISHED
    }

    private State state = State.ALIGN;
    private int targetDepth;
    private int dugDepth = 0;
    private MineSkill mineSkill;
    private int waitTicks = 0;
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        if (params.has("depth")) {
            targetDepth = params.get("depth").getAsInt();
        } else {
            targetDepth = 1;
        }

        state = State.ALIGN;
        dugDepth = 0;
        waitTicks = 0;
        LOGGER.info("Starting MineDownSkill depth: " + targetDepth);
    }

    @Override
    public void tick(MinecraftClient client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null || client.world == null) {
            finished();
            return;
        }

        if (waitTicks > 0) {
            waitTicks--;
            return;
        }

        switch (state) {
            case ALIGN:
                // Center player to ensure we fall into the hole
                Vec3d pos = client.player.getPos();
                double targetX = Math.floor(pos.x) + 0.5;
                double targetZ = Math.floor(pos.z) + 0.5;
                double dx = targetX - pos.x;
                double dz = targetZ - pos.z;

                if (dx * dx + dz * dz < 0.005) {
                    client.player.setVelocity(0, client.player.getVelocity().y, 0);
                    client.player.setPosition(targetX, pos.y, targetZ);
                    state = State.PREPARE;
                } else {
                    client.player.setVelocity(dx * 0.2, client.player.getVelocity().y, dz * 0.2);
                }
                break;

            case PREPARE:
                if (dugDepth >= targetDepth) {
                    finished();
                    return;
                }

                // Target block is directly below feet
                BlockPos below = client.player.getBlockPos().down();

                // Check if air
                if (client.world.getBlockState(below).isAir()) {
                    // Already air? Just fall.
                    state = State.FALLING;
                } else {
                    state = State.MINING;

                    // Setup MineSkill
                    JsonObject mineParams = new JsonObject();
                    mineParams.addProperty("x", below.getX());
                    mineParams.addProperty("y", below.getY());
                    mineParams.addProperty("z", below.getZ());

                    mineSkill = new MineSkill();
                    mineSkill.start(mineParams, client);
                }
                break;

            case MINING:
                if (mineSkill != null) {
                    mineSkill.tick(client);
                    if (mineSkill.isFinished()) {
                        String subResult = mineSkill.getResult();
                        if (!"SUCCESS".equals(subResult)) {
                            LOGGER.warn("Sub-skill MineSkill failed: " + subResult);
                            result = subResult;
                            stop(client);
                            return;
                        }

                        mineSkill.stop(client);
                        mineSkill = null;
                        state = State.FALLING;
                    }
                }
                break;

            case FALLING:
                // Wait until we drop
                // We were at Y. We want to be at Y-1.
                // Simple check: if block below feet is solid, we stop falling.
                // But we just mined it.
                // Wait a bit for physics to drop us?
                if (client.player.isOnGround() && client.player.getY() < client.player.prevY) {
                    // We landed on next block
                    dugDepth++;
                    state = State.PREPARE;
                } else {
                    // Force down? No, gravity works.
                    // Just wait, but ensure we don't float.
                    // If we are flying, stop flying.
                    if (client.player.getAbilities().flying) {
                        client.player.getAbilities().flying = false;
                    }
                }

                // Timeout or check if we are stuck?
                // For now, assume gravity works.
                // If we are stuck in a block or something, manual intervention needed.
                // But simple logic: if OnGround, we are ready for next layer.
                // Note: isOnGround is true before we start falling?
                // When block breaks, next tick physics applies.
                // Allow a few ticks of grace.
                if (waitTicks == 0 && client.world.getBlockState(client.player.getBlockPos().down()).isAir()) {
                    // We are falling
                } else if (client.player.isOnGround()) {
                    // We landed? Or haven't started falling?
                    // If block below is air, we aren't really "on ground" securely.
                }
                break;
        }
    }

    private void finished() {
        state = State.FINISHED;
        LOGGER.info("MineDown action finished.");
    }

    @Override
    public void stop(MinecraftClient client) {
        if (mineSkill != null) {
            mineSkill.stop(client);
        }
        finished();
    }

    @Override
    public boolean isFinished() {
        return state == State.FINISHED;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("target_depth", targetDepth);
        json.addProperty("dug_depth", dugDepth);
        json.addProperty("message", "MineDown routine finished");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
