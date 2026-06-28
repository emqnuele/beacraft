package com.example.beacraft.skills;

import com.example.beacraft.utils.SmartBlockMatcher;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DiscardSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-discard");
    private boolean finished = false;
    private int timer = 0;
    private String result = "SUCCESS";

    private String itemQuery;
    private boolean discardAll;
    // private int quantity; // For now simplified to "all" or single stack logic

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        this.itemQuery = params.has("item") ? params.get("item").getAsString() : null;
        // Default to all for now as user prompt suggests "quantity: all"
        this.discardAll = true;

        this.timer = 0;
        this.finished = false;

        LOGGER.info("Starting DiscardSkill. Item: " + itemQuery);
    }

    @Override
    public void tick(MinecraftClient client) {
        if (finished || client.player == null)
            return;

        if (timer > 0) {
            timer--;
            return;
        }

        try {
            // Ensure we use the player's inventory handler.
            // If another screen is open (e.g. chest), we might want to discard FROM that
            // screen?
            // Usually "discard" means throw from player inventory.
            // For now, let's stick to PlayerScreenHandler to avoid accidents in containers.
            // If a container is open, dropping might behave differently?
            // Better to close screens first or handle strictly player inventory slots.

            if (client.player.currentScreenHandler != client.player.playerScreenHandler) {
                client.player.closeHandledScreen();
                timer = 5;
                return;
            }

            PlayerScreenHandler handler = client.player.playerScreenHandler;
            int syncId = handler.syncId;

            boolean foundAny = false;

            // Iterate through main inventory and hotbar (9-44)
            for (int i = 9; i <= 44; i++) {
                ItemStack s = handler.getSlot(i).getStack();
                if (!s.isEmpty()) {
                    String id = Registries.ITEM.getId(s.getItem()).toString();
                    if (SmartBlockMatcher.countsAs(id, itemQuery)) {
                        LOGGER.info("Discarding " + id + " from slot " + i);

                        // THROW action:
                        // button=0 -> Throw 1 item
                        // button=1 -> Throw entire stack
                        client.interactionManager.clickSlot(syncId, i, 1, SlotActionType.THROW, client.player);

                        foundAny = true;
                        timer = 5; // Wait a bit between throws
                        return; // Check next tick (sequential dropping)
                    }
                }
            }

            if (!foundAny) {
                LOGGER.info("No more " + itemQuery + " found to discard.");
                if (itemQuery != null) { // Only report failure if we looked for something specific
                    result = "FAILURE_ITEM_NOT_FOUND";
                }
                finished = true;
            }

        } catch (Exception e) {
            LOGGER.error("Error in DiscardSkill", e);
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
        json.addProperty("item", itemQuery);
        // json.addProperty("count", discardedCount); // Need to track this in future
        // logic
        json.addProperty("message", "Discard complete");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
