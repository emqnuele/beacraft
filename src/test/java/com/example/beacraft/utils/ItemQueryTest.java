package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemQueryTest {

    @Test
    @DisplayName("the reported bug: stone means stone, not the pickaxe, the sword or cobblestone")
    void stoneIsOnlyStone() {
        assertTrue(ItemQuery.matches("minecraft:stone", "stone"));
        assertFalse(ItemQuery.matches("minecraft:stone_pickaxe", "stone"));
        assertFalse(ItemQuery.matches("minecraft:stone_sword", "stone"));
        assertFalse(ItemQuery.matches("minecraft:cobblestone", "stone"));
        assertFalse(ItemQuery.matches("minecraft:stone_bricks", "stone"));
    }

    @Test
    @DisplayName("an exact id matches with or without the namespace, in any case")
    void exactIds() {
        assertTrue(ItemQuery.matches("minecraft:oak_log", "oak_log"));
        assertTrue(ItemQuery.matches("oak_log", "minecraft:oak_log"));
        assertTrue(ItemQuery.matches("minecraft:oak_log", "Oak Log"));
        assertTrue(ItemQuery.matches("minecraft:stick", "sticks"));
    }

    @Test
    @DisplayName("family words cover the family and nothing else")
    void families() {
        assertTrue(ItemQuery.matches("minecraft:birch_log", "log"));
        assertTrue(ItemQuery.matches("minecraft:stripped_oak_log", "logs"));
        assertTrue(ItemQuery.matches("minecraft:crimson_stem", "log"));
        assertFalse(ItemQuery.matches("minecraft:oak_planks", "log"));
        assertTrue(ItemQuery.matches("minecraft:spruce_planks", "planks"));
        assertTrue(ItemQuery.matches("minecraft:red_wool", "wool"));
        assertTrue(ItemQuery.matches("minecraft:cobblestone", "cobble"));
        assertFalse(ItemQuery.matches("minecraft:cobbled_deepslate", "cobble"));
    }

    @Test
    @DisplayName("no substring fallback: a partial word matches nothing")
    void noSubstrings() {
        assertFalse(ItemQuery.matches("minecraft:iron_ingot", "iron"));
        assertFalse(ItemQuery.matches("minecraft:oak_log", "oak"));
        assertFalse(ItemQuery.matches("minecraft:diamond", ""));
    }

    @Test
    @DisplayName("tools and armour answer only to their exact name")
    void equipmentIsExact() {
        assertTrue(ItemQuery.isEquipment("minecraft:wooden_axe"));
        assertTrue(ItemQuery.isEquipment("minecraft:iron_chestplate"));
        assertTrue(ItemQuery.isEquipment("shield"));
        assertFalse(ItemQuery.isEquipment("minecraft:oak_log"));
        assertFalse(ItemQuery.matches("minecraft:wooden_axe", "wood"));
        assertTrue(ItemQuery.matches("minecraft:wooden_axe", "wooden_axe"));
    }
}
