package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HurtsTest {

    private static Hurts<String> at(float health) {
        Hurts<String> h = new Hurts<>();
        h.reset(health);
        return h;
    }

    @Test
    @DisplayName("a blow is told once: the damage event, then the health a tick later")
    void eventThenHealth() {
        Hurts<String> h = at(20);
        assertTrue(h.tick("zombie", 20).isEmpty());
        List<Hurts.Hit<String>> hits = h.tick(null, 17);
        assertEquals(1, hits.size());
        assertEquals("zombie", hits.get(0).source());
        assertEquals(3f, hits.get(0).damage());
        assertEquals(17f, hits.get(0).health());
        for (int i = 0; i < 10; i++) {
            assertTrue(h.tick(null, 17).isEmpty());
        }
    }

    @Test
    @DisplayName("the event and the health in the same tick")
    void sameTick() {
        Hurts<String> h = at(20);
        List<Hurts.Hit<String>> hits = h.tick("fall", 14);
        assertEquals(1, hits.size());
        assertEquals("fall", hits.get(0).source());
        assertEquals(6f, hits.get(0).damage());
    }

    @Test
    @DisplayName("a health drop waits for the event that explains it")
    void healthThenEvent() {
        Hurts<String> h = at(20);
        assertTrue(h.tick(null, 18).isEmpty());
        List<Hurts.Hit<String>> hits = h.tick("lava", 18);
        assertEquals(1, hits.size());
        assertEquals("lava", hits.get(0).source());
        assertEquals(2f, hits.get(0).damage());
    }

    @Test
    @DisplayName("a health drop nothing explains stays unexplained: nobody is blamed")
    void unexplained() {
        Hurts<String> h = at(20);
        List<Hurts.Hit<String>> hits = List.of();
        for (int i = 0; i <= Hurts.WAIT_TICKS + 1 && hits.isEmpty(); i++) {
            hits = h.tick(null, 19);
        }
        assertEquals(1, hits.size());
        assertNull(hits.get(0).source());
        assertFalse(hits.get(0).explained());
        assertEquals(1f, hits.get(0).damage());
    }

    @Test
    @DisplayName("a blow that costs no health (a shield, absorption) is still told, as nothing lost")
    void blowWithoutDamage() {
        Hurts<String> h = at(20);
        List<Hurts.Hit<String>> hits = h.tick("skeleton", 20);
        for (int i = 0; i <= Hurts.WAIT_TICKS && hits.isEmpty(); i++) {
            hits = h.tick(null, 20);
        }
        assertEquals(1, hits.size());
        assertEquals("skeleton", hits.get(0).source());
        assertEquals(0f, hits.get(0).damage());
    }

    @Test
    @DisplayName("two blows in a row are two hits, each with its own cause")
    void twoBlows() {
        Hurts<String> h = at(20);
        assertTrue(h.tick("cactus", 20).isEmpty());
        List<Hurts.Hit<String>> hits = h.tick("marco", 19);
        assertEquals(2, hits.size());
        assertEquals("cactus", hits.get(0).source());
        assertEquals("marco", hits.get(1).source());
    }

    @Test
    @DisplayName("healing does not count as damage")
    void healing() {
        Hurts<String> h = at(10);
        for (int i = 0; i < 10; i++) {
            assertTrue(h.tick(null, 10 + i).isEmpty());
        }
    }

    @Test
    @DisplayName("the killing blow is told at once")
    void death() {
        Hurts<String> h = at(4);
        assertTrue(h.tick("creeper", 4).isEmpty());
        List<Hurts.Hit<String>> hits = h.tick(null, 0);
        assertEquals("creeper", hits.get(0).source());
        assertEquals(4f, hits.get(0).damage());
    }
}
