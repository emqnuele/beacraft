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

    @Test
    @DisplayName("a table is set down beside her on her own level, never where she stands")
    void setDownBeside() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        BlockPos feet = new BlockPos(0, 1, 0);
        List<BlockPos> spots = StandingSpots.setDownSpots(feet, world);
        assertEquals(1, spots.get(0).getY());
        assertEquals(1.0, spots.get(0).distSqr(feet), 1e-9, "the nearest cell first: " + spots.get(0));
        assertFalse(spots.contains(feet));
        assertFalse(spots.contains(feet.above()));
        // nothing to stand it on one level up, and the ground itself is not open
        assertTrue(spots.stream().allMatch(p -> p.getY() == 1), spots.toString());
    }

    @Test
    @DisplayName("in a one-wide tunnel the only open cells are ahead and behind")
    void setDownInATunnel() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        world.box(FakeWorld.Kind.SOLID, -3, 1, -3, 3, 3, 3);
        world.box(FakeWorld.Kind.AIR, -3, 1, 0, 3, 2, 0);
        List<BlockPos> spots = StandingSpots.setDownSpots(new BlockPos(0, 1, 0), world);
        assertEquals(java.util.Set.of(new BlockPos(-1, 1, 0), new BlockPos(1, 1, 0), new BlockPos(-2, 1, 0),
                new BlockPos(2, 1, 0)), java.util.Set.copyOf(spots));
        assertEquals(1.0, spots.get(0).distSqr(new BlockPos(0, 1, 0)), 1e-9);
    }

    @Test
    @DisplayName("a cell twelve up over flat ground is reached from a pillar beside it, as low as will do")
    void scaffoldForAHighCell() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        BlockPos cell = new BlockPos(0, 12, 0);
        StandingSpots.Scaffold s = StandingSpots.scaffold(cell, world, p -> false, p -> false, new BlockPos(5, 1, 0), 16);
        assertTrue(s != null);
        assertEquals(1, s.base().getY(), "stands on the ground");
        assertFalse(s.base().getX() == 0 && s.base().getZ() == 0, "never under the cell");
        assertTrue(StandingSpots.reachesBox(s.top(), cell, StandingSpots.BOX_REACH));
        assertFalse(StandingSpots.reachesBox(s.top().below(), cell, StandingSpots.BOX_REACH), "no higher than it needs");
    }

    @Test
    @DisplayName("a pillar never stands in the build, and outside its box comes first")
    void scaffoldKeepsOutOfTheBuild() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        BlockPos cell = new BlockPos(0, 10, 0);
        java.util.Set<BlockPos> wall = new java.util.HashSet<>();
        for (int y = 1; y <= 10; y++) {
            for (int x = -3; x <= 3; x++) {
                wall.add(new BlockPos(x, y, 0));
            }
        }
        StandingSpots.Scaffold s = StandingSpots.scaffold(cell, world, wall::contains,
                p -> p.getZ() == 1 || p.getZ() == -1, new BlockPos(0, 1, 5), 16);
        assertTrue(s != null);
        for (int k = 0; k <= s.height() + 1; k++) {
            assertFalse(wall.contains(s.base().above(k)), "the column crosses the build at " + s.base().above(k));
        }
        assertEquals(2, Math.abs(s.base().getZ()), "one step back from the wall: its face row is the avoided box");
    }

    @Test
    @DisplayName("no ground within reach of a pillar: no scaffold")
    void noScaffoldOverTheVoid() {
        FakeWorld world = FakeWorld.empty();
        assertEquals(null, StandingSpots.scaffold(new BlockPos(0, 10, 0), world, p -> false, p -> false,
                BlockPos.ZERO, 16));
    }
}
