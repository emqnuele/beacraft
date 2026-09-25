package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProtectedBlocksTest {

    private static final ProtectedBlocks DEFAULT = new ProtectedBlocks(ProtectedBlocks.DEFAULTS);

    @Test
    @DisplayName("what people build to use is kept: by tag, by id and by suffix")
    void theDefaults() {
        assertTrue(DEFAULT.protects("oak_door", Set.of("minecraft:doors", "minecraft:wooden_doors")::contains));
        assertTrue(DEFAULT.protects("chest", t -> false));
        assertTrue(DEFAULT.protects("red_stained_glass_pane", t -> false));
        assertTrue(DEFAULT.protects("soul_wall_torch", t -> false));
        assertTrue(DEFAULT.protects("crafting_table", t -> false));
    }

    @Test
    @DisplayName("terrain is not: stone, dirt and logs still make way for a path")
    void terrainIsFair() {
        for (String id : List.of("stone", "dirt", "oak_log", "cobblestone", "sand", "glowstone")) {
            assertFalse(DEFAULT.protects(id, t -> false), id);
        }
    }

    @Test
    @DisplayName("an owner's list is read as written, with or without the namespace")
    void ownList() {
        ProtectedBlocks own = new ProtectedBlocks(List.of("minecraft:oak_planks", "#logs", " *_WOOL "));
        assertTrue(own.protects("oak_planks", t -> false));
        assertTrue(own.protects("birch_log", "minecraft:logs"::equals));
        assertTrue(own.protects("red_wool", t -> false));
        assertFalse(own.protects("chest", t -> false));
    }
}
