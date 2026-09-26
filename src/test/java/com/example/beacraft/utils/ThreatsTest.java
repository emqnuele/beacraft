package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThreatsTest {

    @Test
    @DisplayName("a mob that hits her is fought at once")
    void mobsAreFought() {
        Threats t = new Threats();
        t.hit(7, 0);
        assertTrue(t.shouldEngage(7, false, 0));
        assertEquals("", t.whyNot(7, false, 0));
    }

    @Test
    @DisplayName("a player is fought only after three hits within ten seconds")
    void playersNeedRepeatedHits() {
        Threats t = new Threats();
        t.hit(3, 0);
        assertFalse(t.shouldEngage(3, true, 0));
        t.hit(3, 1_000);
        assertFalse(t.shouldEngage(3, true, 1_000));
        t.hit(3, 2_000);
        assertTrue(t.shouldEngage(3, true, 2_000));
        // the first hit falls out of the window
        assertFalse(t.shouldEngage(3, true, 10_500));
    }

    @Test
    @DisplayName("one blow seen twice (hurt flash, then health) counts once")
    void oneBlowCountsOnce() {
        Threats t = new Threats();
        t.hit(3, 0);
        t.hit(3, 50);
        t.hit(3, 1_000);
        assertFalse(t.shouldEngage(3, true, 1_000));
    }

    @Test
    @DisplayName("a fight that went nowhere leaves that attacker alone for thirty seconds")
    void cooldown() {
        Threats t = new Threats();
        t.hit(9, 0);
        t.fightEnded(9, false, 1_000);
        t.hit(9, 2_000);
        assertFalse(t.shouldEngage(9, false, 2_000));
        assertTrue(t.whyNot(9, false, 2_000).contains("left alone"));
        assertTrue(t.shouldEngage(9, false, 1_000 + Threats.COOLDOWN_MS + 1));
    }

    @Test
    @DisplayName("a fight that ended it clears the record")
    void ended() {
        Threats t = new Threats();
        t.fightEnded(9, false, 0);
        t.fightEnded(9, true, 1);
        assertTrue(t.shouldEngage(9, false, 2));
    }
}
