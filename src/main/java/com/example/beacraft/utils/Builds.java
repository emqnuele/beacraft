package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Whether a block belongs to someone's build, so that gathering leaves it alone.
 *
 * <p>Looking for wood she used to take whatever counted as a log: the stripped
 * logs of a wall, the beam a lantern hung from, the porch of a house. A block
 * is someone's when any of these holds:
 * <ul>
 *   <li>it was worked by a hand: stripped logs and logs with bark on every side
 *       (oak_wood, crimson_hyphae) do not grow;</li>
 *   <li>it stands near what people set down to live with: a door, a bed, a
 *       chest, a furnace, a lantern, a pane ({@link #MARKERS}), unless she set
 *       that down herself;</li>
 *   <li>it is a log of a "tree" without a leaf that grew: leaves set down by a
 *       hand are marked persistent, and a column of logs with none is a wall.</li>
 * </ul>
 * Torches are not a sign of a home: every cave someone walked through has them.
 */
public final class Builds {

    /** How far from a door, a bed or a chest the house is assumed to reach. */
    public static final int REACH_XZ = 6;
    public static final int REACH_Y = 4;

    /** What people set down to live with: ids, #tags or *suffixes, read by {@link ProtectedBlocks}. */
    public static final List<String> MARKERS = List.of(
            "#minecraft:doors", "#minecraft:beds", "#minecraft:fence_gates", "#minecraft:shulker_boxes",
            "#minecraft:copper_chests", "#minecraft:lanterns", "#minecraft:all_signs",
            "chest", "trapped_chest", "barrel", "furnace", "blast_furnace", "smoker", "crafting_table",
            "glass_pane", "*_glass_pane", "lectern", "bookshelf", "anvil", "brewing_stand", "flower_pot");

    /** The world as this needs it. */
    public interface World {
        /** The block's id without {@code minecraft:}. */
        String id(BlockPos pos);

        /** A door, a bed, a chest... anything of {@link #MARKERS}. */
        boolean marker(BlockPos pos);

        /** She set it down herself: her own table is no one else's house. */
        boolean hers(BlockPos pos);

        /** Leaves that grew there (not persistent), or the wart blocks of a nether fungus. */
        boolean grownLeaves(BlockPos pos);
    }

    private Builds() {
    }

    /** Stripped, or bark on every side: no tree grows it. */
    public static boolean worked(String id) {
        String s = id.toLowerCase(Locale.ROOT);
        return s.startsWith("stripped_") || s.endsWith("_wood") || s.endsWith("_hyphae");
    }

    /** A trunk of a tree or a fungus, the kind of block that only counts with its leaves. */
    public static boolean trunk(String id) {
        // a huge mushroom's stem has no leaves at all
        return id.endsWith("_log") || id.endsWith("_stem") && !id.equals("mushroom_stem");
    }

    /** Every marker in the box around {@code blocks}, widened by the reach of a house, that is not hers. */
    public static List<BlockPos> markersAround(Collection<BlockPos> blocks, World world) {
        List<BlockPos> out = new ArrayList<>();
        if (blocks.isEmpty()) {
            return out;
        }
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (BlockPos p : blocks) {
            x0 = Math.min(x0, p.getX());
            y0 = Math.min(y0, p.getY());
            z0 = Math.min(z0, p.getZ());
            x1 = Math.max(x1, p.getX());
            y1 = Math.max(y1, p.getY());
            z1 = Math.max(z1, p.getZ());
        }
        for (int x = x0 - REACH_XZ; x <= x1 + REACH_XZ; x++) {
            for (int y = y0 - REACH_Y; y <= y1 + REACH_Y; y++) {
                for (int z = z0 - REACH_XZ; z <= z1 + REACH_XZ; z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (world.marker(p) && !world.hers(p)) {
                        out.add(p);
                    }
                }
            }
        }
        return out;
    }

    /** The first of {@code markers} within a house's reach of {@code pos}, or null. */
    public static BlockPos near(BlockPos pos, List<BlockPos> markers) {
        for (BlockPos m : markers) {
            if (Math.abs(m.getX() - pos.getX()) <= REACH_XZ && Math.abs(m.getZ() - pos.getZ()) <= REACH_XZ
                    && Math.abs(m.getY() - pos.getY()) <= REACH_Y) {
                return m;
            }
        }
        return null;
    }

    /** Whether any of {@code logs} touches a leaf that grew, edges and corners included. */
    public static boolean grown(Collection<BlockPos> logs, World world) {
        for (BlockPos log : logs) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (world.grownLeaves(log.offset(dx, dy, dz))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /**
     * Why the block at {@code pos}, with the rest of its tree or vein, is someone's, or null
     * when it is hers to take. The reason reads after the block: "oak_log at (1, 2, 3) " + it.
     */
    public static String whose(BlockPos pos, Collection<BlockPos> vein, World world) {
        if (world.hers(pos)) {
            return null;
        }
        String why = someones(pos, world);
        if (why != null) {
            return why;
        }
        if (trunk(world.id(pos)) && !grown(vein.isEmpty() ? List.of(pos) : vein, world)) {
            return "has no leaves that grew on it: a log set down by a hand, part of someone's build";
        }
        return null;
    }

    /**
     * Why the one block at {@code pos} is part of someone's place, or null: worked by a hand,
     * set down to use, or within a house's reach of a door, a bed, a chest that is not hers.
     */
    public static String someones(BlockPos pos, World world) {
        if (world.hers(pos)) {
            return null; // she set it down: hers to take up again
        }
        String id = world.id(pos);
        if (worked(id)) {
            return "was worked by a hand (" + id + "): it is part of someone's build";
        }
        if (world.marker(pos)) {
            return "is something someone set down to use";
        }
        BlockPos m = near(pos, markersAround(List.of(pos), world));
        if (m != null) {
            return "is next to someone's " + world.id(m) + " at " + Fmt.pos(m) + ": it is part of their place";
        }
        return null;
    }

    /** {@code vein} without the blocks a house reaches and the worked ones: what is fair to take of it. */
    public static List<BlockPos> fair(List<BlockPos> vein, World world) {
        List<BlockPos> markers = markersAround(vein, world);
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : vein) {
            if (world.hers(p) || !worked(world.id(p)) && near(p, markers) == null) {
                out.add(p);
            }
        }
        return out;
    }
}
