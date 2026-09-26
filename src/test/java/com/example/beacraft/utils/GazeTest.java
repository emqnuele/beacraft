package com.example.beacraft.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class GazeTest {

    /** Ticks an eased turn takes to come within the on-target tolerance. */
    private static int ticksToTurn(float from, float to) {
        float angle = from;
        for (int tick = 1; tick <= 200; tick++) {
            angle = Gaze.step(angle, to);
            if (Math.abs(Mth.wrapDegrees(to - angle)) <= Gaze.ON_TARGET) {
                return tick;
            }
        }
        return Integer.MAX_VALUE;
    }

    @Test
    @DisplayName("a quarter turn takes about three quarters of a second, not one tick")
    void quarterTurn() {
        int ticks = ticksToTurn(0.0f, 90.0f);
        assertTrue(ticks >= 8 && ticks <= 16, "90 degrees in " + ticks + " ticks");
    }

    @Test
    @DisplayName("it eases: the middle of a turn is faster than its end")
    void eases() {
        float first = Gaze.step(0.0f, 90.0f);
        float nearEnd = Gaze.step(80.0f, 90.0f) - 80.0f;
        assertTrue(first > nearEnd, "first step " + first + ", step near the end " + nearEnd);
    }

    @Test
    @DisplayName("no single tick snaps further than the fastest a head turns")
    void neverSnaps() {
        assertTrue(Math.abs(Gaze.step(0.0f, 179.0f)) <= Gaze.MAX_STEP + 1e-4f);
    }

    @Test
    @DisplayName("it arrives exactly, instead of creeping forever")
    void arrives() {
        float angle = 0.0f;
        for (int tick = 0; tick < 100; tick++) {
            angle = Gaze.step(angle, 37.5f);
        }
        assertEquals(37.5f, angle, 1e-4f);
    }

    @Test
    @DisplayName("takes the short way round across the wrap")
    void shortWay() {
        assertTrue(Gaze.step(170.0f, -170.0f) > 170.0f);
    }

    @Test
    @DisplayName("angles to a point are the game's: south is yaw 0, up is negative pitch")
    void angles() {
        float[] south = Gaze.anglesTo(Vec3.ZERO, new Vec3(0, 0, 5));
        assertEquals(0.0f, Mth.wrapDegrees(south[0]), 1e-3f);
        assertEquals(0.0f, south[1], 1e-3f);
        float[] up = Gaze.anglesTo(Vec3.ZERO, new Vec3(0, 5, 5));
        assertEquals(-45.0f, up[1], 1e-3f);
    }

    @Test
    @DisplayName("the sway is slow, small and zero on average: a drift, never a shake")
    void sway() {
        float amplitude = 0.8f;
        double sumYaw = 0;
        double sumPitch = 0;
        float maxJump = 0;
        float[] last = Gaze.sway(0, amplitude);
        int ticks = 20 * 600;
        for (int tick = 1; tick <= ticks; tick++) {
            float[] now = Gaze.sway(tick / 20.0, amplitude);
            assertTrue(Math.abs(now[0]) <= amplitude + 1e-4f && Math.abs(now[1]) <= amplitude + 1e-4f);
            maxJump = Math.max(maxJump, Math.max(Math.abs(now[0] - last[0]), Math.abs(now[1] - last[1])));
            sumYaw += now[0];
            sumPitch += now[1];
            last = now;
        }
        assertTrue(Math.abs(sumYaw / ticks) < 0.01 && Math.abs(sumPitch / ticks) < 0.01, "it drifts off");
        // a tenth of a degree a tick at most: faster than that reads as a trembling hand
        assertTrue(maxJump < 0.1f, "a jump of " + maxJump + " degrees in one tick is a shake");
        assertTrue(maxJump > 0.0f, "it never moves");
    }

    @Test
    @DisplayName("no sway at all when it is switched off")
    void swayOff() {
        float[] t = Gaze.sway(12.3, 0.0f);
        assertEquals(0.0f, t[0], 0.0f);
        assertEquals(0.0f, t[1], 0.0f);
    }
}
