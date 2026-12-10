package com.example.beacraft.utils;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Which blocks a name the agent typed means, as a test on a block state.
 *
 * <p>The meaning is worked out once per query ({@link BlockQuery} decides
 * exact, family or part of a name) and the test that comes out is only a set
 * lookup or a tag check: a scan asks it up to a hundred thousand times a tick,
 * and parsing the query and looking it up in the registry every time cost more
 * than the scan itself.
 */
public final class SmartBlockMatcher {

    private SmartBlockMatcher() {
    }

    public static boolean matches(BlockState state, String query) {
        return state != null && compile(query).test(state);
    }

    /** The test for one query; build it once and ask it as often as needed. */
    public static Predicate<BlockState> compile(String query) {
        if (query == null || query.isBlank()) {
            return s -> false;
        }
        String q = BlockQuery.normalize(query);
        ResourceLocation asked = ResourceLocation.tryParse(q);
        switch (BlockQuery.mode(q, asked != null && BuiltInRegistries.BLOCK.containsKey(asked))) {
            case EXACT:
                return blocksWhere(path -> BlockQuery.exact(path, q), true);
            case PARTIAL:
                return blocksWhere(path -> path.contains(q));
            default:
                return family(q);
        }
    }

    private static Predicate<BlockState> blocksWhere(Predicate<String> path) {
        return blocksWhere(path, false);
    }

    private static Predicate<BlockState> blocksWhere(Predicate<String> path, boolean standIns) {
        Set<Block> blocks = new HashSet<>();
        for (Block b : BuiltInRegistries.BLOCK) {
            if (path.test(BuiltInRegistries.BLOCK.getKey(b).getPath())
                    || standIns && path.test(Hands.id(b.defaultBlockState()))) {
                blocks.add(b);
            }
        }
        return s -> blocks.contains(s.getBlock());
    }

    // one of BlockQuery.FAMILIES: a group of blocks, mostly by tag
    private static Predicate<BlockState> family(String q) {
        return switch (q) {
            case "log", "logs", "wood" -> s -> s.is(BlockTags.LOGS);
            case "leaves" -> s -> s.is(BlockTags.LEAVES);
            // stone as a material: what mines into cobblestone-like blocks, never an ore
            case "stone", "cobble" -> s -> s.is(BlockTags.BASE_STONE_OVERWORLD) || s.is(Blocks.COBBLESTONE);
            case "ore", "ores" -> blocksWhere(path -> path.contains("_ore"));
            case "dirt", "grass" -> {
                Predicate<BlockState> grass = blocksWhere(path -> path.contains("grass"));
                yield s -> s.is(BlockTags.DIRT) || grass.test(s);
            }
            case "plank", "planks" -> s -> s.is(BlockTags.PLANKS);
            case "wool" -> s -> s.is(BlockTags.WOOL);
            default -> s -> false;
        };
    }
}
