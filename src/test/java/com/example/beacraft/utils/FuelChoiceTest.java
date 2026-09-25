package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FuelChoiceTest {

    // burn ticks from FuelValues.vanillaBurnTimes in 26.2
    private static final FuelChoice.Option COAL = new FuelChoice.Option("coal", 5, 1600);
    private static final FuelChoice.Option PLANKS = new FuelChoice.Option("oak_planks", 10, 300);
    private static final FuelChoice.Option STICK = new FuelChoice.Option("stick", 1, 100);

    @Test
    @DisplayName("one raw iron burns a plank, not a whole coal")
    void leastWaste() {
        assertEquals(new FuelChoice.Pick("oak_planks", 1, 1), FuelChoice.choose(List.of(COAL, PLANKS), 1, 200));
    }

    @Test
    @DisplayName("eight smelts are exactly one coal")
    void exactCoal() {
        assertEquals(new FuelChoice.Pick("coal", 1, 8), FuelChoice.choose(List.of(PLANKS, COAL), 8, 200));
    }

    @Test
    @DisplayName("three smelts on planks take two of them (1.5 each)")
    void planksRoundUp() {
        assertEquals(new FuelChoice.Pick("oak_planks", 2, 3), FuelChoice.choose(List.of(PLANKS), 3, 200));
    }

    @Test
    @DisplayName("short of fuel: as many smelts as the longest-burning one covers")
    void notEnough() {
        FuelChoice.Option two = new FuelChoice.Option("oak_planks", 2, 300);
        assertEquals(new FuelChoice.Pick("oak_planks", 2, 3), FuelChoice.choose(List.of(two, STICK), 10, 200));
    }

    @Test
    @DisplayName("one stick is half a smelt: nothing to smelt with")
    void tooLittle() {
        assertNull(FuelChoice.choose(List.of(STICK), 1, 200));
        assertNull(FuelChoice.choose(List.of(), 1, 200));
    }
}
