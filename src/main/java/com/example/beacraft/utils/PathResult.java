package com.example.beacraft.utils;

import java.util.List;

/** The outcome of one search: what to walk, and how far it really gets. */
public record PathResult(Status status, List<PathNode> nodes, int nodesEvaluated) {

    public enum Status {
        /** The path reaches the goal. */
        COMPLETE,
        /** The goal is unreachable or too expensive; this gets as close as it can. */
        PARTIAL,
        /** Nothing was reachable at all — the player is walled in. */
        FAILED
    }

    public boolean isUsable() {
        return status != Status.FAILED && !nodes.isEmpty();
    }
}
