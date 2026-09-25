package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

/**
 * Everything the pathfinder is allowed to know about the world.
 *
 * <p>The planner talks to this and never to {@code Minecraft}, so it can
 * be exercised against a hand-built world in unit tests.
 */
public interface WorldOracle {

    /** A block the player's body cannot move into and can stand on top of. */
    boolean isSolid(BlockPos pos);

    /** A block the player's body can occupy: air, water, carpets, snow layers. */
    boolean isPassable(BlockPos pos);

    boolean isWater(BlockPos pos);

    /** Lava, fire, magma, cactus, powder snow — passable, and never worth it. */
    boolean isHazard(BlockPos pos);

    /**
     * Cost of mining this block relative to one step of walking.
     * {@link Double#POSITIVE_INFINITY} for bedrock and anything else that will
     * never break.
     */
    double breakCost(BlockPos pos);

    /** Taller than a block, like a fence or a wall: nothing she can jump onto or stand on. */
    default boolean isTall(BlockPos pos) {
        return false;
    }

    /** A door or fence gate she opens by hand: a way through, not a wall to dig. */
    default boolean isOpenable(BlockPos pos) {
        return false;
    }
}
