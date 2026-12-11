package com.example.beacraft.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * Fills a crafting grid the way a hand does: pick a stack up, put one in each
 * cell that wants it, set the rest back down.
 */
public final class HandGrid {

    // the slot the stack in her hand came out of, to set the rest back into
    private int origin = -1;

    /**
     * Queues the clicks that put {@code plan.times()} crafts of this recipe into
     * the open grid, each cell getting the item the plan chose for it.
     */
    public void lay(Minecraft client, Clicks hand, HandRecipe recipe, CraftChoice.Plan plan, int gridWidth) {
        for (int i = 0; i < recipe.cells.size(); i++) {
            String wants = plan.cells().get(i);
            if (wants == null) {
                continue;
            }
            int slot = 1 + (i / recipe.width) * gridWidth + i % recipe.width;
            for (int n = 0; n < plan.times(); n++) {
                hand.then(new PutOne(client, hand, slot, wants));
            }
        }
        hand.then(() -> putBack(client));
    }

    /** Queues the clicks that take everything in the grid back into her pack, whatever is in her hand first. */
    public void takeBack(Minecraft client, Clicks hand, int cells) {
        hand.then(() -> putBack(client));
        for (int slot = 1; slot <= cells; slot++) {
            int at = slot;
            hand.then(() -> {
                AbstractContainerMenu menu = client.player.containerMenu;
                if (at >= menu.slots.size() || menu.getSlot(at).getItem().isEmpty()) {
                    return false;
                }
                client.gameMode.handleContainerInput(menu.containerId, at, 0, ContainerInput.QUICK_MOVE,
                        client.player);
                return true;
            });
        }
    }

    /** Nothing left in the first {@code cells} cells of the grid, nor in her hand. */
    public static boolean empty(Minecraft client, int cells) {
        AbstractContainerMenu menu = client.player.containerMenu;
        if (!menu.getCarried().isEmpty()) {
            return false;
        }
        for (int slot = 1; slot <= cells && slot < menu.slots.size(); slot++) {
            if (!menu.getSlot(slot).getItem().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** "minecraft:cobblestone" */
    public static String fullId(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    /** Sets down whatever is still in her hand; true when that took a click. */
    public boolean putBack(Minecraft client) {
        AbstractContainerMenu menu = client.player.containerMenu;
        ItemStack held = menu.getCarried();
        if (held.isEmpty()) {
            return false;
        }
        int slot = takes(menu, origin, held) ? origin : roomFor(client, menu, held);
        if (slot < 0) {
            return false;
        }
        click(client, menu, slot, 0);
        return true;
    }

    private final class PutOne implements Clicks.Step {
        private final Minecraft client;
        private final Clicks hand;
        private final int slot;
        private final String wants;

        PutOne(Minecraft client, Clicks hand, int slot, String wants) {
            this.client = client;
            this.hand = hand;
            this.slot = slot;
            this.wants = wants;
        }

        @Override
        public boolean run() {
            AbstractContainerMenu menu = client.player.containerMenu;
            if (slot >= menu.slots.size()) {
                return false;
            }
            ItemStack held = menu.getCarried();
            ItemStack there = menu.getSlot(slot).getItem();
            if (!held.isEmpty()) {
                if (fullId(held).equals(wants)
                        && (there.isEmpty() || ItemStack.isSameItemSameComponents(there, held))) {
                    click(client, menu, slot, 1);
                    return true;
                }
                if (!putBack(client)) {
                    return false;
                }
                hand.now(this);
                return true;
            }
            for (Slot s : menu.slots) {
                ItemStack stack = s.getItem();
                if (s.container == client.player.getInventory() && !stack.isEmpty() && fullId(stack).equals(wants)
                        && (there.isEmpty() || ItemStack.isSameItemSameComponents(there, stack))) {
                    origin = s.index;
                    click(client, menu, s.index, 0);
                    hand.now(this);
                    return true;
                }
            }
            return false;
        }
    }

    private static boolean takes(AbstractContainerMenu menu, int slot, ItemStack held) {
        if (slot < 0 || slot >= menu.slots.size()) {
            return false;
        }
        ItemStack there = menu.getSlot(slot).getItem();
        return there.isEmpty() || ItemStack.isSameItemSameComponents(there, held);
    }

    private static int roomFor(Minecraft client, AbstractContainerMenu menu, ItemStack held) {
        for (Slot s : menu.slots) {
            // nothing but the pack: an armour slot would not take it
            if (s.container == client.player.getInventory() && s.getContainerSlot() < Hands.SLOTS
                    && s.getItem().isEmpty()) {
                return s.index;
            }
        }
        return -1;
    }

    private static void click(Minecraft client, AbstractContainerMenu menu, int slot, int button) {
        client.gameMode.handleContainerInput(menu.containerId, slot, button, ContainerInput.PICKUP, client.player);
    }
}
