package com.example.beacraft.utils;

import java.util.Random;

/**
 * How long a hand takes in a screen: a chest, a furnace, a crafting grid.
 *
 * <p>The server takes a click as soon as it is sent, so the body could empty a
 * chest in one tick; on a stream that is items teleporting. A player opens the
 * screen, looks at it for a moment, moves the mouse from slot to slot, and
 * lingers before closing it. Only the things she does on purpose go at this
 * pace: eating, fighting and fleeing never wait for it.
 *
 * <p>Ticks, not milliseconds: the skills count ticks, and a lagging client
 * should slow the hand down with everything else.
 */
public final class Pace {

    /** How fast the hand goes; {@link #INSTANT} is the old behaviour, for tests and for owners who want it. */
    public record Speed(int lookMin, int lookMax, int clickMin, int clickMax, int lingerMin, int lingerMax) {

        public Speed {
            if (lookMin < 0 || clickMin < 0 || lingerMin < 0
                    || lookMax < lookMin || clickMax < clickMin || lingerMax < lingerMin) {
                throw new IllegalArgumentException("bad pace " + lookMin + ".." + lookMax + ", " + clickMin + ".."
                        + clickMax + ", " + lingerMin + ".." + lingerMax);
            }
        }
    }

    // a look at the screen before the first click, 0.4-0.7 s
    // between two clicks, 0.2-0.4 s: the mouse travels from one slot to the next
    // before closing, 0.3-0.6 s: a glance at what came out
    public static final Speed HUMAN = new Speed(8, 14, 4, 8, 6, 12);
    public static final Speed INSTANT = new Speed(0, 0, 0, 0, 0, 0);

    private static final Random RANDOM = new Random();
    private static volatile Speed current = HUMAN;

    private Pace() {
    }

    public static void set(Speed speed) {
        current = speed;
    }

    public static Speed current() {
        return current;
    }

    /** Ticks from a screen opening to the first click in it. */
    public static int look() {
        return between(current.lookMin(), current.lookMax(), RANDOM);
    }

    /** Ticks from one click to the next. */
    public static int click() {
        return between(current.clickMin(), current.clickMax(), RANDOM);
    }

    /** Ticks from the last click to closing the screen. */
    public static int linger() {
        return between(current.lingerMin(), current.lingerMax(), RANDOM);
    }

    static int between(int min, int max, Random random) {
        return max <= min ? min : min + random.nextInt(max - min + 1);
    }
}
