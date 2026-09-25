package com.example.beacraft.utils;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Picks who works out the routes.
 *
 * <p>Baritone is optional and always will be: the player installs it or does
 * not, and BeaCraft plans with its own A* either way. Nothing of Baritone is
 * shipped, referenced at load time, or required to build a working mod — this
 * class is the only place that knows it might be there, and the class that
 * actually touches it is loaded only after the check below has passed.
 */
public final class Planners {

    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-planner");
    private static final String BARITONE_MOD_ID = "baritone";

    /** Off, or one of the two ways Baritone can help. */
    public enum Mode {
        OFF,
        /** Baritone plans, BeaCraft walks. Everything on the way is Bea's own. */
        PLAN,
        /** Baritone plans and walks, parkour included. Rotations stay Bea's. */
        FULL;

        public static Mode parse(String raw, Mode fallback) {
            if (raw == null) {
                return fallback;
            }
            try {
                return valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                return fallback;
            }
        }
    }

    private static Mode mode = Mode.FULL;
    private static boolean debugRendering = false;
    private static PathPlanner baritone;
    private static BaritonePlanner.Mode builtFor;
    private static boolean baritoneUnusable;

    private Planners() {
    }

    public static void configure(Mode mode, boolean debugRendering) {
        Planners.mode = mode;
        Planners.debugRendering = debugRendering;
    }

    /** Whether the Baritone mod is installed at all. */
    public static boolean baritoneInstalled() {
        return FabricLoader.getInstance().isModLoaded(BARITONE_MOD_ID);
    }

    /** Whether Baritone is installed, wanted, and has not failed us. */
    public static boolean baritoneActive() {
        return baritoneInstalled() && mode != Mode.OFF && !baritoneUnusable;
    }

    public static Mode mode() {
        return mode;
    }

    /** The in-game switch. */
    public static void setMode(Mode wanted) {
        if (wanted != mode) {
            mode = wanted;
            baritone = null; // rebuilt with the settings the new mode wants
        }
    }

    /** What the handshake tells the agent it is walking with. */
    public static String activeName() {
        if (!baritoneActive()) {
            return "beacraft";
        }
        return mode == Mode.FULL ? "baritone" : "baritone-plan";
    }

    private static boolean tamed;

    /**
     * Once Baritone is loaded, before anything else: its chat control off, in
     * every mode, since with it on her own chat lines turn into its commands.
     */
    public static void prepare() {
        if (tamed || !baritoneInstalled()) {
            return;
        }
        tamed = true;
        try {
            BaritoneSettings.tame();
            LOGGER.info("Baritone found: its chat control is off so her chat stays hers");
        } catch (Throwable failure) {
            LOGGER.warn("Baritone is installed but its settings could not be read", failure);
        }
    }

    /** The prefix that makes a chat line a Baritone command on this client, or null. */
    public static String baritonePrefix() {
        if (!baritoneInstalled()) {
            return null;
        }
        try {
            return BaritoneSettings.commandPrefix();
        } catch (Throwable failure) {
            return null;
        }
    }

    public static PathPlanner forClient(Minecraft client) {
        if (baritoneActive()) {
            PathPlanner planner = baritonePlanner();
            if (planner != null) {
                return planner;
            }
        }
        return new LegacyPlanner(client);
    }

    private static PathPlanner baritonePlanner() {
        if (baritone != null) {
            return baritone;
        }
        try {
            // first mention of a Baritone class anywhere in the mod, and it only
            // happens once the loader has confirmed the mod is present
            builtFor = mode == Mode.FULL ? BaritonePlanner.Mode.FULL : BaritonePlanner.Mode.PLAN;
            baritone = new BaritonePlanner(builtFor, debugRendering);
            LOGGER.info("Baritone found, running in {} mode", builtFor);
            return baritone;
        } catch (Throwable failure) {
            baritoneUnusable = true;
            LOGGER.warn("Baritone is installed but could not be used, falling back to our own A*", failure);
            return null;
        }
    }
}
