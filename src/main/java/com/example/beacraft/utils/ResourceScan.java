package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

import java.util.Map;
import java.util.TreeMap;

/**
 * What useful blocks there are around her, one line per kind: how many, the
 * nearest, and the nearest she can get at without digging.
 *
 * <p>The old picture stopped four blocks out and named only a fixed list of
 * "interesting" blocks, which left out trees, stone and sand: a tree seven
 * blocks away did not exist for the body.
 */
public final class ResourceScan {

    /** The world as the scan sees it: a kind name for a block worth reporting, or null. */
    public interface Blocks {
        String kindAt(BlockPos pos);

        /** Air or water: a side she can reach the block from. */
        boolean open(BlockPos pos);
    }

    /** One kind of block in sight. {@code exposed} is null when every one of them is buried. */
    public record Seen(int count, BlockPos nearest, double distance, BlockPos exposed, double exposedDistance) {
    }

    private ResourceScan() {
    }

    /** Every block in the cube of {@code radius} around {@code origin}, grouped by kind. */
    public static Map<String, Seen> scan(BlockPos origin, int radius, Blocks world) {
        Map<String, int[]> counts = new TreeMap<>();
        Map<String, BlockPos> nearest = new TreeMap<>();
        Map<String, Double> nearestD = new TreeMap<>();
        Map<String, BlockPos> exposed = new TreeMap<>();
        Map<String, Double> exposedD = new TreeMap<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = origin.offset(dx, dy, dz);
                    String kind = world.kindAt(p);
                    if (kind == null) {
                        continue;
                    }
                    counts.computeIfAbsent(kind, k -> new int[1])[0]++;
                    double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
                    if (d < nearestD.getOrDefault(kind, Double.MAX_VALUE)) {
                        nearest.put(kind, p);
                        nearestD.put(kind, d);
                    }
                    // the neighbours are only looked at for a block that would be the new nearest open one
                    if (d < exposedD.getOrDefault(kind, Double.MAX_VALUE) && isExposed(p, world)) {
                        exposed.put(kind, p);
                        exposedD.put(kind, d);
                    }
                }
            }
        }
        Map<String, Seen> out = new TreeMap<>();
        for (Map.Entry<String, int[]> e : counts.entrySet()) {
            String k = e.getKey();
            out.put(k, new Seen(e.getValue()[0], nearest.get(k), nearestD.get(k), exposed.get(k),
                    exposedD.getOrDefault(k, -1.0)));
        }
        return out;
    }

    private static boolean isExposed(BlockPos p, Blocks world) {
        return world.open(p.above()) || world.open(p.below()) || world.open(p.north()) || world.open(p.south())
                || world.open(p.east()) || world.open(p.west());
    }
}
