package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThingQueryTest {

    @Test
    @DisplayName("a plural is the creature or the item: sheep, wolves, bones, foxes")
    void plurals() {
        assertTrue(ThingQuery.matches("sheep", "sheep", true));
        assertTrue(ThingQuery.matches("wolf", "wolves", true));
        assertTrue(ThingQuery.matches("skeleton", "Skeletons", true));
        assertTrue(ThingQuery.matches("fox", "foxes", true));
        assertTrue(ThingQuery.itemMatches("bone", "bones", true));
        assertTrue(ThingQuery.matches("cow", "minecraft:cow", true));
    }

    @Test
    @DisplayName("an exact name is only that kind: a zombie is not a zombie horse")
    void exactStaysExact() {
        assertTrue(ThingQuery.namesExactly(List.of("zombie", "zombie_horse"), "zombies"));
        assertTrue(ThingQuery.matches("zombie", "zombie", true));
        assertFalse(ThingQuery.matches("zombie_horse", "zombie", true));
    }

    @Test
    @DisplayName("a piece of a name matches when no kind has that exact name")
    void partial() {
        assertFalse(ThingQuery.namesExactly(List.of("iron_ingot", "raw_iron"), "iron"));
        assertTrue(ThingQuery.itemMatches("iron_ingot", "iron", false));
        assertTrue(ThingQuery.itemMatches("raw_iron", "iron", false));
        assertFalse(ThingQuery.matches("fox", "ox", false));
    }

    @Test
    @DisplayName("group words: animals, mobs, players, items")
    void groups() {
        assertEquals(ThingQuery.Group.ANIMALS, ThingQuery.group("animals"));
        assertEquals(ThingQuery.Group.MONSTERS, ThingQuery.group("Mobs"));
        assertEquals(ThingQuery.Group.PLAYERS, ThingQuery.group("players"));
        assertEquals(ThingQuery.Group.ITEMS, ThingQuery.group("drops"));
        assertEquals(ThingQuery.Group.NONE, ThingQuery.group("sheep"));
    }

    @Test
    @DisplayName("a player or a name tag answers to its name in any case")
    void names() {
        assertTrue(ThingQuery.nameMatches("TommyCommandos", "tommycommandos"));
        assertTrue(ThingQuery.nameMatches("Mr Fluffy", "mr_fluffy"));
        assertFalse(ThingQuery.nameMatches("Scopa", "sheep"));
        assertFalse(ThingQuery.nameMatches("", "sheep"));
    }
}
