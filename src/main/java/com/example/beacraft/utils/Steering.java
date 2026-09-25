package com.example.beacraft.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Walking straight at a point a few blocks away, the way a player covers the
 * last metre to an item on the ground. No path: anything longer goes through
 * {@code MoveSkill}.
 */
public final class Steering {

    private static final float TURN_SPEED = 20.0f;
    // beyond this the body turns on the spot first, or it circles the point
    private static final float WALK_CONE = 45.0f;

    private Steering() {
    }

    public static void walkTowards(Minecraft client, Vec3 target) {
        Vec3 pos = client.player.position();
        double dx = target.x - pos.x;
        double dz = target.z - pos.z;
        float wanted = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float yaw = client.player.getYRot();
        client.player.setYRot(RotationUtils.smoothAngle(yaw, wanted, TURN_SPEED));
        client.player.setXRot(RotationUtils.smoothAngle(client.player.getXRot(), 30.0f, TURN_SPEED));
        boolean facing = Math.abs(Mth.wrapDegrees(wanted - yaw)) < WALK_CONE;
        client.options.keyUp.setDown(facing);
        client.options.keyJump.setDown(facing && client.player.horizontalCollision && client.player.onGround());
    }

    public static void release(Minecraft client) {
        client.options.keyUp.setDown(false);
        client.options.keyJump.setDown(false);
        client.options.keySprint.setDown(false);
    }

    /** Horizontal distance, which is what picking something up depends on. */
    public static double flatDistance(Vec3 a, Vec3 b) {
        double dx = a.x - b.x;
        double dz = a.z - b.z;
        return Math.sqrt(dx * dx + dz * dz);
    }
}
