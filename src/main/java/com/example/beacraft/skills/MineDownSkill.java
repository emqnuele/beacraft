package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MineDownSkill implements Skill {

    // Close enough to the block centre: ~0.1 blocks. The player hitbox is 0.6
    // wide inside a 1.0 block, so this leaves plenty of clearance and needs no
    // teleport to finish the job.
    private static final double ALIGN_TOLERANCE = 0.01;

    // How hard to pull towards the centre each tick. Gentle on purpose: a sharp
    // correction is exactly the kind of movement that does not look human.
    private static final double ALIGN_PULL = 0.2;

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
    public void start(JsonObject params, Minecraft client) {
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
    public void tick(Minecraft client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null || client.level == null) {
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
                Vec3 pos = client.player.position();
                double targetX = Math.floor(pos.x) + 0.5;
                double targetZ = Math.floor(pos.z) + 0.5;
                double dx = targetX - pos.x;
                double dz = targetZ - pos.z;

                // Centered by velocity alone. There used to be a setPosition
                // snap here for the last ~0.07 blocks: harmless in vanilla, but
                // it is a sub-block teleport, the only thing in the whole mod
                // that does not go through normal input — and the first thing an
                // anticheat flags. The remaining offset is well inside the block.
                if (dx * dx + dz * dz < ALIGN_TOLERANCE) {
                    client.player.setDeltaMovement(0, client.player.getDeltaMovement().y, 0);
                    state = State.PREPARE;
                } else {
                    client.player.setDeltaMovement(dx * ALIGN_PULL, client.player.getDeltaMovement().y,
                            dz * ALIGN_PULL);
                }
                break;

            case PREPARE:
                if (dugDepth >= targetDepth) {
                    finished();
                    return;
                }

                // Target block is directly below feet
                BlockPos below = client.player.blockPosition().below();

                // Check if air
                if (client.level.getBlockState(below).isAir()) {
                    // Already air? Just fall.
                    state = State.FALLING;
                } else {
                    state = State.MINING;

                    // Setup MineSkill
                    JsonObject mineParams = new JsonObject();
                    mineParams.addProperty("x", below.getX());
                    mineParams.addProperty("y", below.getY());
                    mineParams.addProperty("z", below.getZ());
                    // only the block in the way: no tree felled, no drops chased
                    mineParams.addProperty("vein", false);
                    mineParams.addProperty("pickup", false);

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
                if (client.player.onGround() && client.player.getY() < client.player.yOld) {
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
                if (waitTicks == 0 && client.level.getBlockState(client.player.blockPosition().below()).isAir()) {
                    // We are falling
                } else if (client.player.onGround()) {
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
    public void stop(Minecraft client) {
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
