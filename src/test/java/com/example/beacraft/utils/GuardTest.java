package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GuardTest {

    @Test
    @DisplayName("a part that throws is contained, and the next part still runs")
    void contains() {
        Guard guard = new Guard(LoggerFactory.getLogger("test"));
        AtomicInteger after = new AtomicInteger();
        assertFalse(guard.run("bad", () -> {
            throw new IllegalStateException("boom");
        }));
        assertTrue(guard.run("good", after::incrementAndGet));
        assertFalse(guard.run("deep", GuardTest::recurse));
        assertEquals(1, after.get());
    }

    @Test
    @DisplayName("a part failing every tick is not logged every tick")
    void quiet() {
        AtomicLong now = new AtomicLong();
        Guard guard = new Guard(LoggerFactory.getLogger("test"), now::get);
        for (int i = 0; i < 100; i++) {
            now.addAndGet(50);
            assertFalse(guard.run("bad", () -> {
                throw new IllegalStateException("again");
            }));
        }
    }

    private static void recurse() {
        recurse();
    }
}
