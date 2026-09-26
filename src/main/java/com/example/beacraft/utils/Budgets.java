package com.example.beacraft.utils;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * How long each action may run before the mod gives up on it and says why.
 *
 * <p>Always shorter than the agent's own wait for the same action: the other way
 * round the agent moved on while the mod kept going, and its late answer landed
 * on whatever was asked next. The table is announced in the handshake so the
 * agent can hold itself to it.
 */
public final class Budgets {

    public static final int DEFAULT_SECONDS = 45;

    private static final Map<String, Integer> SECONDS;
    // reflexes are not the agent's to wait for, so they are not announced
    private static final Map<String, Integer> REFLEX_SECONDS = Map.of(
            // a request asked for mid-fall is refused until the clutch is over: it must not hang on
            "reflex_clutch", 10);

    static {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("move_to", 90);
        m.put("find_block", 180);
        m.put("mine_block", 60);
        m.put("build", 600);
        m.put("craft_item", 30);
        m.put("smelt_item", 150);
        m.put("goto_player", 90);
        m.put("give_item", 90);
        m.put("move_away", 60);
        // a staircase dug by hand through stone is slow: about 7 s a block without a pickaxe
        m.put("go_to_surface", 120);
        // following someone lasts until she is told to stop: that is the point of it
        m.put("follow_player", 0);
        SECONDS = Collections.unmodifiableMap(m);
    }

    private Budgets() {
    }

    /** Seconds the action may run; 0 means it has no limit. */
    public static int seconds(String action) {
        Integer reflex = REFLEX_SECONDS.get(action);
        return reflex != null ? reflex : SECONDS.getOrDefault(action, DEFAULT_SECONDS);
    }

    public static int ticks(String action) {
        return seconds(action) * 20;
    }

    /** Every action with its own budget; anything else gets {@link #DEFAULT_SECONDS}. */
    public static Map<String, Integer> table() {
        return SECONDS;
    }
}
