package com.example.beacraft.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.util.Mth;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LookControllerTest {

    private static final float SPEED = 12.0f;

    /** Walk in this direction until the head settles, and report where it ended up. */
    private static float settle(float startYaw, double motionX, double motionZ) {
        float yaw = startYaw;
        for (int tick = 0; tick < 200; tick++) {
            yaw = LookController.steerYaw(yaw, motionX, motionZ, SPEED);
        }
        return Mth.wrapDegrees(yaw);
    }

    @Test
    @DisplayName("walking backwards turns the head around to face the way it is going")
    void turnsAroundWhenWalkingBackwards() {
        // facing south (yaw 0) and moving north: the reported bug was that it
        // simply walked backwards without ever turning
        assertEquals(180.0f, Math.abs(settle(0.0f, 0.0, -0.13)), 1.0f);
    }

    @Test
    @DisplayName("faces the direction of travel for each compass point")
    void facesTheDirectionOfTravel() {
        assertEquals(0.0f, settle(0.0f, 0.0, 0.13), 1.0f, "south");
        assertEquals(-90.0f, settle(0.0f, 0.13, 0.0), 1.0f, "east");
        assertEquals(90.0f, settle(0.0f, -0.13, 0.0), 1.0f, "west");
    }

    @Test
    @DisplayName("turns no faster than it is allowed to")
    void turnsGradually() {
        float afterOneTick = LookController.steerYaw(0.0f, 0.0, -0.13, SPEED);
        assertTrue(Math.abs(Mth.wrapDegrees(afterOneTick)) <= SPEED + 0.001f,
                "snapped " + afterOneTick + " degrees in one tick");
        assertTrue(Math.abs(Mth.wrapDegrees(afterOneTick)) > 0.0f, "did not turn at all");
    }

    @Test
    @DisplayName("takes the short way round instead of unwinding the long way")
    void turnsTheShortWay() {
        // at yaw 170, travelling north and slightly east, which is yaw -170:
        // twenty degrees away across the wrap, not three hundred and forty back
        float next = LookController.steerYaw(170.0f, 0.023, -0.128, SPEED);
        assertTrue(next > 170.0f, "went the long way round: " + next);
    }

    @Test
    @DisplayName("leaves the head alone when the body is not really moving")
    void ignoresStandingStill() {
        // mining or placing: Baritone points the head at the block, and we must not fight it
        assertEquals(42.0f, LookController.steerYaw(42.0f, 0.001, -0.002, SPEED), 0.0001f);
    }
}
