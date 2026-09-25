package com.example.beacraft.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** BeaCraft's own A*. Always available, and answers immediately. */
public final class LegacyPlanner implements PathPlanner {

    private final Minecraft client;
    private PathResult pending;

    public LegacyPlanner(Minecraft client) {
        this.client = client;
    }

    @Override
    public String name() {
        return "beacraft";
    }

    @Override
    public void request(BlockPos from, BlockPos to, PathOptions options) {
        request(from, to, 0.0, options);
    }

    @Override
    public void request(BlockPos from, BlockPos to, double range, PathOptions options) {
        if (client.level == null || client.player == null) {
            pending = new PathResult(PathResult.Status.FAILED, java.util.List.of(), 0);
            return;
        }
        pending = Pathfinder.findPath(from, to, range, new MinecraftWorldOracle(client), options);
    }

    @Override
    public PathResult poll() {
        PathResult result = pending;
        pending = null;
        return result;
    }

    @Override
    public void cancel() {
        pending = null;
    }
}
