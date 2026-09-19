package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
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
    public void start(JsonObject params, Minecraft client) {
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
    public void tick(Minecraft client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null || client.level == null)
            return;

        switch (state) {
            case START:
                state = State.LOOKING;
                break;

            case LOOKING:
                // Simple look at center of block
                Vec3 targetCenter = new Vec3(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5);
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
                        new Vec3(targetPos.getX() + 0.5, targetPos.getY() + 0.5, targetPos.getZ() + 0.5),
                        Direction.UP,
                        targetPos,
                        false);

                client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hitResult);
                client.player.swing(InteractionHand.MAIN_HAND);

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

    private void lookAt(Minecraft client, Vec3 target) {
        Vec3 playerPos = client.player.getEyePosition();
        double dX = target.x - playerPos.x;
        double dY = target.y - playerPos.y;
        double dZ = target.z - playerPos.z;
        double dist = Math.sqrt(dX * dX + dZ * dZ);

        float yaw = (float) (Math.atan2(dZ, dX) * 180.0 / Math.PI) - 90.0f;
        float pitch = (float) (-(Math.atan2(dY, dist) * 180.0 / Math.PI));

        client.player.setYRot(yaw);
        client.player.setXRot(pitch);
    }

    @Override
    public void stop(Minecraft client) {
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
