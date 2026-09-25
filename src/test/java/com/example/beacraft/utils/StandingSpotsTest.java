package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StandingSpotsTest {

    @Test
    @DisplayName("the reported bug: a log floating over air is reached from the ground")
    void floatingLogFromTheGround() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        BlockPos log = new BlockPos(4, 4, 0);
        world.put(FakeWorld.Kind.SOLID, log, log.above());
        List<BlockPos> spots = StandingSpots.around(log, world, StandingSpots.REACH, new BlockPos(0, 1, 0));
        assertFalse(spots.isEmpty());
        assertEquals(1, spots.get(0).getY(), "the nearest spot is on the ground: " + spots.get(0));
    }

    @Test
    @DisplayName("a block six up over flat ground is out of reach from anywhere")
    void tooHigh() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        BlockPos stone = new BlockPos(0, 7, 3);
        world.put(FakeWorld.Kind.SOLID, stone);
        assertTrue(StandingSpots.around(stone, world, StandingSpots.REACH, new BlockPos(0, 1, 0)).isEmpty());
    }

    @Test
    @DisplayName("the nearest spot to her comes first, and never inside the block")
    void nearestFirst() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        BlockPos stone = new BlockPos(4, 1, 0);
        world.put(FakeWorld.Kind.SOLID, stone);
        List<BlockPos> spots = StandingSpots.around(stone, world, StandingSpots.REACH, new BlockPos(0, 1, 0));
        assertEquals(new BlockPos(0, 1, 0), spots.get(0));
        assertFalse(spots.contains(stone));
    }

    @Test
    @DisplayName("no spot on top of lava or with lava at the feet")
    void hazardsAreNoPlaceToStand() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        world.put(FakeWorld.Kind.LAVA, new BlockPos(1, 1, 0));
        world.put(FakeWorld.Kind.MAGMA, new BlockPos(2, 0, 0));
        assertFalse(StandingSpots.standable(new BlockPos(1, 1, 0), world));
        assertFalse(StandingSpots.standable(new BlockPos(2, 1, 0), world));
        assertTrue(StandingSpots.standable(new BlockPos(3, 1, 0), world));
    }

    @Test
    @DisplayName("a buried block is not exposed until something next to it opens")
    void exposure() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        assertFalse(StandingSpots.exposed(new BlockPos(0, -3, 0), world));
        assertTrue(StandingSpots.exposed(new BlockPos(0, 0, 0), world));
    }

    @Test
    @DisplayName("a click reaches a ceiling six up, as vanilla measures it; the centre measure does not")
    void boxReach() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        BlockPos ceiling = new BlockPos(0, 7, 0);
        assertFalse(StandingSpots.reaches(new BlockPos(0, 1, 0), ceiling, StandingSpots.REACH));
        assertTrue(StandingSpots.reachesBox(new BlockPos(0, 1, 0), ceiling, StandingSpots.BOX_REACH));
        assertFalse(StandingSpots.reachesBox(new BlockPos(0, 1, 0), ceiling.above(), StandingSpots.BOX_REACH));
        assertTrue(StandingSpots.around(ceiling, world, StandingSpots.REACH, BlockPos.ZERO).isEmpty());
        assertEquals(List.of(new BlockPos(0, 1, 0)),
                StandingSpots.within(ceiling, world, StandingSpots.BOX_REACH, new BlockPos(5, 1, 5)));
    }
}
