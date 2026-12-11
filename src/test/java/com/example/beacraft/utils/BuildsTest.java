package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildsTest {

    /** Blocks by id; markers, her own blocks and grown leaves as sets. Everything else is air. */
    private static final class World implements Builds.World {
        final Map<BlockPos, String> ids = new HashMap<>();
        final Set<BlockPos> markers = new HashSet<>();
        final Set<BlockPos> hers = new HashSet<>();
        final Set<BlockPos> leaves = new HashSet<>();

        World put(String id, BlockPos... at) {
            for (BlockPos p : at) {
                ids.put(p, id);
            }
            return this;
        }

        World marker(String id, BlockPos at) {
            ids.put(at, id);
            markers.add(at);
            return this;
        }

        /** A trunk of oak at (x, 0..h-1, z) with grown leaves round its top. */
        List<BlockPos> tree(int x, int z, int h) {
            List<BlockPos> logs = new ArrayList<>();
            for (int y = 0; y < h; y++) {
                logs.add(new BlockPos(x, y, z));
                ids.put(new BlockPos(x, y, z), "oak_log");
            }
            leaves.add(new BlockPos(x + 1, h - 1, z));
            leaves.add(new BlockPos(x, h, z));
            return logs;
        }

        @Override
        public String id(BlockPos pos) {
            return ids.getOrDefault(pos, "air");
        }

        @Override
        public boolean marker(BlockPos pos) {
            return markers.contains(pos);
        }

        @Override
        public boolean hers(BlockPos pos) {
            return hers.contains(pos);
        }

        @Override
        public boolean grownLeaves(BlockPos pos) {
            return leaves.contains(pos);
        }
    }

    @Test
    @DisplayName("a tree in the open is hers to cut")
    void aTreeInTheOpen() {
        World w = new World();
        List<BlockPos> tree = w.tree(0, 0, 5);
        assertNull(Builds.whose(tree.get(0), tree, w));
        assertEquals(tree, Builds.fair(tree, w));
    }

    @Test
    @DisplayName("stripped logs and wood with bark all round were worked by a hand")
    void workedWood() {
        World w = new World().put("stripped_spruce_log", new BlockPos(0, 0, 0)).put("oak_wood", new BlockPos(2, 0, 0))
                .put("crimson_hyphae", new BlockPos(4, 0, 0));
        assertNotNull(Builds.whose(new BlockPos(0, 0, 0), List.of(new BlockPos(0, 0, 0)), w));
        assertNotNull(Builds.whose(new BlockPos(2, 0, 0), List.of(new BlockPos(2, 0, 0)), w));
        assertNotNull(Builds.whose(new BlockPos(4, 0, 0), List.of(new BlockPos(4, 0, 0)), w));
        assertFalse(Builds.worked("oak_log"));
        assertFalse(Builds.worked("oak_planks"));
    }

    @Test
    @DisplayName("a tree beside someone's door is part of their place, and says whose door")
    void aTreeBesideADoor() {
        World w = new World();
        List<BlockPos> tree = w.tree(0, 0, 5);
        w.marker("oak_door", new BlockPos(4, 0, 2));
        String why = Builds.whose(tree.get(0), tree, w);
        assertNotNull(why);
        assertTrue(why.contains("oak_door at (4, 0, 2)"), why);
    }

    @Test
    @DisplayName("past a house's reach the door does not matter")
    void farFromTheDoor() {
        World w = new World();
        List<BlockPos> tree = w.tree(0, 0, 5);
        w.marker("chest", new BlockPos(Builds.REACH_XZ + 1, 0, 0));
        assertNull(Builds.whose(tree.get(0), tree, w));
    }

    @Test
    @DisplayName("her own table by a tree does not make it someone's")
    void herOwnTable() {
        World w = new World();
        List<BlockPos> tree = w.tree(0, 0, 5);
        BlockPos table = new BlockPos(2, 0, 0);
        w.marker("crafting_table", table);
        w.hers.add(table);
        assertNull(Builds.whose(tree.get(0), tree, w));
        assertNull(Builds.someones(table, w), "and she may take her table up again");
    }

    @Test
    @DisplayName("a column of logs with no leaf that grew is a beam of a house")
    void logsWithoutLeaves() {
        World w = new World();
        List<BlockPos> beam = List.of(new BlockPos(0, 0, 0), new BlockPos(0, 1, 0), new BlockPos(0, 2, 0));
        for (BlockPos p : beam) {
            w.put("oak_log", p);
        }
        assertNotNull(Builds.whose(beam.get(0), beam, w));
        // a mushroom never had leaves: its stem is fair
        w.put("mushroom_stem", new BlockPos(5, 0, 5));
        assertFalse(Builds.trunk("mushroom_stem"));
        assertNull(Builds.whose(new BlockPos(5, 0, 5), List.of(new BlockPos(5, 0, 5)), w));
    }

    @Test
    @DisplayName("of a tree that grew into a porch, only what the house reaches is left")
    void fairPartOfATree() {
        World w = new World();
        List<BlockPos> tree = w.tree(0, 0, 12);
        // a lantern hangs at the height of the bottom logs, the house is below the crown
        w.marker("lantern", new BlockPos(1, -2, 0));
        List<BlockPos> fair = Builds.fair(tree, w);
        assertFalse(fair.contains(new BlockPos(0, 0, 0)));
        assertTrue(fair.contains(new BlockPos(0, 11, 0)));
        assertEquals(12 - (Builds.REACH_Y - 1), fair.size());
    }

    @Test
    @DisplayName("ore by someone's chest underground is theirs; a torch on the wall is not a home")
    void oreAndTorches() {
        World w = new World().put("iron_ore", new BlockPos(0, -30, 0)).put("wall_torch", new BlockPos(1, -30, 0));
        assertNull(Builds.someones(new BlockPos(0, -30, 0), w));
        w.marker("chest", new BlockPos(0, -31, 3));
        assertNotNull(Builds.someones(new BlockPos(0, -30, 0), w));
    }
}
