package com.example.beacraft.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Blocks a path never breaks: what someone built to use, not terrain in the way.
 *
 * <p>Paths still dig through stone and dirt. They leave alone doors, trapdoors,
 * fence gates, beds, chests, barrels, shulker boxes, furnaces, crafting tables,
 * glass and panes, torches and lanterns. Each entry is a block id
 * ({@code minecraft:} optional), a block tag ({@code #minecraft:doors}) or a
 * suffix ({@code *_glass_pane}); the owner can change the list in
 * {@code config/beacraft.json}.
 */
public final class ProtectedBlocks {

    public static final List<String> DEFAULTS = List.of(
            "#minecraft:doors", "#minecraft:trapdoors", "#minecraft:fence_gates", "#minecraft:beds",
            "#minecraft:shulker_boxes", "#minecraft:copper_chests", "#minecraft:lanterns", "#minecraft:impermeable",
            "chest", "trapped_chest", "ender_chest", "barrel", "furnace", "blast_furnace", "smoker",
            "crafting_table", "glass", "tinted_glass", "glass_pane", "*_glass_pane", "*torch");

    private final List<String> ids = new ArrayList<>();
    private final List<String> tags = new ArrayList<>();
    private final List<String> suffixes = new ArrayList<>();

    public ProtectedBlocks(List<String> entries) {
        for (String raw : entries) {
            String e = raw.trim().toLowerCase(Locale.ROOT);
            if (e.isEmpty()) {
                continue;
            }
            if (e.startsWith("#")) {
                String tag = e.substring(1);
                tags.add(tag.contains(":") ? tag : "minecraft:" + tag);
            } else if (e.startsWith("*")) {
                suffixes.add(e.substring(1));
            } else {
                ids.add(e.startsWith("minecraft:") ? e.substring("minecraft:".length()) : e);
            }
        }
    }

    /**
     * @param id the block's id without {@code minecraft:}
     * @param hasTag whether the block is in a tag, asked as {@code minecraft:doors}
     */
    public boolean protects(String id, Predicate<String> hasTag) {
        if (ids.contains(id)) {
            return true;
        }
        for (String s : suffixes) {
            if (id.endsWith(s)) {
                return true;
            }
        }
        for (String t : tags) {
            if (hasTag.test(t)) {
                return true;
            }
        }
        return false;
    }
}
