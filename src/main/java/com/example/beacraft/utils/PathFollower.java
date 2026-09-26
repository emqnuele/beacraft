package com.example.beacraft.utils;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Which step of the path the body is on.
 *
 * <p>The old rule was that all three coordinates had to match exactly, which
 * left the follower pinned whenever the feet ended up a block off the planned
 * height — landing, swimming, or mid-jump. Pinned meant the walk key flickered
 * around a node it could never tick off, which is the rocking on the spot that
 * never recovered.
 */
public final class PathFollower {

    /** How far ahead we will accept having already got to. */
    public static final int LOOK_AHEAD = 4;

    private PathFollower() {
    }

    public static boolean reached(PathNode node, Vec3 feet) {
        return reached(node, feet, true);
    }

    /**
     * @param onGround standing, not in the air: the top of the jump that builds
     *     a pillar puts the feet in the next block before the block under them is
     *     placed, and a pillar step counted there was stopped before it was built
     */
    public static boolean reached(PathNode node, Vec3 feet, boolean onGround) {
        BlockPos pos = node.pos;
        if (Mth.floor(feet.x) != pos.getX() || Mth.floor(feet.z) != pos.getZ()) {
            return false;
        }
        int feetY = Mth.floor(feet.y);
        if (node.action == PathNode.ActionType.PILLAR) {
            return feetY == pos.getY() && onGround; // for a climb the height is the whole move
        }
        if (isPurelyVertical(node.action)) {
            return feetY == pos.getY();
        }
        return Math.abs(feetY - pos.getY()) <= 1;
    }

    private static boolean isPurelyVertical(PathNode.ActionType action) {
        return action == PathNode.ActionType.PILLAR || action == PathNode.ActionType.MINE_DOWN;
    }

    /**
     * @return the step to head for now. Looks a little way ahead so that
     *     overshooting a node recovers instead of turning the body around, but
     *     not so far that a path doubling back on itself skips its own middle.
     */
    public static int advance(List<PathNode> path, int index, Vec3 feet) {
        return advance(path, index, feet, true);
    }

    public static int advance(List<PathNode> path, int index, Vec3 feet, boolean onGround) {
        int furthest = Math.min(path.size() - 1, index + LOOK_AHEAD);
        for (int i = furthest; i >= index; i--) {
            if (reached(path.get(i), feet, onGround)) {
                return i + 1;
            }
        }
        return index;
    }
}
