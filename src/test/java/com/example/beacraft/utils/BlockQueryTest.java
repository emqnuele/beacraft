package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlockQueryTest {

    @Test
    @DisplayName("an exact id is that block and its deepslate twin, nothing else")
    void exact() {
        String q = BlockQuery.normalize("minecraft:Iron Ore");
        assertEquals("iron_ore", q);
        assertEquals(BlockQuery.Mode.EXACT, BlockQuery.mode(q, true));
        assertTrue(BlockQuery.exact("iron_ore", q));
        assertTrue(BlockQuery.exact("deepslate_iron_ore", q));
        assertFalse(BlockQuery.exact("diamond_ore", q));
        assertFalse(BlockQuery.exact("stone", "redstone_ore"));
    }

    @Test
    @DisplayName("family words stay families, a partial name stays partial")
    void families() {
        assertEquals(BlockQuery.Mode.FAMILY, BlockQuery.mode("log", false));
        assertEquals(BlockQuery.Mode.FAMILY, BlockQuery.mode("stone", true));
        assertEquals(BlockQuery.Mode.PARTIAL, BlockQuery.mode("diamond", false));
    }
}
