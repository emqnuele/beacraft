package com.example.beacraft.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PathfinderTest {

    private static BlockPos at(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }

    private static BlockPos last(PathResult result) {
        return result.nodes().get(result.nodes().size() - 1).pos;
    }

    @Test
    @DisplayName("reaches a goal sixty blocks away across open ground")
    void reachesADistantGoal() {
        FakeWorld world = FakeWorld.flatGroundAt(0);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(60, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertEquals(at(60, 1, 0), last(result));
    }

    @Test
    @DisplayName("takes the direct route on open ground instead of wandering")
    void takesTheDirectRoute() {
        FakeWorld world = FakeWorld.flatGroundAt(0);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(20, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertEquals(20, result.nodes().size(), "twenty blocks away should be twenty steps");
    }

    @Test
    @DisplayName("a straight walk expands about one node per step")
    void staysWellWithinTheNodeBudget() {
        FakeWorld world = FakeWorld.flatGroundAt(0);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(60, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        // a directed search settles at ~61 here; anything in the hundreds means the
        // heuristic, the tie-break or the closed set has stopped doing its job
        assertTrue(result.nodesEvaluated() < 200,
                "expected a directed search, expanded " + result.nodesEvaluated() + " nodes");
    }

    @Test
    @DisplayName("walks around a wall through the gap in it")
    void walksAroundAWall() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, 5, 1, -20, 5, 2, 3)
                .box(FakeWorld.Kind.SOLID, 5, 1, 5, 5, 2, 20);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(10, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertEquals(at(10, 1, 0), last(result));
        assertTrue(result.nodes().stream().noneMatch(node -> world.isSolid(node.pos)),
                "the path walks through solid rock");
        // 42 with the closed set in place, 54 without it
        assertTrue(result.nodesEvaluated() < 50,
                "expanded " + result.nodesEvaluated() + " nodes: something is being re-expanded");
    }

    @Test
    @DisplayName("returns a partial path towards a goal that is sealed off")
    void returnsAPartialPathWhenTheGoalIsWalledOff() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, 18, 1, -2, 22, 3, 2)
                .box(FakeWorld.Kind.AIR, 20, 1, 0, 20, 2, 0);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(20, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.PARTIAL, result.status());
        assertFalse(result.nodes().isEmpty(), "a partial path should still be worth walking");
        assertTrue(last(result).distSqr(at(20, 1, 0)) < at(0, 1, 0).distSqr(at(20, 1, 0)),
                "a partial path should end closer to the goal than it started");
    }

    private static boolean uses(PathResult result, PathNode.ActionType action) {
        return result.nodes().stream().anyMatch(node -> node.action == action);
    }

    @Test
    @DisplayName("jumps up a one block step")
    void jumpsUpAStep() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, 3, 1, -3, 8, 1, 3);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(5, 2, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertTrue(uses(result, PathNode.ActionType.JUMP), "should have jumped onto the ledge");
    }

    @Test
    @DisplayName("drops off a ledge it can survive")
    void fallsDownALedge() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, -3, 1, -3, 2, 1, 3);

        PathResult result = Pathfinder.findPath(at(0, 2, 0), at(6, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertTrue(uses(result, PathNode.ActionType.FALL), "should have stepped off the ledge");
    }

    @Test
    @DisplayName("will not step off a drop deeper than it can survive")
    void refusesALethalDrop() {
        FakeWorld world = FakeWorld.empty()
                .box(FakeWorld.Kind.SOLID, -2, 0, -2, 0, 0, 2)
                .box(FakeWorld.Kind.SOLID, 1, -10, -2, 5, -10, 2);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(3, -9, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.FAILED, result.status());
    }

    @Test
    @DisplayName("goes around lava rather than through it")
    void avoidsLava() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.LAVA, 4, 1, -2, 4, 1, 2);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(8, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertTrue(result.nodes().stream().noneMatch(node -> world.isHazard(node.pos)),
                "the path walks straight into lava");
    }

    @Test
    @DisplayName("does not stand on top of a lava block")
    void refusesToStandOnLava() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.LAVA, 4, 0, -2, 4, 0, 2);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(8, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertTrue(result.nodes().stream().noneMatch(node -> world.isHazard(node.pos.below())),
                "the path stands on lava");
    }

    @Test
    @DisplayName("tunnels through the soft column instead of the hard rock")
    void prefersCheapBlocksWhenTunnelling() {
        // too tall to climb and too long to walk around, so the only way is through
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, 3, 1, -30, 3, 5, 30);
        for (int z = -30; z <= 30; z++) {
            for (int y = 1; y <= 5; y++) {
                world.hardness(50.0, at(3, y, z));
            }
        }
        world.hardness(1.0, at(3, 1, 2), at(3, 2, 2));
        PathOptions miningOnly = new PathOptions(true, false, false,
                PathOptions.DEFAULT_MAX_FALL, PathOptions.DEFAULT_MAX_NODES);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(6, 1, 0), world, miningOnly);

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertTrue(crossesWallAt(result, 2), "should have crossed through the cheap column at z=2");
        assertFalse(crossesWallAt(result, 0), "dug straight through the expensive rock");
    }

    private static boolean crossesWallAt(PathResult result, int z) {
        return result.nodes().stream().anyMatch(node -> node.pos.getX() == 3 && node.pos.getZ() == z);
    }

    @Test
    @DisplayName("never tries to mine bedrock")
    void refusesToMineTheUnbreakable() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                // sealed underneath too, or it simply digs under the wall
                .box(FakeWorld.Kind.SOLID, 18, -1, -2, 22, 3, 2)
                .box(FakeWorld.Kind.AIR, 20, 1, 0, 20, 2, 0);
        for (int x = 18; x <= 22; x++) {
            for (int y = -1; y <= 3; y++) {
                for (int z = -2; z <= 2; z++) {
                    world.hardness(Double.POSITIVE_INFINITY, at(x, y, z));
                }
            }
        }

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(20, 1, 0), world, PathOptions.full());

        assertSame(PathResult.Status.PARTIAL, result.status());
        assertTrue(result.nodes().stream().noneMatch(node -> world.isSolid(node.pos)),
                "it broke into a block it can never mine");
        assertNotEquals(at(20, 1, 0), last(result), "the goal is sealed and should stay unreached");
    }

    @Test
    @DisplayName("does not squeeze diagonally past a corner")
    void doesNotCutCorners() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, 1, 1, 0, 1, 2, 0);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(1, 1, 1), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertEquals(2, result.nodes().size(), "cutting the corner clips the block");
    }

    @Test
    @DisplayName("bridges across a gap that has no bottom")
    void bridgesOverTheVoid() {
        FakeWorld world = FakeWorld.empty()
                .box(FakeWorld.Kind.SOLID, -5, 0, -3, 0, 0, 3)
                .box(FakeWorld.Kind.SOLID, 5, 0, -3, 10, 0, 3);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(7, 1, 0), world, PathOptions.full());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertTrue(uses(result, PathNode.ActionType.BRIDGE), "the only way across is to bridge");
    }

    @Test
    @DisplayName("walks down through a shallow dip instead of bridging over it")
    void doesNotBridgeOverAShallowDip() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.AIR, 3, -1, -4, 5, 0, 4);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(8, 1, 0), world, PathOptions.full());

        assertSame(PathResult.Status.COMPLETE, result.status());
        assertFalse(uses(result, PathNode.ActionType.BRIDGE), "wasted blocks on a two-block dip");
    }

    @Test
    @DisplayName("reports failure when there is nowhere at all to go")
    void failsWhenWalledIn() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, -1, 1, -1, 1, 3, 1)
                .box(FakeWorld.Kind.AIR, 0, 1, 0, 0, 2, 0);

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(20, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.FAILED, result.status());
        assertTrue(result.nodes().isEmpty());
    }

    /** A sealed tube one block wide: a plug in it leaves no way round, over or back. */
    private static FakeWorld corridor() {
        return FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, -2, 1, -1, 12, 3, -1)
                .box(FakeWorld.Kind.SOLID, -2, 1, 1, 12, 3, 1)
                .box(FakeWorld.Kind.SOLID, -2, 1, -1, -2, 3, 1)
                .box(FakeWorld.Kind.SOLID, 12, 1, -1, 12, 3, 1);
    }

    @Test
    @DisplayName("stops rather than wading through lava when there is no way around")
    void refusesToCrossALavaPlug() {
        FakeWorld world = corridor().put(FakeWorld.Kind.LAVA, at(4, 1, 0));

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(8, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.PARTIAL, result.status());
        assertTrue(last(result).getX() < 4, "it walked into the lava");
    }

    @Test
    @DisplayName("stops rather than stepping across magma when there is no way around")
    void refusesToWalkOnMagma() {
        FakeWorld world = corridor().put(FakeWorld.Kind.MAGMA, at(4, 0, 0));

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(8, 1, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.PARTIAL, result.status());
        assertTrue(last(result).getX() < 4, "it stood on the magma block");
    }

    @Test
    @DisplayName("sealed in bedrock with a pickaxe, it reports failure instead of digging")
    void doesNotDigIntoBedrockWhenTrapped() {
        FakeWorld world = FakeWorld.empty()
                .box(FakeWorld.Kind.SOLID, -1, 0, -1, 1, 3, 1)
                .box(FakeWorld.Kind.AIR, 0, 1, 0, 0, 2, 0);
        for (int x = -1; x <= 1; x++) {
            for (int y = 0; y <= 3; y++) {
                for (int z = -1; z <= 1; z++) {
                    world.hardness(Double.POSITIVE_INFINITY, at(x, y, z));
                }
            }
        }

        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(20, 1, 0), world, PathOptions.full());

        assertSame(PathResult.Status.FAILED, result.status());
        assertTrue(result.nodes().isEmpty());
    }

    @Test
    @DisplayName("does not step off a ledge into lava")
    void refusesToFallIntoLava() {
        FakeWorld world = FakeWorld.empty()
                .box(FakeWorld.Kind.SOLID, -4, 4, -3, 0, 4, 3)
                .box(FakeWorld.Kind.LAVA, 1, 2, -3, 6, 2, 3)
                .box(FakeWorld.Kind.SOLID, 1, 1, -3, 6, 1, 3);

        PathResult result = Pathfinder.findPath(at(0, 5, 0), at(4, 5, 0), world, PathOptions.walkOnly());

        assertSame(PathResult.Status.FAILED, result.status());
    }

    @Test
    @DisplayName("with a range it stops as soon as the goal is that close")
    void stopsWithinRange() {
        FakeWorld world = FakeWorld.flatGroundAt(0);
        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(10, 1, 0), 4.0, world, PathOptions.walkOnly());
        assertSame(PathResult.Status.COMPLETE, result.status());
        assertEquals(at(6, 1, 0), last(result));
    }

    @Test
    @DisplayName("a goal inside a block is reached from beside it once a range allows it")
    void aSolidGoalNeedsARange() {
        FakeWorld world = FakeWorld.flatGroundAt(0).put(FakeWorld.Kind.SOLID, at(8, 1, 0), at(8, 2, 0));
        PathResult exact = Pathfinder.findPath(at(0, 1, 0), at(8, 1, 0), world, PathOptions.walkOnly().withMaxNodes(3000));
        PathResult near = Pathfinder.findPath(at(0, 1, 0), at(8, 1, 0), 1.0, world, PathOptions.walkOnly());
        assertNotEquals(PathResult.Status.COMPLETE, exact.status());
        assertSame(PathResult.Status.COMPLETE, near.status());
        assertEquals(1.0, last(near).distSqr(at(8, 1, 0)), 1e-9);
    }

    @Test
    @DisplayName("goes through a door in a wall instead of digging or walking round")
    void throughADoor() {
        FakeWorld world = FakeWorld.flatGroundAt(0)
                .box(FakeWorld.Kind.SOLID, 5, 1, -30, 5, 2, 30)
                .put(FakeWorld.Kind.DOOR, at(5, 1, 0), at(5, 2, 0));
        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(10, 1, 0), world, PathOptions.full());
        assertSame(PathResult.Status.COMPLETE, result.status());
        assertTrue(result.nodes().stream().anyMatch(n -> n.action == PathNode.ActionType.OPEN && n.pos.equals(at(5, 1, 0))));
        assertTrue(result.nodes().stream().noneMatch(n -> n.action == PathNode.ActionType.MINE));
    }

    @Test
    @DisplayName("a room of doors is never dug through: it is left, or opened")
    void doorsAreNeverMined() {
        FakeWorld world = FakeWorld.flatGroundAt(0).box(FakeWorld.Kind.DOOR, 5, 1, -30, 5, 2, 30);
        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(10, 1, 0), world, PathOptions.full());
        assertTrue(result.nodes().stream().noneMatch(n -> n.action == PathNode.ActionType.MINE),
                "a path broke a door");
    }

    @Test
    @DisplayName("a fence is no step: the walk goes round it (the live bug: a path over a fence line)")
    void fencesAreNotSteps() {
        FakeWorld world = FakeWorld.flatGroundAt(0).box(FakeWorld.Kind.FENCE, 5, 1, -5, 5, 1, 5);
        PathResult result = Pathfinder.findPath(at(0, 1, 0), at(10, 1, 0), world, PathOptions.walkOnly());
        assertSame(PathResult.Status.COMPLETE, result.status());
        assertTrue(result.nodes().stream().noneMatch(n -> n.pos.getY() != 1), "climbed onto the fence: " + result.nodes());
        assertTrue(result.nodes().stream().anyMatch(n -> Math.abs(n.pos.getZ()) >= 6), "did not go round");
    }

    @Test
    @DisplayName("a search done a slice at a time gives the same route as one done in one go")
    void slicedSearchMatchesOneGo() {
        FakeWorld world = FakeWorld.flatGroundAt(0).box(FakeWorld.Kind.SOLID, 10, 1, -20, 10, 2, 19);
        PathOptions options = PathOptions.walkOnly();

        PathResult whole = Pathfinder.findPath(at(0, 1, 0), at(20, 1, 0), world, options);
        Pathfinder.Run run = Pathfinder.start(at(0, 1, 0), at(20, 1, 0), 0.0, world, options);
        PathResult sliced = null;
        int slices = 0;
        while (sliced == null) {
            sliced = run.step(10);
            slices++;
        }

        assertTrue(slices > 1, "a detour round a 40-block wall takes more than ten nodes");
        assertSame(whole.status(), sliced.status());
        assertEquals(whole.nodes().stream().map(n -> n.pos).toList(), sliced.nodes().stream().map(n -> n.pos).toList());
        assertEquals(whole.nodesEvaluated(), sliced.nodesEvaluated());
        assertSame(sliced, run.step(10), "a finished search keeps its answer");
    }
}
