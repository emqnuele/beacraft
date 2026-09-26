package com.example.beacraft.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * BeaCraft's own A*. Always available. A short route is answered in the tick
 * it is asked for; a long one a slice a tick, so no frame waits on it.
 */
public final class LegacyPlanner implements PathPlanner {

    // about 8.5 ms a tick: 15,000 nodes took 83 to 89 ms in one go (measured, R-tower)
    static final int NODES_PER_TICK = 1_500;

    private final Minecraft client;
    private PathResult pending;
    private Pathfinder.Run running;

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
        running = null;
        pending = null;
        if (client.level == null || client.player == null) {
            pending = new PathResult(PathResult.Status.FAILED, java.util.List.of(), 0);
            return;
        }
        running = Pathfinder.start(from, to, range, new MinecraftWorldOracle(client), options);
    }

    @Override
    public PathResult poll() {
        if (pending == null && running != null) {
            pending = running.step(NODES_PER_TICK);
            if (pending != null) {
                running = null;
            }
        }
        PathResult result = pending;
        pending = null;
        return result;
    }

    @Override
    public void cancel() {
        pending = null;
        running = null;
    }
}
