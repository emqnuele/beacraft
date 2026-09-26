package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SightTest {

    // standing in (0, 0, 0): the eyes of a player there
    private static final Vec3 EYES = new Vec3(0.5, StandingSpots.EYE, 0.5);

    /** A world of boxes, and a ray that stops at the first one it meets. */
    private static final class Boxes implements Sight.Ray {
        private final Map<BlockPos, AABB> shapes = new HashMap<>();

        Boxes cube(int x, int y, int z) {
            BlockPos pos = new BlockPos(x, y, z);
            shapes.put(pos, new AABB(pos));
            return this;
        }

        Boxes shape(BlockPos pos, AABB box) {
            shapes.put(pos, box);
            return this;
        }

        AABB of(BlockPos pos) {
            return shapes.get(pos);
        }

        @Override
        public BlockHitResult cast(Vec3 from, Vec3 to) {
            BlockHitResult best = null;
            for (Map.Entry<BlockPos, AABB> e : shapes.entrySet()) {
                BlockPos pos = e.getKey();
                // vanilla's clip takes shapes local to the cell and moves them by pos
                AABB local = e.getValue().move(-pos.getX(), -pos.getY(), -pos.getZ());
                BlockHitResult hit = AABB.clip(List.of(local), from, to, pos);
                if (hit != null && (best == null
                        || hit.getLocation().distanceToSqr(from) < best.getLocation().distanceToSqr(from))) {
                    best = hit;
                }
            }
            return best;
        }
    }

    @Test
    @DisplayName("nothing in the way: she hits the face that looks at her")
    void clearView() {
        BlockPos log = new BlockPos(3, 1, 0);
        Boxes world = new Boxes().cube(3, 1, 0);
        Sight.View view = Sight.look(EYES, log, world.of(log), world);
        assertNull(view.blockedBy());
        assertEquals(Direction.WEST, view.face());
        assertEquals(3.0, view.aim().x, 1e-9);
    }

    @Test
    @DisplayName("leaves between her and the log are what she hits first")
    void leavesInTheWay() {
        BlockPos log = new BlockPos(3, 1, 0);
        Boxes world = new Boxes().cube(3, 1, 0).cube(2, 1, 0);
        Sight.View view = Sight.look(EYES, log, world.of(log), world);
        assertEquals(new BlockPos(2, 1, 0), view.blockedBy());
    }

    @Test
    @DisplayName("of two blocks in a row, the nearer one goes first")
    void nearestObstacleFirst() {
        BlockPos log = new BlockPos(3, 1, 0);
        Boxes world = new Boxes().cube(3, 1, 0).cube(2, 1, 0).cube(1, 1, 0);
        Sight.View view = Sight.look(EYES, log, world.of(log), world);
        assertEquals(new BlockPos(1, 1, 0), view.blockedBy());
    }

    @Test
    @DisplayName("one face covered, another in sight: she hits the one she sees")
    void anotherFace() {
        BlockPos log = new BlockPos(2, 1, 2);
        Boxes world = new Boxes().cube(2, 1, 2).cube(1, 1, 2);
        Sight.View view = Sight.look(EYES, log, world.of(log), world);
        assertNull(view.blockedBy());
        assertEquals(Direction.NORTH, view.face());
    }

    @Test
    @DisplayName("the middle of the face covered, its edge in sight: she aims at the edge")
    void edgeOfAFace() {
        BlockPos log = new BlockPos(3, 1, 0);
        // a post in front of the middle of the face, open on both sides of it
        BlockPos post = new BlockPos(2, 1, 0);
        Boxes world = new Boxes().cube(3, 1, 0).shape(post, new AABB(2.3, 1.0, 0.3, 2.7, 2.0, 0.7));
        Sight.View view = Sight.look(EYES, log, world.of(log), world);
        assertNull(view.blockedBy());
        assertEquals(Direction.WEST, view.face());
        assertTrue(Math.abs(view.aim().z - 0.5) > 0.1, "aimed past the post, not at the middle");
    }

    @Test
    @DisplayName("a small block is aimed at where its shape is, not at the empty cell")
    void smallShape() {
        BlockPos torch = new BlockPos(3, 1, 0);
        Boxes world = new Boxes().shape(torch, new AABB(3.4, 1.0, 0.4, 3.6, 1.6, 0.6));
        Sight.View view = Sight.look(EYES, torch, world.of(torch), world);
        assertNull(view.blockedBy());
        assertEquals(3.4, view.aim().x, 1e-9);
    }

    @Test
    @DisplayName("no ray answers at all: aim at the middle of the near face, nothing to clear")
    void noAnswer() {
        BlockPos log = new BlockPos(3, 1, 0);
        Sight.View view = Sight.look(EYES, log, new AABB(log), (from, to) -> null);
        assertNull(view.blockedBy());
        assertEquals(Direction.WEST, view.face());
        assertEquals(new Vec3(3.0, 1.5, 0.5), view.aim());
    }
}
