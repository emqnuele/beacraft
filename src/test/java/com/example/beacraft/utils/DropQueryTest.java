package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DropQueryTest {

    @Test
    @DisplayName("a block counts as itself, its deepslate twin and what it drops")
    void exactAndDrops() {
        assertTrue(DropQuery.counts("oak_log", "oak_log"));
        assertTrue(DropQuery.counts("minecraft:cobblestone", "stone"));
        assertTrue(DropQuery.counts("raw_iron", "iron_ore"));
        assertTrue(DropQuery.counts("raw_iron", "deepslate_iron_ore"));
        assertTrue(DropQuery.counts("deepslate_iron_ore", "iron_ore"));
        assertTrue(DropQuery.counts("dirt", "grass_block"));
        assertTrue(DropQuery.counts("coal", "coal_ore"));
        assertTrue(DropQuery.counts("oak_log", "oak_logs"));
    }

    @Test
    @DisplayName("a piece of a name is never enough: stone is not redstone, iron ore is not an iron pickaxe")
    void noSubstrings() {
        assertFalse(DropQuery.counts("redstone", "stone"));
        assertFalse(DropQuery.counts("stone_pickaxe", "stone"));
        assertFalse(DropQuery.counts("iron_pickaxe", "iron_ore"));
        assertFalse(DropQuery.counts("iron_ingot", "iron_ore"));
        assertFalse(DropQuery.counts("oak_sapling", "oak_log"));
        assertFalse(DropQuery.counts("stick", "oak_leaves"));
    }

    @Test
    @DisplayName("a family word counts what the whole family mines into")
    void families() {
        assertTrue(DropQuery.counts("birch_log", "log"));
        assertTrue(DropQuery.counts("crimson_stem", "wood"));
        assertTrue(DropQuery.counts("granite", "stone"));
        assertTrue(DropQuery.counts("cobbled_deepslate", "stone"));
        assertTrue(DropQuery.counts("raw_copper", "ore"));
        assertTrue(DropQuery.counts("diamond", "ores"));
        assertTrue(DropQuery.counts("dirt", "grass"));
        assertFalse(DropQuery.counts("redstone_block", "ore"));
        assertFalse(DropQuery.counts("stone_sword", "stone"));
    }
}
