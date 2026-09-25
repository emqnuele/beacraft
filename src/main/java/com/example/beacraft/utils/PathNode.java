package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

public class PathNode {
    public final BlockPos pos;
    public final ActionType action;
    public final PathNode parent;
    public final double gCost;
    public final double hCost;
    public final double fCost;

    public enum ActionType {
        WALK,
        JUMP,
        FALL,
        MINE,
        PLACE, // Simple place
        PILLAR,
        MINE_DOWN,
        BRIDGE, // Speed bridge
        OPEN // through a door or gate, opened first
    }

    public PathNode(BlockPos pos, ActionType action, PathNode parent, double gCost, double hCost) {
        this.pos = pos;
        this.action = action;
        this.parent = parent;
        this.gCost = gCost;
        this.hCost = hCost;
        this.fCost = gCost + hCost;
    }

    @Override
    public boolean equals(Object obj) {
        if (obj instanceof PathNode) {
            PathNode other = (PathNode) obj;
            return this.pos.equals(other.pos);
        }
        return false;
    }

    @Override
    public int hashCode() {
        return pos.hashCode();
    }
}
