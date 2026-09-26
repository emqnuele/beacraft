package com.example.beacraft.utils;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Who she fights back against, and when she lets it go.
 *
 * <p>A fight that ends without the attacker dead (out of reach on a pillar,
 * across lava, a player flying away) is not started again for a while: every
 * restart used to interrupt whatever the agent had just asked for, forever.
 * A player is someone, not a mob: one hit in play is not a fight, a few in a
 * row are.
 */
public final class Threats {

    /** After a fight that did not end it, the same attacker is left alone this long. */
    public static final long COOLDOWN_MS = 30_000;
    /** A player has to hit her this many times within the window before she fights back. */
    public static final int PLAYER_HITS = 3;
    public static final long PLAYER_WINDOW_MS = 10_000;
    // one blow shows up twice (the hurt flash, then the health packet); vanilla allows one every 10 ticks
    static final long SAME_HIT_MS = 400;

    private final Map<Integer, Long> cooldownUntil = new HashMap<>();
    private final Map<Integer, Deque<Long>> hits = new HashMap<>();

    /** She took a hit from this attacker. */
    public void hit(int attacker, long now) {
        Deque<Long> times = hits.computeIfAbsent(attacker, k -> new ArrayDeque<>());
        if (!times.isEmpty() && now - times.peekLast() < SAME_HIT_MS) {
            return;
        }
        times.addLast(now);
        prune(times, now);
    }

    /** Is it worth a fight right now? */
    public boolean shouldEngage(int attacker, boolean isPlayer, long now) {
        if (cooldownUntil.getOrDefault(attacker, 0L) > now) {
            return false;
        }
        if (!isPlayer) {
            return true;
        }
        Deque<Long> times = hits.get(attacker);
        if (times == null) {
            return false;
        }
        prune(times, now);
        return times.size() >= PLAYER_HITS;
    }

    /** Why not, in words, for the log and the agent; empty when she would fight. */
    public String whyNot(int attacker, boolean isPlayer, long now) {
        long until = cooldownUntil.getOrDefault(attacker, 0L);
        if (until > now) {
            return "the last fight with it went nowhere; left alone for " + ((until - now + 999) / 1000) + " s more";
        }
        if (isPlayer && !shouldEngage(attacker, true, now)) {
            return "a player: fighting back only after " + PLAYER_HITS + " hits in " + (PLAYER_WINDOW_MS / 1000) + " s";
        }
        return "";
    }

    /** The fight is over: one that did not end the attacker is not picked up again for a while. */
    public void fightEnded(int attacker, boolean ended, long now) {
        hits.remove(attacker);
        if (ended) {
            cooldownUntil.remove(attacker);
        } else {
            cooldownUntil.put(attacker, now + COOLDOWN_MS);
        }
    }

    public void clear() {
        cooldownUntil.clear();
        hits.clear();
    }

    private static void prune(Deque<Long> times, long now) {
        while (!times.isEmpty() && now - times.peekFirst() > PLAYER_WINDOW_MS) {
            times.pollFirst();
        }
    }
}
