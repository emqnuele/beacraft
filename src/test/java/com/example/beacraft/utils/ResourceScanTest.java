package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class ResourceScanTest {

    /** Stone below y=0, air above, plus whatever the test puts in. */
    private static final class World implements ResourceScan.Blocks {
        final Map<BlockPos, String> blocks = new HashMap<>();

        @Override
        public String kindAt(BlockPos pos) {
            String b = blocks.get(pos);
            if (b != null) {
                return b;
            }
            return pos.getY() < 0 ? "stone" : null;
        }

        @Override
        public boolean open(BlockPos pos) {
            return !blocks.containsKey(pos) && pos.getY() >= 0;
        }
    }

    @Test
    @DisplayName("the reported gap: a tree seven blocks away is seen, counted, with its nearest log")
    void treeInSight() {
        World w = new World();
        for (int y = 0; y < 5; y++) {
            w.blocks.put(new BlockPos(7, y, 0), "oak_log");
        }
        Map<String, ResourceScan.Seen> seen = ResourceScan.scan(BlockPos.ZERO, 20, w);
        ResourceScan.Seen logs = seen.get("oak_log");
        assertEquals(5, logs.count());
        assertEquals(new BlockPos(7, 0, 0), logs.nearest());
        assertEquals(7.0, logs.distance(), 1e-9);
        assertEquals(new BlockPos(7, 0, 0), logs.exposed());
    }

    @Test
    @DisplayName("a buried ore has a nearest but no nearest open one; an open one further off is named")
    void buriedAndExposed() {
        World w = new World();
        w.blocks.put(new BlockPos(0, -3, 0), "iron_ore");  // inside the stone
        w.blocks.put(new BlockPos(9, -1, 0), "iron_ore");  // its top touches the air
        ResourceScan.Seen iron = ResourceScan.scan(BlockPos.ZERO, 12, w).get("iron_ore");
        assertEquals(2, iron.count());
        assertEquals(new BlockPos(0, -3, 0), iron.nearest());
        assertEquals(new BlockPos(9, -1, 0), iron.exposed());

        World deep = new World();
        deep.blocks.put(new BlockPos(0, -5, 0), "diamond_ore");
        assertNull(ResourceScan.scan(BlockPos.ZERO, 8, deep).get("diamond_ore").exposed());
    }

    @Test
    @DisplayName("nothing outside the radius")
    void radius() {
        World w = new World();
        w.blocks.put(new BlockPos(21, 0, 0), "oak_log");
        assertFalse(ResourceScan.scan(BlockPos.ZERO, 20, w).containsKey("oak_log"));
    }
}
