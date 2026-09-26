package com.example.beacraft.utils;

import org.slf4j.Logger;

import java.util.HashMap;
import java.util.Map;

/**
 * Runs one part of the tick so that its failure stays its own.
 *
 * <p>An exception out of the client tick event is a Minecraft crash report,
 * and a crashed client is a stream that went black. A part that fails is
 * logged with its stack, the rest of the tick goes on, and a part that fails
 * on every tick is logged again only every so often.
 */
public final class Guard {

    // a part failing every tick would otherwise write twenty stacks a second
    static final long QUIET_MS = 10_000;

    private final Logger logger;
    private final Map<String, Long> lastLogged = new HashMap<>();
    private final Map<String, Integer> quiet = new HashMap<>();
    private final java.util.function.LongSupplier clock;

    public Guard(Logger logger) {
        this(logger, System::currentTimeMillis);
    }

    Guard(Logger logger, java.util.function.LongSupplier clock) {
        this.logger = logger;
        this.clock = clock;
    }

    /** @return false when the part threw */
    public boolean run(String part, Runnable work) {
        try {
            work.run();
            return true;
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            report(part, e);
            return false;
        }
    }

    private void report(String part, Throwable e) {
        long now = clock.getAsLong();
        Long last = lastLogged.get(part);
        if (last != null && now - last < QUIET_MS) {
            quiet.merge(part, 1, Integer::sum);
            return;
        }
        int missed = quiet.getOrDefault(part, 0);
        quiet.remove(part);
        lastLogged.put(part, now);
        logger.error(part + " failed" + (missed > 0 ? " (and " + missed + " more times since the last report)" : ""), e);
    }
}
