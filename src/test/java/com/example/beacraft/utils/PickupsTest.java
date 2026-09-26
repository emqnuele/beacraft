package com.example.beacraft.utils;

import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PickupsTest {

    // a player standing in (0, 0, 0), and a dropped item (0.25 wide and tall) resting at x, y, z
    private static final AABB BODY = new AABB(0.2, 0.0, 0.2, 0.8, 1.8, 0.8);

    private static AABB item(double x, double y, double z) {
        return new AABB(x - 0.125, y, z - 0.125, x + 0.125, y + 0.25, z + 0.125);
    }

    @Test
    @DisplayName("a drop at her feet is hers")
    void atHerFeet() {
        assertTrue(Pickups.touches(BODY, item(0.5, 0.0, 0.5)));
    }

    @Test
    @DisplayName("a drop a block and a half away on her level is still hers")
    void aStepAway() {
        assertTrue(Pickups.touches(BODY, item(1.8, 0.0, 0.5)));
        assertFalse(Pickups.touches(BODY, item(2.0, 0.0, 0.5)));
    }

    @Test
    @DisplayName("a drop in a hole one block down is not, however close: she has to get in")
    void oneDownInAHole() {
        assertFalse(Pickups.touches(BODY, item(1.1, -1.0, 0.5)));
        assertFalse(Pickups.touches(BODY, item(0.5, -1.0, 0.5)));
    }

    @Test
    @DisplayName("half a block of margin up and down, as vanilla grows the box")
    void verticalMargin() {
        assertTrue(Pickups.touches(BODY, item(0.5, -0.7, 0.5)));
        assertFalse(Pickups.touches(BODY, item(0.5, -0.8, 0.5)));
        assertTrue(Pickups.touches(BODY, item(0.5, 2.25, 0.5)));
        assertFalse(Pickups.touches(BODY, item(0.5, 2.35, 0.5)));
    }
}
