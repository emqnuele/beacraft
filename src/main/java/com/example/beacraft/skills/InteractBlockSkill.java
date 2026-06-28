package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class InteractBlockSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-interact");

    private enum State {
        START,
        LOOKING,
        INTERACT,
        WAIT,
        FINISHED
    }

    private State state = State.START;
    private BlockPos targetPos;
    private int timer = 0;
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        if (!params.has("x") || !params.has("y") || !params.has("z")) {
            LOGGER.error("InteractBlockSkill missing parameters");
            result = "FAILURE_MISSING_ARGS";
            state = State.FINISHED;
            return;
        }
        int x = params.get("x").getAsInt();
        int y = params.get("y").getAsInt();
        int z = params.get("z").getAsInt();
        targetPos = new BlockPos(x, y, z);
        LOGGER.info("Starting InteractBlockSkill at " + targetPos);
        state = State.START;
    }

    @Override
    public void tick(MinecraftClient client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null || client.world == null)
            return;

        switch (state) {
            case START:
                state = State.LOOKING;
                break;

            case LOOKING:
                // Simple look at center of block
                Vec3d targetCenter = new Vec3d(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);
                lookAt(client, targetCenter);

                // Allow a tick for rotation to "settle" or just proceed
                timer = 2;
                state = State.INTERACT;
                break;

            case INTERACT:
                if (timer > 0) {
                    timer--;
                    break;
                }

                // Perform interaction
                // We need a BlockHitResult. We can construct one artificially pointing at the
                // block.
                // Or better, raycast? But we are close enough presumably.
                // Let's explicitly target the TOP or SIDE face?
                // Usually UP or NORTH/SOUTH etc depending on where we are.
                // For simplicity: Direction.UP if generic, or calculated face.

                BlockHitResult hitResult = new BlockHitResult(
                        new Vec3d(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5),
                        Direction.UP,
                        targetPos,
                        false);

                client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND, hitResult);
                client.player.swingHand(Hand.MAIN_HAND);

                timer = 10; // Wait to see if GUI opens
                state = State.WAIT;
                break;

            case WAIT:
                if (timer > 0)
                    timer--;
                else
                    state = State.FINISHED;
                break;

            case FINISHED:
                break;
        }
    }

    private void lookAt(MinecraftClient client, Vec3d target) {
        Vec3d playerPos = client.player.getEyePos();
        double dX = target.x - playerPos.x;
        double dY = target.y - playerPos.y;
        double dZ = target.z - playerPos.z;
        double dist = Math.sqrt(dX * dX + dZ * dZ);

        float yaw = (float) (Math.atan2(dZ, dX) * 180.0 / Math.PI) - 90.0f;
        float pitch = (float) (-(Math.atan2(dY, dist) * 180.0 / Math.PI));

        client.player.setYaw(yaw);
        client.player.setPitch(pitch);
    }

    @Override
    public void stop(MinecraftClient client) {
        state = State.FINISHED;
    }

    @Override
    public boolean isFinished() {
        return state == State.FINISHED;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        if (targetPos != null) {
            json.addProperty("x", targetPos.getX());
            json.addProperty("y", targetPos.getY());
            json.addProperty("z", targetPos.getZ());
        }
        json.addProperty("message", "Interaction complete");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
