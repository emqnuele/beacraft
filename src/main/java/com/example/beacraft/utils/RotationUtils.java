package com.example.beacraft.utils;

import net.minecraft.util.math.MathHelper;

public class RotationUtils {

    /**
     * Smoothly rotates the current angle towards the target angle.
     * Handles the 360 degree wrapping correctly.
     *
     * @param current  The current angle (degrees)
     * @param target   The target angle (degrees)
     * @param maxDelta The maximum change allowed per tick (speed)
     * @return The new angle
     */
    public static float smoothAngle(float current, float target, float maxDelta) {
        float delta = MathHelper.wrapDegrees(target - current);
        if (delta > maxDelta) {
            delta = maxDelta;
        }
        if (delta < -maxDelta) {
            delta = -maxDelta;
        }
        return current + delta;
    }

    /**
     * Checks if two angles are close enough.
     */
    public static boolean isAngleClose(float current, float target, float tolerance) {
        float delta = MathHelper.abs(MathHelper.wrapDegrees(target - current));
        return delta <= tolerance;
    }

    /**
     * Calculates the Yaw needed to look at a target from a source.
     */
    public static float calculateYaw(double startX, double startZ, double targetX, double targetZ) {
        double dx = targetX - startX;
        double dz = targetZ - startZ;
        return (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
    }
}
