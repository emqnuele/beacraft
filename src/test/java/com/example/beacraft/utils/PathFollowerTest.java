package com.example.beacraft.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PathFollowerTest {

    private static PathNode node(int x, int y, int z, PathNode.ActionType action) {
        return new PathNode(new BlockPos(x, y, z), action, null, 0, 0);
    }

    /** Where the player stands when their feet are in this block. */
    private static Vec3 standingIn(int x, int y, int z) {
        return new Vec3(x + 0.5, y, z + 0.5);
    }

    @Test
    @DisplayName("standing on the node counts as reaching it")
    void reachesTheNodeItStandsOn() {
        assertTrue(PathFollower.reached(node(5, 64, 3, PathNode.ActionType.WALK), standingIn(5, 64, 3)));
    }

    @Test
    @DisplayName("the reported bug: right place, one block off vertically, never counted as arrived")
    void reachesTheNodeEvenWhenAYearOffVertically() {
        // landing, swimming or mid-jump leaves the feet a block away from where
        // the plan said they would be; the old check demanded all three axes
        PathNode target = node(5, 64, 3, PathNode.ActionType.WALK);
        assertTrue(PathFollower.reached(target, standingIn(5, 63, 3)), "a block low");
        assertTrue(PathFollower.reached(target, standingIn(5, 65, 3)), "a block high");
    }

    @Test
    @DisplayName("a block away horizontally is not arrived")
    void doesNotReachTheNeighbour() {
        PathNode target = node(5, 64, 3, PathNode.ActionType.WALK);
        assertFalse(PathFollower.reached(target, standingIn(6, 64, 3)));
        assertFalse(PathFollower.reached(target, standingIn(5, 64, 4)));
    }

    @Test
    @DisplayName("a climb is only done when the height is actually gained")
    void isStrictAboutVerticalSteps() {
        // for a pillar the height IS the move: being a block short is not arriving
        assertFalse(PathFollower.reached(node(5, 65, 3, PathNode.ActionType.PILLAR), standingIn(5, 64, 3)));
        assertFalse(PathFollower.reached(node(5, 63, 3, PathNode.ActionType.MINE_DOWN), standingIn(5, 64, 3)));
        assertTrue(PathFollower.reached(node(5, 65, 3, PathNode.ActionType.PILLAR), standingIn(5, 65, 3)));
    }

    @Test
    @DisplayName("picks up from wherever the body actually is after overshooting")
    void skipsPastNodesAlreadyPassed() {
        List<PathNode> path = new ArrayList<>();
        for (int x = 1; x <= 8; x++) {
            path.add(node(x, 64, 0, PathNode.ActionType.WALK));
        }
        // sprinting carried us onto step 4 while we were still aiming at step 1,
        // so the next one to head for is step 5
        assertEquals(5, PathFollower.advance(path, 1, standingIn(5, 64, 0)));
    }

    @Test
    @DisplayName("stays where it is when the body has not reached anything yet")
    void holdsWhenNothingReached() {
        List<PathNode> path = new ArrayList<>();
        for (int x = 1; x <= 8; x++) {
            path.add(node(x, 64, 0, PathNode.ActionType.WALK));
        }
        assertEquals(2, PathFollower.advance(path, 2, standingIn(0, 64, 0)));
    }

    @Test
    @DisplayName("does not leap across a path that doubles back on itself")
    void doesNotJumpAcrossTheWholePath() {
        List<PathNode> path = new ArrayList<>();
        path.add(node(1, 64, 0, PathNode.ActionType.WALK));
        for (int z = 1; z <= 20; z++) {
            path.add(node(2, 64, z, PathNode.ActionType.WALK));
        }
        path.add(node(1, 64, 0, PathNode.ActionType.WALK)); // comes back past the start
        // standing on step 0, so step 1 is next -- emphatically not step 21
        assertEquals(1, PathFollower.advance(path, 0, standingIn(1, 64, 0)),
                "jumped to the far end of a path that loops back");
    }

    @Test
    @DisplayName("a pillar step is not done at the top of the jump, only once she stands on the block")
    void pillarNotDoneMidJump() {
        PathNode up = node(0, -58, 0, PathNode.ActionType.PILLAR);
        Vec3 apex = new Vec3(0.5, -57.8, 0.5);
        assertFalse(PathFollower.reached(up, apex, false), "in the air over an empty cell");
        assertTrue(PathFollower.reached(up, new Vec3(0.5, -58.0, 0.5), true));
        List<PathNode> path = List.of(up, node(-1, -57, 0, PathNode.ActionType.JUMP));
        assertEquals(0, PathFollower.advance(path, 0, apex, false));
    }
}
