package com.example.beacraft.utils;

import java.util.Map;
import java.util.Set;

/**
 * Which items count as collected when she was asked to find a kind of block.
 *
 * <p>Mining a block rarely gives the block: stone gives cobblestone, iron ore
 * gives raw iron, grass gives dirt. find_block counts how many of these she
 * carries more than when she started, so the rule is "what these blocks drop",
 * never a piece of the name: "stone" used to count redstone dust, and a stone
 * pickaxe picked up on the way would have counted if it had been a delta.
 */
public final class DropQuery {

    // what a block gives when it is not itself (no silk touch)
    private static final Map<String, Set<String>> DROPS = Map.ofEntries(
            Map.entry("stone", Set.of("cobblestone")),
            Map.entry("deepslate", Set.of("cobbled_deepslate")),
            Map.entry("grass_block", Set.of("dirt")),
            Map.entry("podzol", Set.of("dirt")),
            Map.entry("mycelium", Set.of("dirt")),
            Map.entry("dirt_path", Set.of("dirt")),
            Map.entry("farmland", Set.of("dirt")),
            Map.entry("coal_ore", Set.of("coal")),
            Map.entry("iron_ore", Set.of("raw_iron")),
            Map.entry("copper_ore", Set.of("raw_copper")),
            Map.entry("gold_ore", Set.of("raw_gold")),
            Map.entry("diamond_ore", Set.of("diamond")),
            Map.entry("emerald_ore", Set.of("emerald")),
            Map.entry("lapis_ore", Set.of("lapis_lazuli")),
            Map.entry("redstone_ore", Set.of("redstone")),
            Map.entry("nether_quartz_ore", Set.of("quartz")),
            Map.entry("nether_gold_ore", Set.of("gold_nugget")),
            Map.entry("gravel", Set.of("flint")),
            Map.entry("clay", Set.of("clay_ball")),
            Map.entry("glowstone", Set.of("glowstone_dust")),
            Map.entry("snow_block", Set.of("snowball")),
            Map.entry("snow", Set.of("snowball")),
            Map.entry("melon", Set.of("melon_slice")),
            Map.entry("bookshelf", Set.of("book")),
            Map.entry("short_grass", Set.of("wheat_seeds")),
            Map.entry("tall_grass", Set.of("wheat_seeds")),
            Map.entry("wheat", Set.of("wheat_seeds")),
            Map.entry("carrots", Set.of("carrot")),
            Map.entry("potatoes", Set.of("potato")),
            Map.entry("beetroots", Set.of("beetroot", "beetroot_seeds")));

    // what the family words of find_block (BlockQuery.FAMILIES) mine into
    private static final Set<String> STONE = Set.of("stone", "cobblestone", "deepslate", "cobbled_deepslate",
            "granite", "diorite", "andesite", "tuff");
    private static final Set<String> DIRT = Set.of("dirt", "grass_block", "coarse_dirt", "rooted_dirt", "podzol",
            "mycelium", "mud", "moss_block", "pale_moss_block", "muddy_mangrove_roots");
    private static final Set<String> ORE_DROPS = Set.of("coal", "raw_iron", "raw_copper", "raw_gold", "diamond",
            "emerald", "lapis_lazuli", "redstone", "quartz", "gold_nugget");

    private DropQuery() {
    }

    /** Does carrying one more of this item count towards a find of this block? */
    public static boolean counts(String itemId, String query) {
        String id = ItemQuery.normalize(itemId);
        String q = BlockQuery.normalize(query);
        if (id.isEmpty() || q.isEmpty() || ItemQuery.isEquipment(id)) {
            return false;
        }
        // the block itself (silk touch, logs, planks), its deepslate twin, or a plural
        if (id.equals(q) || id.equals("deepslate_" + q) || q.endsWith("s") && id.equals(q.substring(0, q.length() - 1))) {
            return true;
        }
        // a family word mines a whole group (BlockQuery.FAMILIES): whatever that group drops counts
        switch (q) {
            case "log", "logs", "wood":
                return id.endsWith("_log") || id.endsWith("_wood") || id.endsWith("_stem") || id.endsWith("_hyphae");
            case "plank", "planks":
                return id.endsWith("_planks");
            case "wool":
                return id.endsWith("_wool");
            case "leaves":
                return id.endsWith("_leaves");
            case "stone", "cobble":
                return STONE.contains(id);
            case "dirt", "grass":
                return DIRT.contains(id);
            case "ore", "ores":
                return ORE_DROPS.contains(id) || id.endsWith("_ore");
            default:
                break;
        }
        String block = q.startsWith("deepslate_") && q.endsWith("_ore") ? q.substring("deepslate_".length()) : q;
        Set<String> drops = DROPS.get(block);
        return drops != null && drops.contains(id);
    }
}
