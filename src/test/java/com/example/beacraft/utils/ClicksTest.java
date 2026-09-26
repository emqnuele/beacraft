package com.example.beacraft.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClicksTest {

    @AfterEach
    void restore() {
        Pace.set(Pace.HUMAN);
    }

    /** Ticks it takes to run everything queued, and the tick of each click. */
    private static List<Integer> run(Clicks clicks, List<Integer> clickedAt) {
        int tick = 0;
        List<Integer> at = new ArrayList<>();
        while (!clicks.idle() && tick < 10_000) {
            int before = clickedAt.size();
            clicks.tick();
            if (clickedAt.size() > before) {
                at.add(tick);
            }
            tick++;
        }
        return at;
    }

    @Test
    @DisplayName("one click at a time, with a human gap between two of them")
    void gaps() {
        Pace.set(Pace.HUMAN);
        List<Integer> clicked = new ArrayList<>();
        Clicks clicks = new Clicks();
        for (int i = 0; i < 6; i++) {
            clicks.then(() -> clicked.add(1));
        }
        List<Integer> at = run(clicks, clicked);
        assertEquals(6, at.size());
        for (int i = 1; i < at.size(); i++) {
            int gap = at.get(i) - at.get(i - 1);
            assertTrue(gap > Pace.HUMAN.clickMin() && gap <= Pace.HUMAN.clickMax() + 1, "gap of " + gap + " ticks");
        }
    }

    @Test
    @DisplayName("a look at a screen that just opened comes before the first click")
    void looksFirst() {
        Pace.set(Pace.HUMAN);
        List<Integer> clicked = new ArrayList<>();
        Clicks clicks = new Clicks();
        clicks.opened();
        clicks.then(() -> clicked.add(1));
        List<Integer> at = run(clicks, clicked);
        assertTrue(at.get(0) >= Pace.HUMAN.lookMin(), "first click at tick " + at.get(0));
    }

    @Test
    @DisplayName("looking costs nothing; a step can expand into clicks that run before the rest")
    void expands() {
        Pace.set(Pace.INSTANT);
        List<String> order = new ArrayList<>();
        Clicks clicks = new Clicks();
        clicks.then(() -> {
            clicks.now(() -> order.add("pick"), () -> order.add("drop"));
            return false;
        });
        clicks.then(() -> order.add("close"));
        run(clicks, new ArrayList<>(List.of()));
        assertEquals(List.of("pick", "drop", "close"), order);
    }

    @Test
    @DisplayName("idle only once the hand has come to rest after the last click")
    void restsAfterTheLastClick() {
        Pace.set(Pace.HUMAN);
        Clicks clicks = new Clicks();
        clicks.then(() -> true);
        clicks.tick();
        assertFalse(clicks.idle(), "idle in the same tick as a click");
    }

    @Test
    @DisplayName("instant pace clicks once a tick, with no gaps")
    void instant() {
        Pace.set(Pace.INSTANT);
        List<Integer> clicked = new ArrayList<>();
        Clicks clicks = new Clicks();
        for (int i = 0; i < 4; i++) {
            clicks.then(() -> clicked.add(1));
        }
        List<Integer> at = run(clicks, clicked);
        assertEquals(List.of(0, 1, 2, 3), at);
    }

    @Test
    @DisplayName("draws stay inside their range")
    void between() {
        Random r = new Random(7);
        for (int i = 0; i < 1000; i++) {
            int t = Pace.between(4, 8, r);
            assertTrue(t >= 4 && t <= 8);
        }
        assertEquals(3, Pace.between(3, 3, r));
    }

    @Test
    @DisplayName("a pace that goes backwards is refused")
    void badPace() {
        assertThrows(IllegalArgumentException.class, () -> new Pace.Speed(5, 4, 0, 0, 0, 0));
    }
}
