package com.example.beacraft.skills;

import com.example.beacraft.utils.SmartBlockMatcher;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ContainerSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-container");
    private boolean finished = false;
    private int step = 0;
    private int timer = 0;

    private String itemQuery;
    private boolean isStoreMode; // true = store, false = retrieve
    private int movedCount = 0;
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        // Mode logic handled by ActionManager instantiating with mode, or we detect
        // from action name?
        // Let's pass mode via init or params?
        // ActionManager does: new ContainerSkill(). But params don't have action name
        // usually.
        // Actually ActionManager knows the action. It can pass it in params??
        // No, current ActionManager schema doesn't inject action name into params.
        // We will assume 'action' key IS in params because we parse the whole JSON?
        // Wait, ActionManager: "JsonObject params = json.has("parameters") ? ..."
        // It separates params.

        // Let's use a Hack: ActionManager sets a static mode? Or just pass a hidden
        // param.
        // Better: Infer from context or add setters. Interface doesn't have setters.
        // Ok, let's rely on 'action' being passed IN the parameters if we modify
        // ActionManager.
        // OR simply detect if we are moving TO chest or FROM chest based on available
        // items?
        // No, ambiguous.
        // Simplest: Add "mode": "store" or "retrieve" to the JSON params in
        // ActionManager call.

        if (client.player == null || client.player.currentScreenHandler == null) {
            LOGGER.warn("ContainerSkill failed: No GUI open.");
            result = "FAILURE_GUI_NOT_OPEN";
            finished = true;
            return;
        }

        this.itemQuery = params.has("item") ? params.get("item").getAsString() : null;

        // Assume 'mode' is passed. logic: store_item -> mode=store. retrieve_item ->
        // mode=retrieve.
        String mode = params.has("mode") ? params.get("mode").getAsString() : "store";
        this.isStoreMode = "store".equalsIgnoreCase(mode);

        this.step = 0;
        this.timer = 0;
        this.finished = false;

        LOGGER.info("Starting ContainerSkill. Mode: " + mode + ", Item: " + itemQuery);
    }

    @Override
    public void tick(MinecraftClient client) {
        if (finished || client.player == null)
            return;

        ScreenHandler handler = client.player.currentScreenHandler;
        // Generic container usually has rows.
        // But this works for Shulkers, Barrels, etc too.

        if (timer > 0) {
            timer--;
            return;
        }

        try {
            int syncId = handler.syncId;
            boolean performedAction = false;

            // Iterate slots
            // We need to know which slots are container vs player.
            // GenericContainerScreenHandler has getRows().
            // slots 0 to (rows*9)-1 are Container.
            // (rows*9) to end are Player.

            int containerSlotsEnd = 0;
            if (handler instanceof GenericContainerScreenHandler) {
                containerSlotsEnd = ((GenericContainerScreenHandler) handler).getRows() * 9;
            } else {
                // Fallback / Unknown container?
                // Most containers follow: inventory at end.
                // client.player.inventory.main.size() = 36 usually.
                containerSlotsEnd = handler.slots.size() - 36;
            }

            if (isStoreMode) {
                // Store: Move from Player (containerSlotsEnd -> End) to Chest
                for (int i = containerSlotsEnd; i < handler.slots.size(); i++) {
                    ItemStack s = handler.getSlot(i).getStack();
                    if (!s.isEmpty()) {
                        String id = Registries.ITEM.getId(s.getItem()).toString();
                        if (SmartBlockMatcher.countsAs(id, itemQuery)) {
                            // Found item to store
                            LOGGER.info("Storing " + id + " from slot " + i);
                            client.interactionManager.clickSlot(syncId, i, 0, SlotActionType.QUICK_MOVE, client.player);
                            // Only one click per tick to be safe/natural
                            performedAction = true;
                            timer = 5;
                            break;
                        }
                    }
                }
            } else {
                // Retrieve: Move from Chest (0 -> containerSlotsEnd) to Player
                for (int i = 0; i < containerSlotsEnd; i++) {
                    ItemStack s = handler.getSlot(i).getStack();
                    if (!s.isEmpty()) {
                        String id = Registries.ITEM.getId(s.getItem()).toString();
                        if (SmartBlockMatcher.countsAs(id, itemQuery)) {
                            // Found item to retrieve
                            LOGGER.info("Retrieving " + id + " from slot " + i);
                            client.interactionManager.clickSlot(syncId, i, 0, SlotActionType.QUICK_MOVE, client.player);
                            performedAction = true;
                            timer = 5;
                            break;
                        }
                    }
                }
            }

            if (!performedAction) {
                // No more items found to move.
                LOGGER.info("Container operation complete.");
                finished = true;
            }

        } catch (Exception e) {
            LOGGER.error("Error in ContainerSkill", e);
            result = "FAILURE_EXCEPTION";
            finished = true;
        }
    }

    @Override
    public void stop(MinecraftClient client) {
        finished = true;
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("mode", isStoreMode ? "store" : "retrieve");
        json.addProperty("item", itemQuery);
        // We could track movedCount if we implemented it fully
        json.addProperty("message", "Container operation complete");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
