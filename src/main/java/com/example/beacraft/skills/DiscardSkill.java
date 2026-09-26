package com.example.beacraft.skills;

import com.example.beacraft.utils.ItemQuery;
import com.example.beacraft.utils.Pace;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class DiscardSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-discard");
    private boolean finished = false;
    private int timer = 0;
    private String result = "SUCCESS";

    private String itemQuery;
    private boolean discardAll;

    // How many are still owed. Only meaningful when a count was asked for:
    // "give Marco 5 wood" must not empty the whole inventory into his face.
    private int remaining;
    private int dropped;

    @Override
    public void start(JsonObject params, Minecraft client) {
        this.itemQuery = params.has("item") ? params.get("item").getAsString() : null;
        this.remaining = params.has("count") ? Math.max(0, params.get("count").getAsInt()) : 0;
        this.discardAll = this.remaining == 0;
        this.dropped = 0;

        this.timer = 0;
        this.finished = false;

        LOGGER.info("Starting DiscardSkill. Item: " + itemQuery
                + (discardAll ? " (all)" : " x" + remaining));
    }

    @Override
    public void tick(Minecraft client) {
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
            // For now, let's stick to InventoryMenu to avoid accidents in containers.
            // If a container is open, dropping might behave differently?
            // Better to close screens first or handle strictly player inventory slots.

            if (client.player.containerMenu != client.player.inventoryMenu) {
                client.player.closeContainer();
                timer = 5;
                return;
            }

            InventoryMenu handler = client.player.inventoryMenu;
            int syncId = handler.containerId;

            boolean foundAny = false;

            // Iterate through main inventory and hotbar (9-44)
            for (int i = 9; i <= 44; i++) {
                ItemStack s = handler.getSlot(i).getItem();
                if (!s.isEmpty()) {
                    String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
                    if (ItemQuery.matches(id, itemQuery)) {
                        // THROW action: button=0 throws one, button=1 the stack.
                        // Vanilla has no "throw exactly N", so whole stacks go
                        // first and the remainder goes one at a time.
                        boolean wholeStack = discardAll || s.getCount() <= remaining;
                        int button = wholeStack ? 1 : 0;
                        int thrown = wholeStack ? s.getCount() : 1;

                        LOGGER.info("Discarding " + (wholeStack ? "stack of " : "1 ") + id
                                + " from slot " + i);
                        client.gameMode.handleContainerInput(syncId, i, button, ContainerInput.THROW,
                                client.player);

                        dropped += thrown;
                        if (!discardAll) {
                            remaining -= thrown;
                            if (remaining <= 0) {
                                finished = true;
                                return;
                            }
                        }

                        foundAny = true;
                        timer = Math.max(wholeStack ? 5 : 2, Pace.click());
                        return; // Check next tick (sequential dropping)
                    }
                }
            }

            if (!foundAny) {
                LOGGER.info("No more " + itemQuery + " found to discard.");
                // Having dropped some of what was asked for is a partial success,
                // not a failure: she gave what she had.
                if (itemQuery != null && dropped == 0) {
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
        json.addProperty("item", itemQuery);
        json.addProperty("count", dropped);
        json.addProperty("message", dropped == 0 && itemQuery != null
                ? "you carry no " + itemQuery + " (names are exact: stone is not cobblestone)"
                : "dropped " + dropped + " " + itemQuery);
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
