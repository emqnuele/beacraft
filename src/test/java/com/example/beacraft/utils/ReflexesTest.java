package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReflexesTest {

    @Test
    @DisplayName("idle, she eats at 14 food and not at 15")
    void idleEating() {
        assertTrue(Reflexes.shouldEat(14, 20.0f, true));
        assertFalse(Reflexes.shouldEat(15, 20.0f, true));
    }

    @Test
    @DisplayName("busy, only hurt and hungry is reason enough to stop and eat")
    void busyEating() {
        assertFalse(Reflexes.shouldEat(10, 20.0f, false));
        assertTrue(Reflexes.shouldEat(19, 9.0f, false));
        assertFalse(Reflexes.shouldEat(20, 9.0f, false));
    }

    @Test
    @DisplayName("food that hurts is never picked on her own")
    void bannedFood() {
        assertTrue(Reflexes.isBannedFood("minecraft:rotten_flesh"));
        assertTrue(Reflexes.isBannedFood("chicken"));
        assertFalse(Reflexes.isBannedFood("minecraft:cooked_chicken"));
        assertFalse(Reflexes.isBannedFood("bread"));
    }

    @Test
    @DisplayName("she runs below three hearts with nothing to fight with, never with a sword")
    void fleeing() {
        assertTrue(Reflexes.shouldFlee(5.0f, false));
        assertFalse(Reflexes.shouldFlee(5.0f, true));
        assertFalse(Reflexes.shouldFlee(6.0f, false));
        assertTrue(Reflexes.isWeapon("minecraft:stone_sword"));
        assertTrue(Reflexes.isWeapon("iron_axe"));
        assertFalse(Reflexes.isWeapon("stone_pickaxe"));
    }
}
