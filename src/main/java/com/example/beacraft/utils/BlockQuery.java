package com.example.beacraft.utils;

import java.util.Locale;
import java.util.Set;

/**
 * What a block name the agent typed means: one exact block, a family, or part of a name.
 *
 * <p>Matching used to be by substring: "iron_ore" matched any block with "ore" in
 * it and "redstone_ore" matched stone, so a scan for iron named a diamond and
 * find_block went off to mine the wrong thing.
 */
public final class BlockQuery {

    /** How a query is matched. */
    public enum Mode { FAMILY, EXACT, PARTIAL }

    // words that mean a family of blocks, never one block
    public static final Set<String> FAMILIES = Set.of("log", "logs", "wood", "leaves", "stone", "ore", "ores",
            "dirt", "grass", "plank", "planks", "wool", "cobble");

    private BlockQuery() {
    }

    public static String normalize(String query) {
        String q = query.strip().toLowerCase(Locale.ROOT).replace(' ', '_');
        return q.startsWith("minecraft:") ? q.substring("minecraft:".length()) : q;
    }

    public static Mode mode(String normalized, boolean isBlockId) {
        if (FAMILIES.contains(normalized)) {
            return Mode.FAMILY;
        }
        return isBlockId ? Mode.EXACT : Mode.PARTIAL;
    }

    /** An exact name takes its deepslate twin too: iron_ore is iron_ore wherever it formed. */
    public static boolean exact(String blockPath, String normalized) {
        return blockPath.equals(normalized) || blockPath.equals("deepslate_" + normalized);
    }
}
