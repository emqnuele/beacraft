package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FootprintsTest {

    @Test
    @DisplayName("refused land is the whole chunk, and only that chunk")
    void refusedByChunk() {
        Footprints f = new Footprints();
        f.refusedAt(new BlockPos(17, 64, -3));
        assertTrue(f.refused(new BlockPos(31, 10, -16)));
        assertFalse(f.refused(new BlockPos(32, 64, -3)));
        assertFalse(f.refused(new BlockPos(17, 64, 0)));
        assertEquals(new BlockPos(20, 70, -1),
                f.firstRefused(List.of(new BlockPos(0, 70, 0), new BlockPos(20, 70, -1))));
        assertNull(f.firstRefused(List.of(new BlockPos(0, 70, 0))));
    }

    @Test
    @DisplayName("what she set down is hers; the oldest are forgotten past the limit")
    void hers() {
        Footprints f = new Footprints();
        for (int i = 0; i <= Footprints.MAX_HERS; i++) {
            f.placed(new BlockPos(i, 0, 0));
        }
        assertFalse(f.hers(new BlockPos(0, 0, 0)));
        assertTrue(f.hers(new BlockPos(Footprints.MAX_HERS, 0, 0)));
    }

    @Test
    @DisplayName("each world, and each dimension of it, keeps its own")
    void perWorld() {
        assertSame(Footprints.of("a|minecraft:overworld"), Footprints.of("a|minecraft:overworld"));
        Footprints.of("b|minecraft:overworld").refusedAt(BlockPos.ZERO);
        assertFalse(Footprints.of("b|minecraft:the_nether").refused(BlockPos.ZERO));
    }
}
