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
    private String message = "";
    private double fallFrom;
    private int fallTicks;
    // a one-block drop takes a few ticks; this long and she is standing on something
    private static final int MAX_FALL_TICKS = 40;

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

                String danger = danger(below, client);
                if (danger != null) {
                    result = "FAILURE_DANGER";
                    message = "stopped after " + dugDepth + " of " + targetDepth + " blocks down: " + danger + ".";
                    finished();
                    return;
                }

                fallFrom = client.player.getY();
                fallTicks = 0;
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
                // landed once she stands at least most of a block below where the dig began
                fallTicks++;
                if (client.player.getAbilities().flying) {
                    client.player.getAbilities().flying = false;
                }
                if (client.player.onGround() && client.player.getY() <= fallFrom - 0.9) {
                    dugDepth++;
                    fallTicks = 0;
                    state = State.PREPARE;
                } else if (fallTicks > MAX_FALL_TICKS) {
                    result = "FAILURE_STUCK";
                    message = "the block under her went, but she did not drop: stopped after " + dugDepth
                            + " of " + targetDepth + " blocks down.";
                    finished();
                    return;
                }
                break;
        }
    }

    // a fall deeper than this hurts; the pathfinder allows the same
    private static final int SAFE_DROP = 3;

    /** Why breaking the block under her feet would be a mistake, or null. */
    private static String danger(BlockPos below, Minecraft client) {
        com.example.beacraft.utils.WorldOracle world = new com.example.beacraft.utils.MinecraftWorldOracle(client);
        for (net.minecraft.core.Direction side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            if (world.isHazard(below.relative(side))) {
                return "lava or fire next to " + com.example.beacraft.utils.Fmt.pos(below);
            }
        }
        int drop = 0;
        BlockPos under = below.below();
        while (world.isPassable(under) && !world.isWater(under) && !world.isHazard(under) && drop <= SAFE_DROP) {
            drop++;
            under = under.below();
        }
        if (world.isHazard(under)) {
            return com.example.beacraft.utils.Hands.id(client.level.getBlockState(under)) + " under "
                    + com.example.beacraft.utils.Fmt.pos(below);
        }
        if (world.isWater(under) && drop == 0) {
            return "water under " + com.example.beacraft.utils.Fmt.pos(below);
        }
        if (drop > SAFE_DROP) {
            return "a drop of more than " + SAFE_DROP + " blocks under " + com.example.beacraft.utils.Fmt.pos(below);
        }
        return null;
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
        json.addProperty("message", message);
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }

    @Override
    public String message() {
        if (!message.isEmpty()) {
            return message;
        }
        return "dug " + dugDepth + " of " + targetDepth + " blocks down.";
    }
}
