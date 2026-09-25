package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Where she can stand to reach a block with her hand.
 *
 * <p>Any cell within reach counts, not only the twelve touching the block: a
 * half-cut tree leaves logs floating over air, and with only the neighbours to
 * choose from there was nowhere to stand, the log was skipped, found again, and
 * skipped again every tick.
 */
public final class StandingSpots {

    /** Eye height of a standing player. */
    public static final double EYE = 1.62;

    /** What survival reach is measured against here: the centre of the block, with a margin. */
    public static final double REACH = 4.3;

    private StandingSpots() {
    }

    /** Can a body stand in {@code feet}: room for it, ground under it, nothing that burns. */
    public static boolean standable(BlockPos feet, WorldOracle world) {
        return world.isPassable(feet) && world.isPassable(feet.above()) && world.isSolid(feet.below())
                && !world.isHazard(feet) && !world.isHazard(feet.above()) && !world.isHazard(feet.below());
    }

    /** Is {@code target} within reach of someone standing in {@code feet}? */
    public static boolean reaches(BlockPos feet, BlockPos target, double reach) {
        double ex = feet.getX() + 0.5;
        double ey = feet.getY() + EYE;
        double ez = feet.getZ() + 0.5;
        double dx = target.getX() + 0.5 - ex;
        double dy = target.getY() + 0.5 - ey;
        double dz = target.getZ() + 0.5 - ez;
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    /**
     * Every cell she could mine or place at {@code target} from, nearest to
     * {@code from} first. Never inside the target, and never on top of it:
     * breaking the block under her own feet is digging down, not reaching.
     */
    public static List<BlockPos> around(BlockPos target, WorldOracle world, double reach, BlockPos from) {
        int r = (int) Math.ceil(reach);
        List<BlockPos> out = new ArrayList<>();
        for (int dx = -r; dx <= r; dx++) {
            for (int dy = -r - 2; dy <= r; dy++) {
                for (int dz = -r; dz <= r; dz++) {
                    BlockPos feet = target.offset(dx, dy, dz);
                    if (feet.equals(target) || feet.above().equals(target) || feet.below().equals(target)) {
                        continue;
                    }
                    if (reaches(feet, target, reach) && standable(feet, world)) {
                        out.add(feet);
                    }
                }
            }
        }
        out.sort(Comparator.comparingDouble((BlockPos p) -> p.distSqr(from))
                .thenComparingDouble(p -> p.distSqr(target))
                .thenComparing(BlockPos::asLong));
        return out;
    }

    /** A block with open air (or water) on at least one side: one she can get at without digging. */
    public static boolean exposed(BlockPos pos, WorldOracle world) {
        return world.isPassable(pos.above()) || world.isPassable(pos.below())
                || world.isPassable(pos.north()) || world.isPassable(pos.south())
                || world.isPassable(pos.east()) || world.isPassable(pos.west());
    }
}
