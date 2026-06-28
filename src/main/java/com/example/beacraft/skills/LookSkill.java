package com.example.beacraft.skills;

import com.example.beacraft.utils.RotationUtils;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.Vec3d;

public class LookSkill implements Skill {

    private float targetYaw;
    private float targetPitch;
    private boolean hasTarget = false;
    private boolean isComplete = false;
    private String result = "SUCCESS";

    // Tuning: Speed in degrees per tick
    private static final float ROTATION_SPEED = 15.0f;
    private static final float PITCH_SPEED = 10.0f;

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        this.isComplete = false;
        this.hasTarget = false;

        if (client.player == null) {
            this.isComplete = true; // Safety
            return;
        }

        // Initialize with current to avoid jumps if logic fails
        this.targetYaw = client.player.getYaw();
        this.targetPitch = client.player.getPitch();

        if (params.has("direction")) {
            // Semantic Look
            String dir = params.get("direction").getAsString().toLowerCase();
            this.targetYaw = client.player.getYaw(); // Default keep current
            this.targetPitch = 0; // Default level

            boolean yawChanged = false;

            switch (dir) {
                case "north":
                    this.targetYaw = 180;
                    yawChanged = true;
                    break;
                case "south":
                    this.targetYaw = 0;
                    yawChanged = true;
                    break;
                case "east":
                    this.targetYaw = -90;
                    yawChanged = true;
                    break;
                case "west":
                    this.targetYaw = 90;
                    yawChanged = true;
                    break;
                case "up":
                    this.targetPitch = -90;
                    if (!yawChanged)
                        this.targetYaw = client.player.getYaw();
                    break;
                case "down":
                    this.targetPitch = 90;
                    if (!yawChanged)
                        this.targetYaw = client.player.getYaw();
                    break;
            }
            this.hasTarget = true;

        } else if (params.has("x") && params.has("y") && params.has("z")) {
            // Look at coordinate
            double x = params.get("x").getAsDouble();
            double y = params.get("y").getAsDouble();
            double z = params.get("z").getAsDouble();

            Vec3d pPos = client.player.getEyePos();
            double dx = x - pPos.x;
            double dy = y - pPos.y; // Eye to Target Y
            double dz = z - pPos.z;
            double distHorizontal = Math.sqrt(dx * dx + dz * dz);

            this.targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            this.targetPitch = (float) -(Math.toDegrees(Math.atan2(dy, distHorizontal)));

            this.hasTarget = true;
        } else {
            // No valid params
            result = "FAILURE_INVALID_ARGS";
            this.isComplete = true;
        }
    }

    @Override
    public void stop(MinecraftClient client) {
        // Nothing cleanup needed
    }

    @Override
    public void tick(MinecraftClient client) {
        if (!hasTarget || isComplete || client.player == null) {
            isComplete = true;
            return;
        }

        float currentYaw = client.player.getYaw();
        float currentPitch = client.player.getPitch();

        // Smoothly rotate
        float newYaw = RotationUtils.smoothAngle(currentYaw, targetYaw, ROTATION_SPEED);
        float newPitch = RotationUtils.smoothAngle(currentPitch, targetPitch, PITCH_SPEED);

        client.player.setYaw(newYaw);
        client.player.setPitch(newPitch);

        // Check if finished
        boolean yawDone = RotationUtils.isAngleClose(newYaw, targetYaw, 2.0f);
        boolean pitchDone = RotationUtils.isAngleClose(newPitch, targetPitch, 2.0f);

        if (yawDone && pitchDone) {
            isComplete = true;
        }
    }

    @Override
    public boolean isFinished() {
        return isComplete;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", "Look complete");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
