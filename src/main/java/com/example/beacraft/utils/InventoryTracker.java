package com.example.beacraft.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * How many more of what find_block looks for she carries than when it started.
 * What counts is what those blocks drop ({@link DropQuery}), never a piece of
 * the name.
 */
public class InventoryTracker {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-tracker");

    private final String query;
    private final int targetCount;
    private final int initialCount;
    private int currentCollected = 0;
    private boolean isFinished = false;

    public InventoryTracker(Minecraft client, String query, int targetCount) {
        this.query = query;
        this.targetCount = targetCount;
        this.initialCount = countItems(client);
        LOGGER.debug("tracking " + query + ": " + initialCount + " carried, " + targetCount + " more wanted");
    }

    public void tick(Minecraft client) {
        if (isFinished) {
            return;
        }
        // never below zero: something she drops or uses on the way is not negative progress
        currentCollected = Math.max(0, countItems(client) - initialCount);
        if (currentCollected >= targetCount) {
            isFinished = true;
            LOGGER.info("collected " + currentCollected + " " + query);
        }
    }

    public boolean isFinished() {
        return isFinished;
    }

    public int getCollectedCount() {
        return currentCollected;
    }

    public int getInitialCount() {
        return initialCount;
    }

    /** Room for one more drop: a free slot, or a stack of it that is not full. */
    public boolean hasRoom(Minecraft client) {
        if (client.player == null) {
            return false;
        }
        var inv = client.player.getInventory();
        if (inv.getFreeSlot() >= 0) {
            return true;
        }
        for (int i = 0; i < Hands.SLOTS; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.getCount() < stack.getMaxStackSize() && DropQuery.counts(Hands.id(stack), query)) {
                return true;
            }
        }
        return false;
    }

    private int countItems(Minecraft client) {
        if (client.player == null) {
            return 0;
        }
        int count = 0;
        var inv = client.player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && DropQuery.counts(Hands.id(stack), query)) {
                count += stack.getCount();
            }
        }
        return count;
    }
}
