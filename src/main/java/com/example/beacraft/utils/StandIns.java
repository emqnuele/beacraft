package com.example.beacraft.utils;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;

/**
 * Blocks a mod puts in the place of another one: Visual Workbench's
 * {@code visualworkbench:minecraft/crafting_table} is what the crafting table
 * item sets down.
 *
 * <p>The game itself says which is which: the stand-in belongs to one mod, and
 * the item it is belongs to somebody else, under the name of another block. A
 * vanilla block is never one, so without such a mod nothing here ever answers.
 */
public final class StandIns {

    private static final String VANILLA = "minecraft";

    private StandIns() {
    }

    /** The block this one takes the place of, or null when it is only itself. */
    public static Block original(Block block) {
        var key = BuiltInRegistries.BLOCK.getKey(block);
        if (key.getNamespace().equals(VANILLA)) {
            return null;
        }
        Item item = block.asItem();
        if (item == Items.AIR) {
            return null;
        }
        var itemKey = BuiltInRegistries.ITEM.getKey(item);
        if (itemKey.getNamespace().equals(key.getNamespace())) {
            return null;
        }
        // seeds are the item of a crop without being a block: that is no stand-in
        return BuiltInRegistries.BLOCK.getOptional(itemKey).orElse(null);
    }

    /** Whether this is that block, or what a mod puts in its place. */
    public static boolean is(Block block, Block wanted) {
        return block == wanted || original(block) == wanted;
    }

    public static boolean isModded(Block block) {
        return !BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals(VANILLA);
    }
}
