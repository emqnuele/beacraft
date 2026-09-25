package com.example.beacraft.utils;

import net.minecraft.core.BlockPos;

import java.util.Locale;

/**
 * Numbers and positions the way the agent reads them.
 *
 * <p>Always {@link Locale#ROOT}: the JVM takes the machine's locale, and on an
 * Italian one {@code String.format("%.1f")} prints {@code 10,0}, which a model
 * reading coordinates takes for two numbers.
 */
public final class Fmt {

    private Fmt() {
    }

    public static String pos(BlockPos p) {
        return pos(p.getX(), p.getY(), p.getZ());
    }

    public static String pos(int x, int y, int z) {
        return "(" + x + ", " + y + ", " + z + ")";
    }

    /** One decimal, a dot for the point, whatever the machine's language. */
    public static String num(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    public static String format(String pattern, Object... args) {
        return String.format(Locale.ROOT, pattern, args);
    }
}
