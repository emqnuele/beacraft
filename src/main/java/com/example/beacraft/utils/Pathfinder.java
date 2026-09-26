package com.example.beacraft.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.core.BlockPos;

/**
 * A* over standing positions. A node is where the player's feet are; an edge is
 * one thing the player can do to get somewhere else.
 *
 * <p>Talks only to a {@link WorldOracle}, so the search is exercised against a
 * hand-built world in {@code PathfinderTest} rather than against a live game.
 */
public final class Pathfinder {

    private static final double SQRT2 = Math.sqrt(2.0);

    // one walked block is the unit; everything else is priced against it
    private static final double JUMP_SURCHARGE = 0.5;
    private static final double FALL_SURCHARGE_PER_BLOCK = 0.3;
    private static final double MINE_SURCHARGE = 2.0;
    private static final double PILLAR_COST = 3.0;
    private static final double MINE_DOWN_SURCHARGE = 2.0;
    private static final double BRIDGE_SURCHARGE = 2.0;
    private static final double HAZARD_PROXIMITY_PENALTY = 12.0;
    private static final double WATER_SURCHARGE = 1.0;
    // a door opened on the way costs a moment, far less than digging round it
    private static final double DOOR_SURCHARGE = 1.0;
    // octile distance is at most this times the straight line: keeps the ranged estimate admissible
    private static final double OCTILE_PER_EUCLID = Math.sqrt(4.0 - 2.0 * SQRT2);

    private static final int[][] CARDINALS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONALS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private Pathfinder() {
    }

    public static PathResult findPath(BlockPos start, BlockPos goal, WorldOracle world, PathOptions options) {
        return findPath(start, goal, 0.0, world, options);
    }

    /**
     * @param range how close to {@code goal} counts as there, in blocks from its
     *     centre: 0 is the goal cell itself, 4 is anywhere she could reach it from
     */
    public static PathResult findPath(BlockPos start, BlockPos goal, double range, WorldOracle world,
            PathOptions options) {
        return start(start, goal, range, world, options).step(Integer.MAX_VALUE);
    }

    /** A search to be worked on a slice at a time: {@link Run#step} until it answers. */
    public static Run start(BlockPos start, BlockPos goal, double range, WorldOracle world, PathOptions options) {
        return new Run(start, goal, range, new Search(goal, range * OCTILE_PER_EUCLID, world, options));
    }

    /**
     * One search in progress. A search of fifteen thousand nodes took up to 89
     * ms on the client thread in one go (measured, R-tower): a dropped frame on
     * stream every time a route was hard. Done a slice per tick, the frames
     * keep coming and the answer is the same.
     */
    public static final class Run {
        private final BlockPos goal;
        private final double range;
        private final Search search;
        private final PriorityQueue<PathNode> open = new PriorityQueue<>(Comparator
                .comparingDouble((PathNode node) -> node.fCost)
                // among equal estimates prefer the node that already walked further:
                // without this, open ground turns into a breadth-first sweep
                .thenComparingDouble(node -> -node.gCost));
        private final Map<BlockPos, Double> bestCost = new HashMap<>();
        private final Set<BlockPos> closed = new HashSet<>();
        private PathNode closest;
        private int expanded;
        private PathResult result;

        private Run(BlockPos start, BlockPos goal, double range, Search search) {
            this.goal = goal;
            this.range = range;
            this.search = search;
            PathNode startNode = new PathNode(start, PathNode.ActionType.WALK, null, 0, search.heuristic(start));
            open.add(startNode);
            bestCost.put(start, 0.0);
            closest = startNode;
        }

        /** Nodes looked at so far. */
        public int expanded() {
            return expanded;
        }

        /**
         * Look at up to {@code budget} more nodes.
         *
         * @return the answer, or null when the budget ran out first
         */
        public PathResult step(int budget) {
            if (result != null) {
                return result;
            }
            int slice = 0;
            while (!open.isEmpty() && expanded < search.options().maxNodes()) {
                if (slice++ >= budget) {
                    return null;
                }
                PathNode current = open.poll();
                if (!closed.add(current.pos)) {
                    continue; // a cheaper copy of this position was already expanded
                }
                expanded++;

                if (current.pos.distSqr(goal) <= range * range) {
                    result = new PathResult(PathResult.Status.COMPLETE, reconstruct(current), expanded);
                    return result;
                }
                if (isCloser(current, closest)) {
                    closest = current;
                }

                for (PathNode neighbor : search.expand(current)) {
                    if (closed.contains(neighbor.pos)) {
                        continue;
                    }
                    Double known = bestCost.get(neighbor.pos);
                    if (known == null || neighbor.gCost < known) {
                        bestCost.put(neighbor.pos, neighbor.gCost);
                        open.add(neighbor);
                    }
                }
            }
            List<PathNode> partial = reconstruct(closest);
            result = partial.isEmpty() ? new PathResult(PathResult.Status.FAILED, List.of(), expanded)
                    : new PathResult(PathResult.Status.PARTIAL, partial, expanded);
            return result;
        }
    }

    /**
     * Octile distance on the horizontal plane, less what the range forgives.
     * Never overestimates: every edge moves at most one block diagonally and
     * costs at least as much.
     */
    private static double heuristic(BlockPos from, BlockPos goal, double slack) {
        int dx = Math.abs(goal.getX() - from.getX());
        int dz = Math.abs(goal.getZ() - from.getZ());
        return Math.max(0.0, (dx + dz) + (SQRT2 - 2.0) * Math.min(dx, dz) - slack);
    }

    private static boolean isCloser(PathNode candidate, PathNode incumbent) {
        if (candidate.hCost != incumbent.hCost) {
            return candidate.hCost < incumbent.hCost;
        }
        return candidate.gCost < incumbent.gCost;
    }

    private static List<PathNode> reconstruct(PathNode end) {
        List<PathNode> path = new ArrayList<>();
        for (PathNode node = end; node != null; node = node.parent) {
            path.add(node);
        }
        Collections.reverse(path);
        if (!path.isEmpty()) {
            path.remove(0); // the first node is where we already stand
        }
        return path;
    }

    // --- the movement model -------------------------------------------------

    /** One search: where it is going, how close counts, and what the world and the options allow. */
    private record Search(BlockPos goal, double slack, WorldOracle world, PathOptions options) {

        double heuristic(BlockPos from) {
            return Pathfinder.heuristic(from, goal, slack);
        }

        List<PathNode> expand(PathNode from) {
            List<PathNode> moves = new ArrayList<>();
            BlockPos p = from.pos;

            for (int[] dir : CARDINALS) {
                horizontal(moves, from, dir[0], dir[1], 1.0, true);
            }
            for (int[] dir : DIAGONALS) {
                if (canCutCorner(p, dir[0], dir[1], world)) {
                    horizontal(moves, from, dir[0], dir[1], SQRT2, false);
                }
            }

            if (options.allowPillaring() && bodyFits(p.above(), world) && world.isPassable(p.above(2))) {
                add(moves, from, p.above(), PathNode.ActionType.PILLAR, PILLAR_COST);
            }

            if (options.allowMining()) {
                BlockPos below = p.below();
                double breaking = world.breakCost(below);
                if (world.isSolid(below) && Double.isFinite(breaking) && standable(below, world)) {
                    add(moves, from, below, PathNode.ActionType.MINE_DOWN,
                            MINE_DOWN_SURCHARGE + breaking);
                }
            }

            return moves;
        }

        void horizontal(List<PathNode> moves, PathNode from, int dx, int dz, double stepCost, boolean cardinal) {
            BlockPos p = from.pos;
            BlockPos target = p.offset(dx, 0, dz);

            if (bodyFits(target, world)) {
                if (standable(target, world)) {
                    double surcharge = world.isWater(target) ? WATER_SURCHARGE : 0.0;
                    add(moves, from, target, PathNode.ActionType.WALK, stepCost + surcharge);
                    return;
                }

                BlockPos landing = firstFooting(target, world, options.maxFall());
                if (landing != null) {
                    int drop = target.getY() - landing.getY();
                    add(moves, from, landing, PathNode.ActionType.FALL,
                            stepCost + drop * FALL_SURCHARGE_PER_BLOCK);
                    return;
                }

                // only reached when there is no landing we would survive, which is
                // exactly when a gap is worth spending blocks on
                if (options.allowBridging() && cardinal) {
                    add(moves, from, target, PathNode.ActionType.BRIDGE,
                            stepCost + BRIDGE_SURCHARGE);
                }
                return;
            }

            if (!cardinal) {
                return; // diagonal jumps and diagonal mining are not reliable in vanilla movement
            }

            if (doorway(target, world) && standable(target, world)) {
                add(moves, from, target, PathNode.ActionType.OPEN, stepCost + DOOR_SURCHARGE);
                return;
            }

            BlockPos stepUp = target.above();
            if (world.isSolid(target) && !world.isTall(target) && bodyFits(stepUp, world) && standable(stepUp, world)
                    && world.isPassable(p.above(2))) {
                add(moves, from, stepUp, PathNode.ActionType.JUMP, stepCost + JUMP_SURCHARGE);
                return;
            }

            if (options.allowMining() && standable(target, world)) {
                double breaking = world.breakCost(target) + world.breakCost(target.above());
                if (Double.isFinite(breaking)) {
                    add(moves, from, target, PathNode.ActionType.MINE,
                            stepCost + MINE_SURCHARGE + breaking);
                }
            }
        }

        void add(List<PathNode> moves, PathNode from, BlockPos pos, PathNode.ActionType action, double cost) {
            double total = cost + (nearHazard(pos, world) ? HAZARD_PROXIMITY_PENALTY : 0.0);
            moves.add(new PathNode(pos, action, from, from.gCost + total, heuristic(pos)));
        }
    }

    /** The player is two blocks tall, and neither of them may be something that hurts. */
    private static boolean bodyFits(BlockPos feet, WorldOracle world) {
        return world.isPassable(feet) && world.isPassable(feet.above())
                && !world.isHazard(feet) && !world.isHazard(feet.above());
    }

    /** Something to stand on, or water to swim in. */
    private static boolean standable(BlockPos feet, WorldOracle world) {
        if (world.isWater(feet)) {
            return true;
        }
        BlockPos support = feet.below();
        // a fence or a wall holds her half a block higher than the cell says
        if (world.isHazard(support) || world.isTall(support)) {
            return false;
        }
        return world.isSolid(support) || world.isWater(support);
    }

    /** A door or a gate she can open with her hand, and nothing else in the way of her body. */
    private static boolean doorway(BlockPos feet, WorldOracle world) {
        BlockPos head = feet.above();
        boolean feetOk = world.isPassable(feet) || world.isOpenable(feet);
        boolean headOk = world.isPassable(head) || world.isOpenable(head);
        return feetOk && headOk && (world.isOpenable(feet) || world.isOpenable(head))
                && !world.isHazard(feet) && !world.isHazard(head);
    }

    /** Walking diagonally past a corner clips the block; require both sides open. */
    private static boolean canCutCorner(BlockPos p, int dx, int dz, WorldOracle world) {
        return bodyFits(p.offset(dx, 0, 0), world) && bodyFits(p.offset(0, 0, dz), world);
    }

    private static BlockPos firstFooting(BlockPos from, WorldOracle world, int maxFall) {
        for (int drop = 1; drop <= maxFall; drop++) {
            BlockPos below = from.below(drop);
            if (world.isSolid(below) || world.isWater(below)) {
                BlockPos landing = world.isWater(below) ? below : below.above();
                return bodyFits(landing, world) && standable(landing, world) ? landing : null;
            }
        }
        return null;
    }

    private static boolean nearHazard(BlockPos feet, WorldOracle world) {
        for (int[] dir : CARDINALS) {
            BlockPos side = feet.offset(dir[0], 0, dir[1]);
            if (world.isHazard(side) || world.isHazard(side.above())) {
                return true;
            }
        }
        return world.isHazard(feet.below());
    }
}
