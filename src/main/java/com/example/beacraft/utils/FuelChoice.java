package com.example.beacraft.utils;

import java.util.List;

/**
 * Which fuel to burn for a number of smelts, and how much of it.
 *
 * <p>The one that covers the whole job with the least burn left over, so one
 * raw iron does not eat a whole coal when a plank would do; ties go to the
 * longer-burning fuel. When nothing covers it all, the fuel that burns longest
 * in total, for as many smelts as it lasts.
 */
public final class FuelChoice {

    /** A fuel she carries: how many she can spare and how long one burns, in ticks. */
    public record Option(String id, int spare, int burnTicks) {
    }

    /** The pick: which fuel, how many items of it, and how many smelts it will cover. */
    public record Pick(String id, int items, int smelts) {
    }

    private FuelChoice() {
    }

    /** @return null when nothing burns long enough for a single smelt */
    public static Pick choose(List<Option> options, int smelts, int ticksPerSmelt) {
        long need = (long) smelts * ticksPerSmelt;
        Option best = null;
        long bestWaste = Long.MAX_VALUE;
        Option most = null;
        for (Option o : options) {
            if (o.spare() <= 0 || o.burnTicks() <= 0) {
                continue;
            }
            long total = (long) o.spare() * o.burnTicks();
            if (total >= need) {
                long items = (need + o.burnTicks() - 1) / o.burnTicks();
                long waste = items * o.burnTicks() - need;
                if (best == null || waste < bestWaste || waste == bestWaste && o.burnTicks() > best.burnTicks()) {
                    best = o;
                    bestWaste = waste;
                }
            }
            if (most == null || total > (long) most.spare() * most.burnTicks()) {
                most = o;
            }
        }
        if (best != null) {
            return new Pick(best.id(), (int) ((need + best.burnTicks() - 1) / best.burnTicks()), smelts);
        }
        if (most == null) {
            return null;
        }
        int covered = (int) ((long) most.spare() * most.burnTicks() / ticksPerSmelt);
        if (covered <= 0) {
            return null;
        }
        return new Pick(most.id(), (int) (((long) covered * ticksPerSmelt + most.burnTicks() - 1) / most.burnTicks()),
                covered);
    }
}
