package com.example.beacraft.skills;

import com.example.beacraft.utils.SmartBlockMatcher;
import com.example.beacraft.ActionManager;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SmeltSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-smelt");
    private boolean finished = false;
    private int step = 0;
    private int timer = 0;

    private String inputItem;
    private String fuelItem;
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (client.player == null || !(client.player.containerMenu instanceof FurnaceMenu)) {
            LOGGER.warn("SmeltSkill failed: Furnace GUI not open.");
            result = "FAILURE_GUI_NOT_OPEN";
            finished = true;
            return;
        }

        this.inputItem = params.has("input_item") ? params.get("input_item").getAsString() : null;
        this.fuelItem = params.has("fuel_item") ? params.get("fuel_item").getAsString() : null;
        this.step = 0;
        this.timer = 0;
        this.finished = false;

        LOGGER.info("Starting SmeltSkill. Input: " + inputItem + ", Fuel: " + fuelItem);
    }

    @Override
    public void tick(Minecraft client) {
        if (finished || client.player == null)
            return;

        if (!(client.player.containerMenu instanceof FurnaceMenu)) {
            LOGGER.warn("GUI Closed unexpectedly.");
            result = "FAILURE_GUI_LOST";
            finished = true;
            return;
        }

        if (timer > 0) {
            timer--;
            return;
        }

        FurnaceMenu handler = (FurnaceMenu) client.player.containerMenu;
        int syncId = handler.containerId;

        // Sequence:
        // 0. Collect Output (if any)
        // 1. Load Input (if requested)
        // 2. Load Fuel (if requested)
        // 3. Close & Finish? Or just Finish and leave open? usually leave open to
        // watch.

        try {
            switch (step) {
                case 0: // Check Output Slot (2)
                    ItemStack output = handler.getSlot(2).getItem();
                    if (!output.isEmpty()) {
                        LOGGER.info("Collecting output: " + output.getItem());
                        // Shift-click output is safe and standard for clearing result
                        client.gameMode.handleContainerInput(syncId, 2, 0, ContainerInput.QUICK_MOVE, client.player);
                        timer = 10;
                    }
                    step++;
                    break;

                case 1: // Load Input Slot (0)
                    if (inputItem != null) {
                        // Current Input Slot item
                        ItemStack currentInput = handler.getSlot(0).getItem();
                        // If slot already has different item, or we need to top up
                        // Precise Logic:
                        // 1. Find item in Inv
                        // 2. Click Inv Slot (PICKUP)
                        // 3. Click Input Slot (PICKUP - swaps or places)
                        // 4. Click Inv Slot (PICKUP - puts back swapped item if any)

                        int slotToMove = findSlotWithItem(handler, inputItem);
                        if (slotToMove != -1) {
                            LOGGER.info("Moving " + inputItem + " from " + slotToMove + " to Input (0)");

                            // 1. Pick up from Inventory
                            client.gameMode.handleContainerInput(syncId, slotToMove, 0, ContainerInput.PICKUP,
                                    client.player);

                            // 2. Place in Input (0)
                            // Note: This operation is actually ONE tick for us, but the server handles it.
                            // We must send these packets in sequence.
                            // But clickSlot is generic. Ideally we wait a bit?
                            // No, we can send consecutive clicks.
                            // Wait, if we use timer, we need separate steps.

                            // Let's break this down into micro-steps to be safe and visual.
                            // But for simplicity, let's try sending immediate sequence.
                            // Actually, let's use a sub-state or just do it.

                            client.gameMode.handleContainerInput(syncId, 0, 0, ContainerInput.PICKUP, client.player);

                            // 3. Use the original slot to put back whatever we swapped (if any)
                            // If cursor is not empty (we swapped), put it back.
                            ItemStack cursor = client.player.containerMenu.getCarried();
                            if (!cursor.isEmpty()) {
                                client.gameMode.handleContainerInput(syncId, slotToMove, 0, ContainerInput.PICKUP,
                                        client.player);
                            }

                            timer = 10;
                        } else {
                            LOGGER.warn("Input item " + inputItem + " not found in inventory.");
                            result = "FAILURE_ITEM_NOT_FOUND";
                            finished = true;
                            return;
                        }
                    }
                    step++;
                    break;

                case 2: // Load Fuel Slot (1)
                    if (fuelItem != null) {
                        int slotToMove = findSlotWithItem(handler, fuelItem);
                        if (slotToMove != -1) {
                            LOGGER.info("Moving " + fuelItem + " from " + slotToMove + " to Fuel (1)");

                            // 1. Pick up
                            client.gameMode.handleContainerInput(syncId, slotToMove, 0, ContainerInput.PICKUP,
                                    client.player);
                            // 2. Place in Fuel (1)
                            client.gameMode.handleContainerInput(syncId, 1, 0, ContainerInput.PICKUP, client.player);
                            // 3. Return swap
                            ItemStack cursor = client.player.containerMenu.getCarried();
                            if (!cursor.isEmpty()) {
                                client.gameMode.handleContainerInput(syncId, slotToMove, 0, ContainerInput.PICKUP,
                                        client.player);
                            }

                            timer = 10;
                        } else {
                            LOGGER.warn("Fuel item " + fuelItem + " not found in inventory.");
                            result = "FAILURE_ITEM_NOT_FOUND";
                            finished = true;
                            return;
                        }
                    }
                    step++;
                    break;

                case 3:
                    LOGGER.info("Smelting setup complete.");
                    finished = true;
                    break;
            }
        } catch (Exception e) {
            LOGGER.error("Error in SmeltSkill", e);
            result = "FAILURE_EXCEPTION";
            finished = true;
        }
    }

    private int findSlotWithItem(FurnaceMenu handler, String itemId) {
        // Search Player Inventory Slots (3 to 38)
        for (int i = 3; i < handler.slots.size(); i++) {
            ItemStack s = handler.getSlot(i).getItem();
            if (!s.isEmpty()) {
                String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
                if (SmartBlockMatcher.countsAs(id, itemId)) {
                    return i;
                }
            }
        }
        return -1;
    }

    @Override
    public void stop(Minecraft client) {
        finished = true;
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("input", inputItem);
        json.addProperty("fuel", fuelItem);
        json.addProperty("message", "Smelting setup finished");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
