package com.example.beacraft.skills;

import com.example.beacraft.utils.SmartBlockMatcher;
import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.Registries;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class EquipSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-equip");
    private boolean finished = false;
    private int timer = 0;

    private String itemQuery;
    private String destination;
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        this.itemQuery = params.has("item") ? params.get("item").getAsString() : null;
        this.destination = params.has("destination") ? params.get("destination").getAsString() : "mainhand";
        this.timer = 0;
        this.finished = false;

        LOGGER.info("Starting EquipSkill. Item: " + itemQuery + ", Dest: " + destination);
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
            // We use PlayerScreenHandler (Inventory)
            // Even if GUI is not open, player.playerScreenHandler is the default container.
            // Note: clickSlot requires the open handler. If a chest is open, we can't
            // easily access armor slots via standard IDs?
            // Actually we should verify no other screen is open, or close it.

            if (client.player.currentScreenHandler != client.player.playerScreenHandler) {
                // Close other screens to safely manipulate equipment
                client.player.closeHandledScreen();
                timer = 5;
                return;
            }

            PlayerScreenHandler handler = client.player.playerScreenHandler;
            int syncId = handler.syncId;

            // Find item
            // Player Handler Slots:
            // 0: Craft Result
            // 1-4: Craft Grid
            // 5-8: Armor
            // 9-35: Main Inv
            // 36-44: Hotbar
            // 45: Offhand

            int foundSlot = -1;

            // Search 9 to 44 (Main + Hotbar)
            for (int i = 9; i <= 44; i++) {
                ItemStack s = handler.getSlot(i).getStack();
                if (!s.isEmpty()) {
                    String id = Registries.ITEM.getId(s.getItem()).toString();
                    if (SmartBlockMatcher.countsAs(id, itemQuery)) {
                        foundSlot = i;
                        break;
                    }
                }
            }

            if (foundSlot == -1) {
                LOGGER.warn("Item " + itemQuery + " not found in inventory.");
                result = "FAILURE_ITEM_NOT_FOUND";
                finished = true;
                return;
            }

            LOGGER.info("Found " + itemQuery + " at slot " + foundSlot);

            if (destination.equalsIgnoreCase("mainhand")) {
                // If already in hotbar (36-44):
                if (foundSlot >= 36 && foundSlot <= 44) {
                    int hotbarSlot = foundSlot - 36;
                    LOGGER.info("Item in hotbar (" + hotbarSlot + "). Switching selection.");
                    client.player.getInventory().selectedSlot = hotbarSlot;
                    client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(hotbarSlot));
                    finished = true;
                } else {
                    // In main inventory. Swap with current hotbar slot.
                    int currentHotbarSlot = client.player.getInventory().selectedSlot;
                    int targetSlot = 36 + currentHotbarSlot;

                    LOGGER.info("Swapping slot " + foundSlot + " with hotbar " + targetSlot);

                    // Swap logic: Pickup A, Pickup B, Pickup A (put B back)
                    client.interactionManager.clickSlot(syncId, foundSlot, 0, SlotActionType.PICKUP, client.player);
                    client.interactionManager.clickSlot(syncId, targetSlot, 0, SlotActionType.PICKUP, client.player);

                    // If we are holding something now (what was in hotbar), put it in foundSlot
                    if (!handler.getCursorStack().isEmpty()) {
                        client.interactionManager.clickSlot(syncId, foundSlot, 0, SlotActionType.PICKUP, client.player);
                    }
                    finished = true;
                }

            } else if (destination.equalsIgnoreCase("armor")) {
                // Shift-click works for armor
                LOGGER.info("Equipping armor via Quick Move");
                client.interactionManager.clickSlot(syncId, foundSlot, 0, SlotActionType.QUICK_MOVE, client.player);
                finished = true;

            } else if (destination.equalsIgnoreCase("offhand")) {
                int targetSlot = 45;
                if (foundSlot == 45) {
                    finished = true; // Already there
                    return;
                }
                LOGGER.info("Swapping slot " + foundSlot + " with Offhand (45)");
                client.interactionManager.clickSlot(syncId, foundSlot, 0, SlotActionType.PICKUP, client.player);
                client.interactionManager.clickSlot(syncId, targetSlot, 0, SlotActionType.PICKUP, client.player);
                if (!handler.getCursorStack().isEmpty()) {
                    client.interactionManager.clickSlot(syncId, foundSlot, 0, SlotActionType.PICKUP, client.player);
                }
                finished = true;
            } else {
                LOGGER.warn("Unknown destination: " + destination);
                result = "FAILURE_INVALID_ARGS";
                finished = true;
            }

        } catch (Exception e) {
            LOGGER.error("Error in EquipSkill", e);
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
        json.addProperty("item", itemQuery);
        json.addProperty("destination", destination);
        json.addProperty("message", "Equip action finished");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
