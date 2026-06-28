package com.example.beacraft.utils;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Identifier;

public class SmartBlockMatcher {

    public static boolean matches(BlockState state, String query) {
        if (state == null || query == null || query.isEmpty())
            return false;

        String lowerQuery = query.toLowerCase().replace(" ", "_");
        Block block = state.getBlock();
        Identifier id = Registries.BLOCK.getId(block);

        // 1. Direct ID match (substring)
        if (id.toString().contains(lowerQuery)) {
            return true;
        }

        // 2. Semantic Tag Matching
        if (lowerQuery.contains("wood") || lowerQuery.contains("log")) {
            if (state.isIn(BlockTags.LOGS))
                return true;
        }

        if (lowerQuery.contains("leaves")) {
            if (state.isIn(BlockTags.LEAVES))
                return true;
        }

        if (lowerQuery.contains("stone")) {
            return state.isIn(BlockTags.BASE_STONE_OVERWORLD) || id.getPath().contains("stone")
                    || id.getPath().contains("cobble");
        }

        if (lowerQuery.contains("ore")) {
            if (state.isIn(BlockTags.COAL_ORES) ||
                    state.isIn(BlockTags.IRON_ORES) ||
                    state.isIn(BlockTags.GOLD_ORES) ||
                    state.isIn(BlockTags.DIAMOND_ORES) ||
                    state.isIn(BlockTags.LAPIS_ORES) ||
                    state.isIn(BlockTags.REDSTONE_ORES) ||
                    state.isIn(BlockTags.EMERALD_ORES) ||
                    state.isIn(BlockTags.COPPER_ORES)) {
                return true;
            }
            if (id.getPath().contains("_ore"))
                return true;
        }

        if (lowerQuery.contains("dirt") || lowerQuery.contains("grass")) {
            return state.isIn(BlockTags.DIRT) || id.getPath().contains("grass");
        }

        if (lowerQuery.contains("plank")) {
            return state.isIn(BlockTags.PLANKS);
        }

        if (lowerQuery.contains("wool")) {
            return state.isIn(BlockTags.WOOL);
        }

        return false;

    }

    public static boolean countsAs(String itemId, String query) {
        if (itemId == null || query == null)
            return false;

        String lowerQuery = query.toLowerCase().replace(" ", "_");
        String lowerId = itemId.toLowerCase();

        // 1. Direct Containment (Fast Path)
        if (lowerId.contains(lowerQuery))
            return true;

        // 2. Base Name Extraction
        String queryBase = getBaseName(lowerQuery);
        String itemBase = getBaseName(lowerId);

        // 3. Compare Bases
        if (itemBase.equals(queryBase) || itemBase.contains(queryBase))
            return true;

        // 4. Specific Aliases
        if (queryBase.equals("wood")
                && (lowerId.endsWith("_log") || lowerId.endsWith("_wood") || lowerId.equals("log")))
            return true;
        if (queryBase.equals("stone") && (lowerId.contains("cobble") || lowerId.contains("stone")))
            return true;
        if (queryBase.equals("ore") && (lowerId.endsWith("raw") || lowerId.endsWith("ingot")
                || lowerId.contains("diamond") || lowerId.contains("coal") || lowerId.contains("iron")
                || lowerId.contains("gold") || lowerId.contains("copper")))
            return true;

        return false;
    }

    private static String getBaseName(String s) {
        // Strip common prefixes
        s = s.replace("deepslate_", "");
        s = s.replace("raw_", "");
        s = s.replace("stripped_", "");

        // Strip common suffixes
        if (s.endsWith("_ore"))
            s = s.substring(0, s.length() - 4);
        else if (s.endsWith("_block"))
            s = s.substring(0, s.length() - 6);
        else if (s.endsWith("_log"))
            s = s.substring(0, s.length() - 4);
        else if (s.endsWith("_planks"))
            s = s.substring(0, s.length() - 7);
        else if (s.endsWith("_wood"))
            s = s.substring(0, s.length() - 5);

        return s;
    }
}
