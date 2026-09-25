package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The blocks that belong with the one she was told to mine: a tree, an ore vein.
 *
 * <p>Connected means touching, edges and corners included (26 neighbours), which
 * is how logs of one tree and ores of one vein sit. A box of 9×9×9 around every
 * block used to reach across the gap into the next tree, and the next, up to
 * two hundred blocks.
 */
public final class VeinSearch {

    public static final int MAX_BLOCKS = 64;

    private VeinSearch() {
    }

    /** {@code start} first, then its vein nearest-first by steps, at most {@code cap} blocks. */
    public static List<BlockPos> connected(BlockPos start, Predicate<BlockPos> sameKind, int cap) {
        List<BlockPos> out = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        queue.add(start);
        seen.add(start);
        while (!queue.isEmpty() && out.size() < cap) {
            BlockPos current = queue.poll();
            out.add(current);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        BlockPos next = current.offset(dx, dy, dz);
                        if (seen.add(next) && sameKind.test(next)) {
                            queue.add(next);
                        }
                    }
                }
            }
        }
        return out;
    }
}
