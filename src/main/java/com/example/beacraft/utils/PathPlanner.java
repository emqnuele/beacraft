package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

/**
 * Something that works out how to get somewhere.
 *
 * <p>Planning is asked for and then collected, because not every planner answers
 * in one tick: BeaCraft's own search does, Baritone spreads the work over
 * several. Walking the result is never the planner's job — that stays with the
 * skills, which is what keeps Bea moving like Bea.
 */
public interface PathPlanner {

    /** What to call this in logs and in the handshake. */
    String name();

    /** Ask for a route. Replaces whatever was being planned before. */
    void request(BlockPos from, BlockPos to, PathOptions options);

    /** Ask for a route to anywhere within {@code range} blocks of {@code to}. */
    default void request(BlockPos from, BlockPos to, double range, PathOptions options) {
        request(from, to, options);
    }

    /** The finished plan, or null while it is still being worked out. */
    PathResult poll();

    /** Forget the request; nothing further will be returned for it. */
    void cancel();

    /**
     * True when this planner also drives the player itself, so the skills should
     * keep their hands off the keys and just wait for it to arrive.
     */
    default boolean walksByItself() {
        return false;
    }

    /** Still on its way. Only meaningful when {@link #walksByItself()}. */
    default boolean stillWalking() {
        return false;
    }
}
