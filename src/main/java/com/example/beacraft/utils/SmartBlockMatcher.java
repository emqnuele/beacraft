package com.example.beacraft.utils;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.resources.Identifier;

public class SmartBlockMatcher {

    public static boolean matches(BlockState state, String query) {
        if (state == null || query == null || query.isEmpty())
            return false;

        String lowerQuery = BlockQuery.normalize(query);
        Block block = state.getBlock();
        Identifier id = BuiltInRegistries.BLOCK.getKey(block);

        Identifier asked = Identifier.tryParse(lowerQuery);
        switch (BlockQuery.mode(lowerQuery, asked != null && BuiltInRegistries.BLOCK.containsKey(asked))) {
            case EXACT:
                return BlockQuery.exact(id.getPath(), lowerQuery);
            case PARTIAL:
                return id.getPath().contains(lowerQuery);
            default:
                break; // a family word: the groups below
        }

        // 2. Semantic Tag Matching
        if (lowerQuery.contains("wood") || lowerQuery.contains("log")) {
            if (state.is(BlockTags.LOGS))
                return true;
        }

        if (lowerQuery.contains("leaves")) {
            if (state.is(BlockTags.LEAVES))
                return true;
        }

        if (lowerQuery.contains("stone") || lowerQuery.contains("cobble")) {
            // stone as a material: what mines into cobblestone-like blocks, never an ore
            return state.is(BlockTags.BASE_STONE_OVERWORLD) || id.getPath().equals("cobblestone");
        }

        if (lowerQuery.contains("ore")) {
            if (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE) ||
                    state.is(BlockTags.IRON_ORES) ||
                    state.is(BlockTags.GOLD_ORES) ||
                    state.is(Blocks.DIAMOND_ORE) || state.is(Blocks.DEEPSLATE_DIAMOND_ORE) ||
                    state.is(Blocks.LAPIS_ORE) || state.is(Blocks.DEEPSLATE_LAPIS_ORE) ||
                    state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE) ||
                    state.is(Blocks.EMERALD_ORE) || state.is(Blocks.DEEPSLATE_EMERALD_ORE) ||
                    state.is(BlockTags.COPPER_ORES)) {
                return true;
            }
            if (id.getPath().contains("_ore"))
                return true;
        }

        if (lowerQuery.contains("dirt") || lowerQuery.contains("grass")) {
            return state.is(BlockTags.DIRT) || id.getPath().contains("grass");
        }

        if (lowerQuery.contains("plank")) {
            return state.is(BlockTags.PLANKS);
        }

        if (lowerQuery.contains("wool")) {
            return state.is(BlockTags.WOOL);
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
