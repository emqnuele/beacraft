package com.example.beacraft.utils;

/**
 * Notices when the body is moving but getting nowhere.
 *
 * <p>The old check asked whether the player had moved at all, which never fires
 * on the failure that actually happens: the walk key flickering on and off
 * around a node that is never registered as reached. The body rocks, so it is
 * never still, and nothing ever gives up. What matters is not motion, it is
 * ground gained.
 */
public final class ProgressWatch {

    private final int patienceTicks;
    private final double minImprovement;

    private double closestSoFar = Double.MAX_VALUE;
    private int ticksSinceGain;

    public ProgressWatch(int patienceTicks, double minImprovement) {
        this.patienceTicks = patienceTicks;
        this.minImprovement = minImprovement;
    }

    /** @return true once the target has stopped getting closer for too long */
    public boolean tick(double distanceToTarget) {
        if (distanceToTarget < closestSoFar - minImprovement) {
            closestSoFar = distanceToTarget;
            ticksSinceGain = 0;
            return false;
        }
        return ++ticksSinceGain > patienceTicks;
    }

    public void reset() {
        closestSoFar = Double.MAX_VALUE;
        ticksSinceGain = 0;
    }
}
