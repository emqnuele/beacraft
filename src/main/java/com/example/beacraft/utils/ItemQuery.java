package com.example.beacraft.utils;

import java.util.Locale;
import java.util.Set;

/**
 * Which items an agent's word means.
 *
 * <p>An exact id first ({@code minecraft:} optional), then a few family words
 * ({@code log}, {@code planks}, {@code wool}, {@code cobble}), and nothing else.
 * There is no substring fallback: "stone" used to match a stone pickaxe, a stone
 * sword and cobblestone, and a discard of 5 stone threw all of them away.
 * Tools, weapons and armour are only ever matched by their exact id.
 */
public final class ItemQuery {

    private static final Set<String> LOG_WORDS = Set.of("log", "logs", "wood");
    private static final Set<String> PLANK_WORDS = Set.of("plank", "planks");
    private static final Set<String> WOOL_WORDS = Set.of("wool");
    private static final Set<String> COBBLE_WORDS = Set.of("cobble");

    private static final String[] EQUIPMENT_SUFFIXES = {
            "_pickaxe", "_axe", "_shovel", "_hoe", "_sword", "_spear", "_helmet", "_chestplate",
            "_leggings", "_boots" };
    private static final Set<String> EQUIPMENT = Set.of("bow", "crossbow", "trident", "mace", "shield",
            "shears", "fishing_rod", "flint_and_steel", "elytra", "turtle_helmet");

    private ItemQuery() {
    }

    /** "Oak Log", "minecraft:oak_log " and "oak_log" are the same word. */
    public static String normalize(String query) {
        if (query == null) {
            return "";
        }
        String q = query.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        return q.startsWith("minecraft:") ? q.substring("minecraft:".length()) : q;
    }

    /** Does the item with this id answer to what the agent asked for? */
    public static boolean matches(String itemId, String query) {
        String id = normalize(itemId);
        String q = normalize(query);
        if (id.isEmpty() || q.isEmpty()) {
            return false;
        }
        if (id.equals(q)) {
            return true;
        }
        if (q.endsWith("s") && id.equals(q.substring(0, q.length() - 1))) {
            return true; // "sticks", "oak_logs"
        }
        if (isEquipment(id)) {
            return false;
        }
        if (LOG_WORDS.contains(q)) {
            return id.endsWith("_log") || id.endsWith("_wood") || id.endsWith("_stem") || id.endsWith("_hyphae");
        }
        if (PLANK_WORDS.contains(q)) {
            return id.endsWith("_planks");
        }
        if (WOOL_WORDS.contains(q)) {
            return id.endsWith("_wool");
        }
        if (COBBLE_WORDS.contains(q)) {
            return id.equals("cobblestone");
        }
        return false;
    }

    /** Tools, weapons and armour: the things a loose match must never take. */
    public static boolean isEquipment(String itemId) {
        String id = normalize(itemId);
        if (EQUIPMENT.contains(id)) {
            return true;
        }
        for (String suffix : EQUIPMENT_SUFFIXES) {
            if (id.endsWith(suffix)) {
                return true;
            }
        }
        return false;
    }
}
