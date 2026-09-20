package com.example.beacraft.utils;

/**
 * Where the head should be pointing while the body is on the move.
 *
 * <p>Baritone walks with {@code freeLook} on, which means it never turns the
 * head: left alone it will happily walk backwards. The head is ours to turn,
 * which is the point — this is what keeps Bea looking like a person rather than
 * a bot strafing down a corridor.
 */
public final class LookController {

    /** Below this the body is not travelling: it is mining, placing, or nudging. */
    public static final double MIN_SPEED = 0.05;

    private LookController() {
    }

    /**
     * @param maxDelta degrees of turn allowed this tick
     * @return the yaw to be at now, or {@code currentYaw} if there is no travel
     *     to face — while a block is being broken or placed the rotation belongs
     *     to whoever is doing that, and we must not fight them for it
     */
    public static float steerYaw(float currentYaw, double motionX, double motionZ, float maxDelta) {
        if (motionX * motionX + motionZ * motionZ < MIN_SPEED * MIN_SPEED) {
            return currentYaw;
        }
        float travelling = RotationUtils.calculateYaw(0.0, 0.0, motionX, motionZ);
        return RotationUtils.smoothAngle(currentYaw, travelling, maxDelta);
    }
}
