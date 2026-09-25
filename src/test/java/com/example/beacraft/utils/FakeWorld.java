package com.example.beacraft.utils;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;

/**
 * A world built by hand for tests: an infinite floor at {@code floorY} and
 * whatever blocks each test places on top of it.
 */
final class FakeWorld implements WorldOracle {

    /** MAGMA is the interesting one: solid enough to stand on, and it hurts. A DOOR is a wall you open, a FENCE one too tall to climb. */
    enum Kind { AIR, SOLID, WATER, LAVA, MAGMA, DOOR, FENCE }

    private final int floorY;
    private final Map<BlockPos, Kind> overrides = new HashMap<>();
    private final Map<BlockPos, Double> hardness = new HashMap<>();

    private FakeWorld(int floorY) {
        this.floorY = floorY;
    }

    /** Solid everywhere at {@code y} and below, air above. */
    static FakeWorld flatGroundAt(int y) {
        return new FakeWorld(y);
    }

    /** No floor at all: everything is air unless a test says otherwise. */
    static FakeWorld empty() {
        return new FakeWorld(Integer.MIN_VALUE);
    }

    FakeWorld put(Kind kind, BlockPos... positions) {
        for (BlockPos pos : positions) {
            overrides.put(pos, kind);
        }
        return this;
    }

    /** A solid wall spanning the given inclusive box. */
    FakeWorld box(Kind kind, int x0, int y0, int z0, int x1, int y1, int z1) {
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    overrides.put(new BlockPos(x, y, z), kind);
                }
            }
        }
        return this;
    }

    FakeWorld hardness(double cost, BlockPos... positions) {
        for (BlockPos pos : positions) {
            hardness.put(pos, cost);
        }
        return this;
    }

    private Kind kindAt(BlockPos pos) {
        Kind override = overrides.get(pos);
        if (override != null) {
            return override;
        }
        return pos.getY() <= floorY ? Kind.SOLID : Kind.AIR;
    }

    @Override
    public boolean isSolid(BlockPos pos) {
        Kind kind = kindAt(pos);
        return kind == Kind.SOLID || kind == Kind.MAGMA || kind == Kind.DOOR || kind == Kind.FENCE;
    }

    @Override
    public boolean isPassable(BlockPos pos) {
        return !isSolid(pos);
    }

    @Override
    public boolean isWater(BlockPos pos) {
        return kindAt(pos) == Kind.WATER;
    }

    @Override
    public boolean isHazard(BlockPos pos) {
        Kind kind = kindAt(pos);
        return kind == Kind.LAVA || kind == Kind.MAGMA;
    }

    @Override
    public boolean isTall(BlockPos pos) {
        return kindAt(pos) == Kind.FENCE;
    }

    @Override
    public boolean isOpenable(BlockPos pos) {
        return kindAt(pos) == Kind.DOOR;
    }

    @Override
    public double breakCost(BlockPos pos) {
        if (!isSolid(pos)) {
            return 0.0;
        }
        if (kindAt(pos) == Kind.DOOR) {
            return Double.POSITIVE_INFINITY; // protected: a path goes through it, never breaks it
        }
        return hardness.getOrDefault(pos, 1.0);
    }
}
