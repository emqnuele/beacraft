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
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;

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

    private static final int[][] CARDINALS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    private static final int[][] DIAGONALS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private Pathfinder() {
    }

    public static PathResult findPath(BlockPos start, BlockPos goal, WorldOracle world, PathOptions options) {
        Comparator<PathNode> cheapestFirst = Comparator
                .comparingDouble((PathNode node) -> node.fCost)
                // among equal estimates prefer the node that already walked further:
                // without this, open ground turns into a breadth-first sweep
                .thenComparingDouble(node -> -node.gCost);

        PriorityQueue<PathNode> open = new PriorityQueue<>(cheapestFirst);
        Map<BlockPos, Double> bestCost = new HashMap<>();
        Set<BlockPos> closed = new HashSet<>();

        PathNode startNode = new PathNode(start, PathNode.ActionType.WALK, null, 0, heuristic(start, goal));
        open.add(startNode);
        bestCost.put(start, 0.0);

        PathNode closest = startNode;
        int expanded = 0;

        while (!open.isEmpty() && expanded < options.maxNodes()) {
            PathNode current = open.poll();
            if (!closed.add(current.pos)) {
                continue; // a cheaper copy of this position was already expanded
            }
            expanded++;

            if (current.pos.equals(goal)) {
                return new PathResult(PathResult.Status.COMPLETE, reconstruct(current), expanded);
            }
            if (isCloser(current, closest)) {
                closest = current;
            }

            for (PathNode neighbor : expand(current, goal, world, options)) {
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
        if (partial.isEmpty()) {
            return new PathResult(PathResult.Status.FAILED, List.of(), expanded);
        }
        return new PathResult(PathResult.Status.PARTIAL, partial, expanded);
    }

    /**
     * Octile distance on the horizontal plane. Never overestimates: every edge
     * moves at most one block diagonally and costs at least as much.
     */
    private static double heuristic(BlockPos from, BlockPos goal) {
        int dx = Math.abs(goal.getX() - from.getX());
        int dz = Math.abs(goal.getZ() - from.getZ());
        return (dx + dz) + (SQRT2 - 2.0) * Math.min(dx, dz);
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

    private static List<PathNode> expand(PathNode from, BlockPos goal, WorldOracle world, PathOptions options) {
        List<PathNode> moves = new ArrayList<>();
        BlockPos p = from.pos;

        for (int[] dir : CARDINALS) {
            horizontal(moves, from, goal, world, options, dir[0], dir[1], 1.0, true);
        }
        for (int[] dir : DIAGONALS) {
            if (canCutCorner(p, dir[0], dir[1], world)) {
                horizontal(moves, from, goal, world, options, dir[0], dir[1], SQRT2, false);
            }
        }

        if (options.allowPillaring() && bodyFits(p.up(), world) && world.isPassable(p.up(2))) {
            add(moves, from, goal, p.up(), PathNode.ActionType.PILLAR, PILLAR_COST, world);
        }

        if (options.allowMining()) {
            BlockPos below = p.down();
            double breaking = world.breakCost(below);
            if (world.isSolid(below) && Double.isFinite(breaking) && standable(below, world)) {
                add(moves, from, goal, below, PathNode.ActionType.MINE_DOWN,
                        MINE_DOWN_SURCHARGE + breaking, world);
            }
        }

        return moves;
    }

    private static void horizontal(List<PathNode> moves, PathNode from, BlockPos goal, WorldOracle world,
            PathOptions options, int dx, int dz, double stepCost, boolean cardinal) {
        BlockPos p = from.pos;
        BlockPos target = p.add(dx, 0, dz);

        if (bodyFits(target, world)) {
            if (standable(target, world)) {
                double surcharge = world.isWater(target) ? WATER_SURCHARGE : 0.0;
                add(moves, from, goal, target, PathNode.ActionType.WALK, stepCost + surcharge, world);
                return;
            }

            BlockPos landing = firstFooting(target, world, options.maxFall());
            if (landing != null) {
                int drop = target.getY() - landing.getY();
                add(moves, from, goal, landing, PathNode.ActionType.FALL,
                        stepCost + drop * FALL_SURCHARGE_PER_BLOCK, world);
                return;
            }

            // only reached when there is no landing we would survive, which is
            // exactly when a gap is worth spending blocks on
            if (options.allowBridging() && cardinal) {
                add(moves, from, goal, target, PathNode.ActionType.BRIDGE,
                        stepCost + BRIDGE_SURCHARGE, world);
            }
            return;
        }

        if (!cardinal) {
            return; // diagonal jumps and diagonal mining are not reliable in vanilla movement
        }

        BlockPos stepUp = target.up();
        if (world.isSolid(target) && bodyFits(stepUp, world) && standable(stepUp, world)
                && world.isPassable(p.up(2))) {
            add(moves, from, goal, stepUp, PathNode.ActionType.JUMP, stepCost + JUMP_SURCHARGE, world);
            return;
        }

        if (options.allowMining() && standable(target, world)) {
            double breaking = world.breakCost(target) + world.breakCost(target.up());
            if (Double.isFinite(breaking)) {
                add(moves, from, goal, target, PathNode.ActionType.MINE,
                        stepCost + MINE_SURCHARGE + breaking, world);
            }
        }
    }

    private static void add(List<PathNode> moves, PathNode from, BlockPos goal, BlockPos pos,
            PathNode.ActionType action, double cost, WorldOracle world) {
        double total = cost + (nearHazard(pos, world) ? HAZARD_PROXIMITY_PENALTY : 0.0);
        moves.add(new PathNode(pos, action, from, from.gCost + total, heuristic(pos, goal)));
    }

    /** The player is two blocks tall, and neither of them may be something that hurts. */
    private static boolean bodyFits(BlockPos feet, WorldOracle world) {
        return world.isPassable(feet) && world.isPassable(feet.up())
                && !world.isHazard(feet) && !world.isHazard(feet.up());
    }

    /** Something to stand on, or water to swim in. */
    private static boolean standable(BlockPos feet, WorldOracle world) {
        if (world.isWater(feet)) {
            return true;
        }
        BlockPos support = feet.down();
        if (world.isHazard(support)) {
            return false;
        }
        return world.isSolid(support) || world.isWater(support);
    }

    /** Walking diagonally past a corner clips the block; require both sides open. */
    private static boolean canCutCorner(BlockPos p, int dx, int dz, WorldOracle world) {
        return bodyFits(p.add(dx, 0, 0), world) && bodyFits(p.add(0, 0, dz), world);
    }

    private static BlockPos firstFooting(BlockPos from, WorldOracle world, int maxFall) {
        for (int drop = 1; drop <= maxFall; drop++) {
            BlockPos below = from.down(drop);
            if (world.isSolid(below) || world.isWater(below)) {
                BlockPos landing = world.isWater(below) ? below : below.up();
                return bodyFits(landing, world) && standable(landing, world) ? landing : null;
            }
        }
        return null;
    }

    private static boolean nearHazard(BlockPos feet, WorldOracle world) {
        for (int[] dir : CARDINALS) {
            BlockPos side = feet.add(dir[0], 0, dir[1]);
            if (world.isHazard(side) || world.isHazard(side.up())) {
                return true;
            }
        }
        return world.isHazard(feet.down());
    }

    // --- adapter for the in-game callers ------------------------------------

    /**
     * @deprecated call {@link #findPath(BlockPos, BlockPos, WorldOracle, PathOptions)}
     *     and act on the {@link PathResult}; this drops the distinction between
     *     "no way there" and "got as close as it could".
     */
    @Deprecated
    public static List<PathNode> findPath(BlockPos start, BlockPos end, MinecraftClient client,
            boolean allowPillaring, boolean allowBridging) {
        if (client.world == null || client.player == null) {
            return null;
        }
        PathOptions options = new PathOptions(true, allowPillaring, allowBridging,
                PathOptions.DEFAULT_MAX_FALL, PathOptions.DEFAULT_MAX_NODES);
        PathResult result = findPath(start, end, new MinecraftWorldOracle(client), options);
        return result.isUsable() ? result.nodes() : null;
    }
}
