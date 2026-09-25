package com.example.beacraft.utils;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;

/**
 * The Baritone settings that matter whether or not it walks for her.
 *
 * <p>With {@code chatControl} on, Baritone takes any chat line she sends that
 * reads like one of its commands and runs it instead of sending it: measured,
 * "help" and "stop" never reached the server, and "stop" cancelled a walk. It
 * is off here, in every mode, as Baritone's own documentation asks of a mod
 * that embeds it. The {@code #} prefix stays for whoever sits at the keyboard.
 *
 * <p>Only loaded once the loader has confirmed Baritone is present.
 */
public final class BaritoneSettings {

    private BaritoneSettings() {
    }

    public static void tame() {
        Settings settings = BaritoneAPI.getSettings();
        settings.chatControl.value = false;
        settings.chatControlAnyway.value = false;
    }

    /** The prefix that still makes a chat line a Baritone command, or null when prefixes are off. */
    public static String commandPrefix() {
        Settings settings = BaritoneAPI.getSettings();
        return settings.prefixControl.value ? settings.prefix.value : null;
    }
}
