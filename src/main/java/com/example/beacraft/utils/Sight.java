package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * What she can hit of a block from where her eyes are, the way a player's
 * crosshair would: a point on a face she sees, or the block in the way.
 *
 * <p>The server only measures the distance to a block it is told to break,
 * never what lies between (bytecode, 26.2:
 * {@code ServerPlayerGameMode.handleBlockBreakAction}), so without this she
 * mined logs straight through the leaves around them.
 */
public final class Sight {

    /** The first block a straight line from {@code from} to {@code to} meets, or null (or a miss) for none. */
    @FunctionalInterface
    public interface Ray {
        BlockHitResult cast(Vec3 from, Vec3 to);
    }

    /**
     * Where to aim and which face that is; {@code blockedBy} is the block she
     * would hit instead, when no point of the target is in sight.
     */
    public record View(Vec3 aim, Direction face, BlockPos blockedBy) {
    }

    // how far past a face the ray goes, so it ends inside the block it aims at
    private static final double PAST = 0.05;
    // where on a face the other points sit, as a share of its width
    private static final double[] SPOTS = { 0.2, 0.8 };

    private Sight() {
    }

    /**
     * @param box the target's outline in world coordinates: a torch is aimed at
     *            where the torch is, not at the empty rest of its cell
     */
    public static View look(Vec3 eyes, BlockPos target, AABB box, Ray ray) {
        View blocked = null;
        for (Direction face : facesToward(eyes, box)) {
            for (Vec3 point : pointsOn(box, face)) {
                Vec3 past = point.add(point.subtract(eyes).normalize().scale(PAST));
                BlockHitResult hit = ray.cast(eyes, past);
                if (hit == null || hit.getType() == HitResult.Type.MISS) {
                    continue;
                }
                if (hit.getBlockPos().equals(target)) {
                    return new View(point, hit.getDirection(), null);
                }
                if (blocked == null) {
                    blocked = new View(point, face, hit.getBlockPos().immutable());
                }
            }
        }
        if (blocked != null) {
            return blocked;
        }
        // no ray answered either way (an outline no line reaches): the middle of the near face, as always
        Direction face = toward(box.getCenter(), eyes);
        return new View(pointsOn(box, face).get(0), face, null);
    }

    /** The faces whose outside she is on, the one she is furthest out from first. */
    static List<Direction> facesToward(Vec3 eyes, AABB box) {
        record Gap(Direction face, double by) {
        }
        List<Gap> gaps = new ArrayList<>(List.of(
                new Gap(Direction.WEST, box.minX - eyes.x), new Gap(Direction.EAST, eyes.x - box.maxX),
                new Gap(Direction.DOWN, box.minY - eyes.y), new Gap(Direction.UP, eyes.y - box.maxY),
                new Gap(Direction.NORTH, box.minZ - eyes.z), new Gap(Direction.SOUTH, eyes.z - box.maxZ)));
        gaps.removeIf(g -> g.by() <= 0);
        gaps.sort(Comparator.comparingDouble(Gap::by).reversed());
        return gaps.stream().map(Gap::face).toList();
    }

    /** The middle of a face first, then four points towards its corners. */
    static List<Vec3> pointsOn(AABB box, Direction face) {
        List<Vec3> out = new ArrayList<>();
        out.add(onFace(box, face, 0.5, 0.5));
        for (double u : SPOTS) {
            for (double v : SPOTS) {
                out.add(onFace(box, face, u, v));
            }
        }
        return out;
    }

    private static Vec3 onFace(AABB box, Direction face, double u, double v) {
        double x = lerp(box.minX, box.maxX, u);
        double y = lerp(box.minY, box.maxY, face.getAxis() == Direction.Axis.X ? u : v);
        double z = lerp(box.minZ, box.maxZ, v);
        return switch (face) {
            case WEST -> new Vec3(box.minX, y, z);
            case EAST -> new Vec3(box.maxX, y, z);
            case DOWN -> new Vec3(x, box.minY, z);
            case UP -> new Vec3(x, box.maxY, z);
            case NORTH -> new Vec3(x, y, box.minZ);
            case SOUTH -> new Vec3(x, y, box.maxZ);
        };
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    /** The face of a box that points at her eyes, by the largest offset from its centre. */
    public static Direction toward(Vec3 center, Vec3 eyes) {
        double vx = eyes.x - center.x;
        double vy = eyes.y - center.y;
        double vz = eyes.z - center.z;
        double ax = Math.abs(vx);
        double ay = Math.abs(vy);
        double az = Math.abs(vz);
        if (ax > ay && ax > az) {
            return vx > 0 ? Direction.EAST : Direction.WEST;
        }
        if (ay > ax && ay > az) {
            return vy > 0 ? Direction.UP : Direction.DOWN;
        }
        return vz > 0 ? Direction.SOUTH : Direction.NORTH;
    }
}
