package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VeinSearchTest {

    private static Set<BlockPos> trunk(int x, int z, int height) {
        Set<BlockPos> logs = new HashSet<>();
        for (int y = 0; y < height; y++) {
            logs.add(new BlockPos(x, y, z));
        }
        return logs;
    }

    @Test
    @DisplayName("a whole trunk, bottom first")
    void wholeTrunk() {
        Set<BlockPos> logs = trunk(0, 0, 6);
        List<BlockPos> vein = VeinSearch.connected(new BlockPos(0, 0, 0), logs::contains, 64);
        assertEquals(6, vein.size());
        assertEquals(new BlockPos(0, 0, 0), vein.get(0));
        assertEquals(new BlockPos(0, 5, 0), vein.get(5));
    }

    @Test
    @DisplayName("the reported bug: the next tree three blocks away is not part of this one")
    void neighbourTreeIsSeparate() {
        Set<BlockPos> logs = trunk(0, 0, 5);
        logs.addAll(trunk(3, 0, 5));
        List<BlockPos> vein = VeinSearch.connected(new BlockPos(0, 0, 0), logs::contains, 64);
        assertEquals(5, vein.size());
        assertFalse(vein.contains(new BlockPos(3, 0, 0)));
    }

    @Test
    @DisplayName("ores touching only at a corner are one vein")
    void diagonalsConnect() {
        Set<BlockPos> ore = Set.of(new BlockPos(0, 0, 0), new BlockPos(1, 1, 1), new BlockPos(2, 2, 2));
        assertEquals(3, VeinSearch.connected(new BlockPos(0, 0, 0), ore::contains, 64).size());
    }

    @Test
    @DisplayName("never more than the cap")
    void capped() {
        Set<BlockPos> slab = new HashSet<>();
        for (int x = 0; x < 20; x++) {
            for (int z = 0; z < 20; z++) {
                slab.add(new BlockPos(x, 0, z));
            }
        }
        List<BlockPos> vein = VeinSearch.connected(new BlockPos(0, 0, 0), slab::contains, VeinSearch.MAX_BLOCKS);
        assertEquals(VeinSearch.MAX_BLOCKS, vein.size());
        assertTrue(vein.contains(new BlockPos(1, 0, 1)));
    }
}
