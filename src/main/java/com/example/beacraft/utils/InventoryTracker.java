package com.example.beacraft.utils;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class InventoryTracker {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-tracker");

    private final String query;
    private final int targetCount;
    private int initialCount = 0;
    private int currentCollected = 0;
    private boolean isFinished = false;

    public InventoryTracker(MinecraftClient client, String query, int targetCount) {
        this.query = query;
        this.targetCount = targetCount;
        this.initialCount = countItems(client);
        this.currentCollected = 0;
        this.isFinished = false;

        LOGGER.info("[InventoryTracker] Initialized for '" + query + "'. Initial Count: " + initialCount
                + ", Target Delta: " + targetCount);
    }

    public void tick(MinecraftClient client) {
        if (isFinished)
            return;

        int currentTotal = countItems(client);

        // Calculate delta (Max 0 to avoid negative if user drops items)
        this.currentCollected = Math.max(0, currentTotal - initialCount);

        // Debug log occasionally
        if (client.player != null && client.player.age % 20 == 0) {
            LOGGER.info("[InventoryTracker] " + query + ": " + currentCollected + "/" + targetCount + " (Total: "
                    + currentTotal + ")");
        }

        if (currentCollected >= targetCount) {
            isFinished = true;
            LOGGER.info("[InventoryTracker] Goal Reached! Collected " + currentCollected + " " + query);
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

    private int countItems(MinecraftClient client) {
        if (client.player == null)
            return 0;

        int count = 0;
        for (int i = 0; i < client.player.getInventory().main.size(); i++) {
            ItemStack stack = client.player.getInventory().main.get(i);
            if (stack.isEmpty())
                continue;

            String itemId = net.minecraft.registry.Registries.ITEM.getId(stack.getItem()).getPath();

            if (SmartBlockMatcher.countsAs(itemId, query)) {
                count += stack.getCount();
            }
        }
        return count;
    }
}
