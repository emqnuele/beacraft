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

        if (params.has("player")) {
            // Looking at someone is not decoration: it is how a person shows
            // they are paying attention to you.
            String who = params.get("player").getAsString();
            net.minecraft.entity.Entity target = findPlayer(client, who);
            if (target == null) {
                result = "FAILURE_NOT_FOUND";
                this.isComplete = true;
                return;
            }
            aimAt(client, target.getEyePos());
            this.hasTarget = true;

        } else if (params.has("direction")) {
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
            aimAt(client, new Vec3d(
                    params.get("x").getAsDouble(),
                    params.get("y").getAsDouble(),
                    params.get("z").getAsDouble()));
            this.hasTarget = true;
        } else {
            // No valid params
            result = "FAILURE_INVALID_ARGS";
            this.isComplete = true;
        }
    }

    private void aimAt(MinecraftClient client, Vec3d target) {
        Vec3d eye = client.player.getEyePos();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        this.targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
        this.targetPitch = (float) -(Math.toDegrees(Math.atan2(dy, horizontal)));
    }

    private net.minecraft.entity.Entity findPlayer(MinecraftClient client, String who) {
        if (client.world == null)
            return null;
        for (net.minecraft.client.network.AbstractClientPlayerEntity other : client.world.getPlayers()) {
            if (other == client.player)
                continue;
            if (other.getName().getString().equalsIgnoreCase(who)
                    || other.getUuid().toString().equalsIgnoreCase(who)) {
                return other;
            }
        }
        return null;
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
