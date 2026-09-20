package com.example.beacraft.utils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProgressWatchTest {

    private static final int PATIENCE = 40;
    private static final double MIN_IMPROVEMENT = 0.25;

    private static ProgressWatch watch() {
        return new ProgressWatch(PATIENCE, MIN_IMPROVEMENT);
    }

    @Test
    @DisplayName("says nothing while the target is getting closer")
    void staysQuietWhileClosing() {
        ProgressWatch watch = watch();
        for (double distance = 20.0; distance > 1.0; distance -= 0.12) {
            assertFalse(watch.tick(distance), "gave up at " + distance + " blocks out while still closing");
        }
    }

    @Test
    @DisplayName("the reported bug: moving back and forth without ever arriving")
    void catchesOscillation() {
        // this is what the player does when the node is never registered as reached:
        // the walk key flickers, the body rocks, and the distance goes nowhere
        ProgressWatch watch = watch();
        boolean gaveUp = false;
        for (int tick = 0; tick < 200 && !gaveUp; tick++) {
            gaveUp = watch.tick(4.0 + Math.sin(tick / 3.0) * 0.4);
        }
        assertTrue(gaveUp, "rocked in place for two hundred ticks and never noticed");
    }

    @Test
    @DisplayName("notices standing perfectly still as well")
    void catchesStandingStill() {
        ProgressWatch watch = watch();
        boolean gaveUp = false;
        for (int tick = 0; tick < 200 && !gaveUp; tick++) {
            gaveUp = watch.tick(7.0);
        }
        assertTrue(gaveUp, "never noticed it was pinned against a wall");
    }

    @Test
    @DisplayName("is patient enough to let a real turn happen")
    void allowsTimeToTurnAround() {
        // turning 180 degrees at twelve degrees a tick takes fifteen ticks with no
        // ground covered; that must not count as being stuck
        ProgressWatch watch = watch();
        for (int tick = 0; tick < 15; tick++) {
            assertFalse(watch.tick(9.0), "lost patience after " + tick + " ticks of turning");
        }
    }

    @Test
    @DisplayName("forgives the old stall once real progress resumes")
    void forgivesOnceMoving() {
        ProgressWatch watch = watch();
        for (int tick = 0; tick < 30; tick++) {
            watch.tick(5.0);
        }
        assertFalse(watch.tick(3.0), "counted a stall that the body already walked out of");
        for (int tick = 0; tick < 30; tick++) {
            assertFalse(watch.tick(3.0 - tick * 0.1), "gave up while closing again");
        }
    }
}
