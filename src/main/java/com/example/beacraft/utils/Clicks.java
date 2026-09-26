package com.example.beacraft.utils;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Clicks in a screen, one at a time, at the pace of a hand.
 *
 * <p>A skill queues what it wants done as steps. A step that clicks costs a
 * {@link Pace#click()} gap before the next one; a step that only looks (finds
 * the next slot, counts what moved) costs nothing, and may queue the clicks it
 * decided on with {@link #now}. Every step reads the screen as it is when it
 * runs, which the client updates the moment a click is sent, so a plan never
 * acts on a slot that has already changed.
 */
public final class Clicks {

    /** One piece of work in the screen: true when it clicked. */
    @FunctionalInterface
    public interface Step {
        boolean run();
    }

    private final Deque<Step> steps = new ArrayDeque<>();
    private int wait;

    /** The screen just opened: a look at it before the first click. */
    public void opened() {
        wait = Math.max(wait, Pace.look());
    }

    /** Queues a step after everything already queued. */
    public Clicks then(Step step) {
        steps.addLast(step);
        return this;
    }

    /** Queues steps ahead of the rest, in this order: for a step that expands into clicks. */
    public void now(Step... next) {
        for (int i = next.length - 1; i >= 0; i--) {
            steps.addFirst(next[i]);
        }
    }

    public void tick() {
        if (wait > 0) {
            wait--;
            return;
        }
        while (!steps.isEmpty()) {
            if (steps.pollFirst().run()) {
                wait = Pace.click();
                return;
            }
        }
    }

    /** Nothing left to do, and the hand has come to rest after the last click. */
    public boolean idle() {
        return steps.isEmpty() && wait == 0;
    }

    public void clear() {
        steps.clear();
        wait = 0;
    }
}
