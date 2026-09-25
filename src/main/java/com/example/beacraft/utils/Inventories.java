package com.example.beacraft.utils;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What she carries, counted, and what changed: the part of a report that can be checked. */
public final class Inventories {

    private Inventories() {
    }

    /** Item id -> how many, over the main inventory and the hotbar. */
    public static Map<String, Integer> counts(Inventory inv) {
        Map<String, Integer> out = new TreeMap<>();
        for (int i = 0; i < Hands.SLOTS; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) {
                out.merge(Hands.id(stack), stack.getCount(), Integer::sum);
            }
        }
        return out;
    }

    /** What there is more of now: item -> how many more. */
    public static Map<String, Integer> gained(Map<String, Integer> before, Map<String, Integer> after) {
        Map<String, Integer> out = new TreeMap<>();
        for (Map.Entry<String, Integer> e : after.entrySet()) {
            int more = e.getValue() - before.getOrDefault(e.getKey(), 0);
            if (more > 0) {
                out.put(e.getKey(), more);
            }
        }
        return out;
    }

    /** "1 cobblestone, 2 dirt"; empty when nothing was gained. */
    public static String describe(Map<String, Integer> items) {
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : items.entrySet()) {
            parts.add(e.getValue() + " " + e.getKey());
        }
        return String.join(", ", parts);
    }

    /** Is there room for this stack: a free slot, or a stack of the same item that is not full? */
    public static boolean hasRoomFor(Inventory inv, ItemStack stack) {
        return inv.getFreeSlot() >= 0 || inv.getSlotWithRemainingSpace(stack) >= 0;
    }
}
