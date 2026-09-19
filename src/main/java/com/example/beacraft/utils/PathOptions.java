package com.example.beacraft.utils;

/** What the planner is allowed to do to get there. */
public record PathOptions(
        boolean allowMining,
        boolean allowPillaring,
        boolean allowBridging,
        int maxFall,
        int maxNodes) {

    public static final int DEFAULT_MAX_NODES = 15_000;
    public static final int DEFAULT_MAX_FALL = 3;

    public static PathOptions walkOnly() {
        return new PathOptions(false, false, false, DEFAULT_MAX_FALL, DEFAULT_MAX_NODES);
    }

    public static PathOptions full() {
        return new PathOptions(true, true, true, DEFAULT_MAX_FALL, DEFAULT_MAX_NODES);
    }

    public PathOptions withMaxNodes(int nodes) {
        return new PathOptions(allowMining, allowPillaring, allowBridging, maxFall, nodes);
    }

    public PathOptions withMining(boolean mining) {
        return new PathOptions(mining, allowPillaring, allowBridging, maxFall, maxNodes);
    }
}
