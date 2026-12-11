package com.example.beacraft.utils;

import java.util.ArrayList;
import java.util.List;

/**
 * One blow, told once, with what dealt it.
 *
 * <p>The server tells the client about a blow twice and not at the same time:
 * a damage event that names its cause (the entity behind it, the kind of
 * damage), then the health packet a tick later. Read apart, every blow was
 * reported twice, the first time as "0 damage", and a health drop that came
 * with no damage event was pinned on whoever stood nearest. Here the two are
 * paired: a damage event waits a few ticks for the health it cost, and a health
 * drop waits a few ticks for the event that explains it. One that never comes
 * stays unexplained: the cause is never guessed.
 *
 * <p>Free of the game, so it is tested without it. {@code S} is the damage
 * source; only its identity matters here (each damage event the client
 * receives builds a new one).
 */
public final class Hurts<S> {

    /** How long one half of a blow waits for the other. */
    public static final int WAIT_TICKS = 4;

    /** A blow, ready to be told. {@code source} is null when the game never said what it was. */
    public record Hit<S>(S source, float damage, float health) {
        public boolean explained() {
            return source != null;
        }
    }

    private S source;
    private boolean pending;
    private float before;
    private float lowest;
    private int age;
    private float lastHealth = Float.NaN;

    /** Forget everything: a new world, a respawn. */
    public void reset(float health) {
        pending = false;
        source = null;
        lastHealth = health;
    }

    /**
     * One client tick.
     *
     * @param fresh a damage source that arrived since the last tick, or null
     * @param health her health now
     * @return the blows to tell, oldest first; empty most ticks
     */
    public List<Hit<S>> tick(S fresh, float health) {
        float last = Float.isNaN(lastHealth) ? health : lastHealth;
        lastHealth = health;
        List<Hit<S>> done = new ArrayList<>(2);

        if (fresh != null) {
            if (pending && source != null) {
                // a second blow before the first was settled: the first is told as it stands
                done.add(settle());
            }
            if (pending && source == null) {
                source = fresh; // the health drop that was waiting has its explanation
            } else {
                start(fresh, last);
            }
        } else if (!pending && health < last) {
            start(null, last);
        }

        if (!pending) {
            return done;
        }
        lowest = Math.min(lowest, health);
        age++;
        boolean hurt = lowest < before;
        if ((source != null && hurt) || age > WAIT_TICKS || health <= 0) {
            done.add(settle());
        }
        return done;
    }

    private void start(S cause, float healthBefore) {
        pending = true;
        source = cause;
        before = healthBefore;
        lowest = healthBefore;
        age = 0;
    }

    private Hit<S> settle() {
        pending = false;
        Hit<S> hit = new Hit<>(source, Math.max(0f, before - lowest), lowest);
        source = null;
        return hit;
    }
}
