package com.example.beacraft.utils;

import java.util.*;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

public class Pathfinder {
    private static final int MAX_NODES = 50000;

    public static List<PathNode> findPath(BlockPos start, BlockPos end, MinecraftClient client,
            boolean allowPillaring, boolean allowBridging) {
        if (client.world == null)
            return null;

        PriorityQueue<PathNode> openSet = new PriorityQueue<>(Comparator.comparingDouble(n -> n.fCost));
        Map<BlockPos, PathNode> closedSet = new HashMap<>();

        PathNode startNode = new PathNode(start, PathNode.ActionType.WALK, null, 0, start.getSquaredDistance(end));
        openSet.add(startNode);
        closedSet.put(start, startNode);

        int nodesEvaluated = 0;

        while (!openSet.isEmpty()) {
            if (nodesEvaluated++ > MAX_NODES)
                break;

            PathNode current = openSet.poll();
            if (current.pos.equals(end)) {
                return reconstructPath(current);
            }

            for (PathNode neighbor : getNeighbors(current, client, allowPillaring, allowBridging)) {
                double hCost = Math.sqrt(neighbor.pos.getSquaredDistance(end));

                if (!closedSet.containsKey(neighbor.pos) || neighbor.gCost < closedSet.get(neighbor.pos).gCost) {
                    closedSet.put(neighbor.pos, neighbor);
                    openSet.add(neighbor);
                }
            }
        }

        return null;
    }

    private static List<PathNode> reconstructPath(PathNode endNode) {
        List<PathNode> path = new ArrayList<>();
        PathNode current = endNode;
        while (current != null) {
            path.add(current);
            current = current.parent;
        }
        Collections.reverse(path);
        if (path.size() > 0)
            path.remove(0);
        return path;
    }

    private static List<PathNode> getNeighbors(PathNode current, MinecraftClient client, boolean allowPillaring,
            boolean allowBridging) {
        List<PathNode> neighbors = new ArrayList<>();
        BlockPos p = current.pos;

        int[][] dirs = { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } };

        for (int[] d : dirs) {
            BlockPos target = p.add(d[0], 0, d[1]);

            // 1. WALK
            // Check feet (target) and head (target.up())
            // ALLOW walking if ground is solid OR WATER (swimming)
            if (isPassable(target, client) && isPassable(target.up(), client)
                    && (isSolid(target.down(), client) || isWater(target.down(), client))) {
                neighbors.add(new PathNode(target, PathNode.ActionType.WALK, current, current.gCost + 1, 0));
                continue;
            }

            // 2. JUMP
            BlockPos up = target.up();
            // Check feet (target is solid wall), land (up is passable), head (up.up is
            // passable)
            if (isSolid(target, client) && isPassable(up, client) && isPassable(up.up(), client)) {
                neighbors.add(new PathNode(up, PathNode.ActionType.JUMP, current, current.gCost + 2, 0));
                continue;
            }

            // 3. FALL
            if (isPassable(target, client) && isPassable(target.up(), client)) {
                for (int i = 1; i <= 3; i++) {
                    BlockPos below = target.down(i);
                    // Check if we found ground or water
                    if (isSolid(below, client) || isWater(below, client)) {
                        BlockPos land = below.up();
                        // Verify we can fit in the landing spot
                        if (isPassable(land, client) && isPassable(land.up(), client)) {
                            // Verify path down is clear
                            boolean clear = true;
                            for (int k = 1; k < i; k++) {
                                if (!isPassable(target.down(k), client)) {
                                    clear = false;
                                    break;
                                }
                            }
                            if (clear) {
                                neighbors.add(
                                        new PathNode(land, PathNode.ActionType.FALL, current, current.gCost + 1, 0));
                            }
                        }
                        break;
                    }
                }
            }

            // 4. MINE (Tunneling)
            // Allow mining if target or target.up is solid AND we have a floor.
            BlockPos targetUp = target.up();
            boolean needMine = isSolid(target, client) || isSolid(targetUp, client);

            if (needMine && isSolid(target.down(), client)) {
                neighbors.add(new PathNode(target, PathNode.ActionType.MINE, current, current.gCost + 4.0, 0));

                continue;
            }

            // 5. BRIDGE
            if (allowBridging) {
                if (isPassable(target, client) && isPassable(target.up(), client)
                        && isPassable(target.down(), client)) {
                    double cost = current.gCost + 2;

                    // Heuristic: Check if the void is "shallow" (ground within 4 blocks)
                    // User requirement: "Make it 4 blocks" - avoid bridging for small dips
                    boolean shallow = false;
                    for (int k = 2; k <= 5; k++) { // target.down() is air (k=1). Check k=2..5 (drop of 1..4 blocks
                                                   // below
                                                   // feet)
                        if (isSolid(target.down(k), client)) {
                            shallow = true;
                            break;
                        }
                    }

                    if (shallow) {
                        cost += 20; // Penalize bridging over shallow gaps to encourage falling/walking around
                    }

                    neighbors.add(new PathNode(target, PathNode.ActionType.BRIDGE, current, cost, 0));
                    continue;
                }
            }
        }

        // 6. PILLAR
        if (allowPillaring) {
            BlockPos up = p.up();
            if (isPassable(up, client) && isPassable(up.up(), client)) {
                neighbors.add(new PathNode(up, PathNode.ActionType.PILLAR, current, current.gCost + 3, 0));
            }
        }

        // 7. MINE DOWN
        BlockPos down = p.down();
        if (isSolid(down, client)) {
            neighbors.add(new PathNode(down, PathNode.ActionType.MINE_DOWN, current, current.gCost + 3, 0));
        }

        return neighbors;
    }

    private static boolean isPassable(BlockPos pos, MinecraftClient client) {
        BlockState s = client.world.getBlockState(pos);
        if (s.getCollisionShape(client.world, pos).isEmpty())
            return true;

        // Allow stepping on low blocks (like carpets, snow layers)
        return s.getCollisionShape(client.world, pos).getMax(Direction.Axis.Y) <= 0.625;
    }

    private static boolean isSolid(BlockPos pos, MinecraftClient client) {
        BlockState s = client.world.getBlockState(pos);
        if (s.getCollisionShape(client.world, pos).isEmpty())
            return false;

        return !s.getCollisionShape(client.world, pos).isEmpty();
    }

    private static boolean isWater(BlockPos pos, MinecraftClient client) {
        return client.world.getBlockState(pos).getFluidState().isIn(net.minecraft.registry.tag.FluidTags.WATER);
    }
}