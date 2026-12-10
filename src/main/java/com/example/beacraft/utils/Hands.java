package com.example.beacraft.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** What she holds, and getting the right thing into her hand from anywhere in her inventory. */
public final class Hands {

    /** Main inventory and hotbar: the slots a player can take a tool from. */
    public static final int SLOTS = 36;

    // weakest first: the first one that harvests a block names the least it takes
    private static final Item[][] LADDERS = {
            { Items.WOODEN_PICKAXE, Items.STONE_PICKAXE, Items.COPPER_PICKAXE, Items.IRON_PICKAXE,
                    Items.DIAMOND_PICKAXE, Items.NETHERITE_PICKAXE },
            { Items.WOODEN_AXE, Items.STONE_AXE, Items.IRON_AXE, Items.DIAMOND_AXE },
            { Items.WOODEN_SHOVEL, Items.STONE_SHOVEL, Items.IRON_SHOVEL, Items.DIAMOND_SHOVEL },
            { Items.WOODEN_HOE, Items.STONE_HOE, Items.IRON_HOE, Items.DIAMOND_HOE },
            { Items.SHEARS },
    };

    private Hands() {
    }

    public static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
    }

    /** The block's name; one a mod puts in the place of another goes by the name of the one it replaces. */
    public static String id(BlockState state) {
        Block original = StandIns.original(state.getBlock());
        return BuiltInRegistries.BLOCK.getKey(original != null ? original : state.getBlock()).getPath();
    }

    /** Does anything she carries make this block drop? */
    public static boolean canHarvest(Inventory inv, BlockState state) {
        if (!state.requiresCorrectToolForDrops()) {
            return true;
        }
        for (int i = 0; i < SLOTS; i++) {
            if (inv.getItem(i).isCorrectToolForDrops(state)) {
                return true;
            }
        }
        return false;
    }

    /** "a stone_pickaxe": the least tool that harvests this block, or null if no tool does. */
    public static String weakestHarvester(BlockState state) {
        for (Item[] ladder : LADDERS) {
            for (Item tool : ladder) {
                if (new ItemStack(tool).isCorrectToolForDrops(state)) {
                    return BuiltInRegistries.ITEM.getKey(tool).getPath();
                }
            }
        }
        return null;
    }

    /**
     * The slot (0-35) of the fastest tool for this block that still makes it
     * drop, or -1 when bare hands are as good as anything she has.
     */
    public static int bestToolSlot(Inventory inv, BlockState state) {
        int best = -1;
        float bestSpeed = 1.0f;
        boolean needsTool = state.requiresCorrectToolForDrops();
        for (int i = 0; i < SLOTS; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            if (needsTool && !stack.isCorrectToolForDrops(state)) {
                continue;
            }
            float speed = stack.getDestroySpeed(state);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                best = i;
            }
        }
        return best;
    }

    /**
     * Put inventory slot {@code slot} in her main hand: a hotbar slot is simply
     * selected, a main-inventory one is swapped into the selected hotbar slot, as
     * the number keys do.
     *
     * @return true when the item needs a tick or two to arrive
     */
    public static boolean hold(Minecraft client, int slot) {
        Inventory inv = client.player.getInventory();
        if (slot < 0) {
            return false;
        }
        if (slot < 9) {
            inv.setSelectedSlot(slot);
            return false;
        }
        client.gameMode.handleContainerInput(client.player.inventoryMenu.containerId, slot, inv.getSelectedSlot(),
                ContainerInput.SWAP, client.player);
        return true;
    }

    /** Close a chest, furnace or table screen: the body cannot work with one in front of its eyes. */
    public static boolean closeContainer(Minecraft client) {
        if (client.player != null && client.player.containerMenu != client.player.inventoryMenu) {
            client.player.closeContainer();
            return true;
        }
        return false;
    }
}
