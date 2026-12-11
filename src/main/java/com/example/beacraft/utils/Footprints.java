package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * What she has learned about the ground of a world by working it: the blocks
 * she set down herself, and the land where the server refused her.
 *
 * <p>Her own table beside a tree is not someone's house, so {@link Builds}
 * asks here before it leaves a tree alone. Land is kept by chunk: a claim, or
 * spawn protection, covers whole chunks, and a build that would cross one she
 * was refused on is stopped before it starts instead of halfway through. Kept
 * per server and dimension for as long as the game runs: a trip to the Nether
 * does not make her forget her own table.
 */
public final class Footprints {

    // a lot of building in one session; past it the oldest she set down are forgotten
    static final int MAX_HERS = 20000;

    private static final Map<String, Footprints> WORLDS = new HashMap<>();

    private final Set<BlockPos> hers = new LinkedHashSet<>();
    private final Set<Long> refused = new HashSet<>();

    Footprints() {
    }

    /** The footprints of one world, by a key naming the server and the dimension. */
    public static synchronized Footprints of(String world) {
        return WORLDS.computeIfAbsent(world, k -> new Footprints());
    }

    /** She set this block down. */
    public synchronized void placed(BlockPos pos) {
        BlockPos p = pos.immutable();
        hers.remove(p);
        hers.add(p);
        if (hers.size() > MAX_HERS) {
            hers.remove(hers.iterator().next());
        }
    }

    public synchronized boolean hers(BlockPos pos) {
        return hers.contains(pos);
    }

    /** The server refused her here: a block she placed taken back, or one she broke put back. */
    public synchronized void refusedAt(BlockPos pos) {
        refused.add(chunk(pos));
    }

    public synchronized boolean refused(BlockPos pos) {
        return refused.contains(chunk(pos));
    }

    /** The first of {@code cells} on land she was refused on, or null. */
    public synchronized BlockPos firstRefused(Collection<BlockPos> cells) {
        for (BlockPos c : cells) {
            if (refused.contains(chunk(c))) {
                return c;
            }
        }
        return null;
    }

    static long chunk(BlockPos pos) {
        return ((long) (pos.getX() >> 4) << 32) | ((pos.getZ() >> 4) & 0xffffffffL);
    }
}
