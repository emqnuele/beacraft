package com.example.beacraft.skills;

import com.example.beacraft.utils.Clicks;
import com.example.beacraft.utils.ItemQuery;
import com.example.beacraft.utils.Pace;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class EquipSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-equip");
    private boolean finished = false;
    private int timer = 0;

    private String itemQuery;
    private String destination;
    private String result = "SUCCESS";
    // a swap is done in the open inventory, a click at a time, for whoever is watching
    private final Clicks hand = new Clicks();
    private boolean swapping;

    @Override
    public void start(JsonObject params, Minecraft client) {
        this.itemQuery = params.has("item") ? params.get("item").getAsString() : null;
        this.destination = params.has("destination") ? params.get("destination").getAsString() : "mainhand";
        this.timer = 0;
        this.finished = false;

        LOGGER.info("Starting EquipSkill. Item: " + itemQuery + ", Dest: " + destination);
    }

    @Override
    public void tick(Minecraft client) {
        if (finished || client.player == null)
            return;

        if (!hand.idle()) {
            hand.tick();
            return;
        }
        if (timer > 0) {
            timer--;
            return;
        }
        if (swapping) {
            client.player.closeContainer();
            finished = true;
            return;
        }

        try {
            // We use InventoryMenu (Inventory)
            // Even if GUI is not open, player.inventoryMenu is the default container.
            // Note: clickSlot requires the open handler. If a chest is open, we can't
            // easily access armor slots via standard IDs?
            // Actually we should verify no other screen is open, or close it.

            if (client.player.containerMenu != client.player.inventoryMenu) {
                // Close other screens to safely manipulate equipment
                client.player.closeContainer();
                timer = 5;
                return;
            }

            InventoryMenu handler = client.player.inventoryMenu;
            int syncId = handler.containerId;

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
                ItemStack s = handler.getSlot(i).getItem();
                if (!s.isEmpty()) {
                    String id = BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
                    if (ItemQuery.matches(id, itemQuery)) {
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
                    client.player.getInventory().setSelectedSlot(hotbarSlot);
                    client.getConnection().send(new ServerboundSetCarriedItemPacket(hotbarSlot));
                    finished = true;
                } else {
                    // In main inventory. Swap with current hotbar slot.
                    int currentHotbarSlot = client.player.getInventory().getSelectedSlot();
                    int targetSlot = 36 + currentHotbarSlot;

                    LOGGER.info("Swapping slot " + foundSlot + " with hotbar " + targetSlot);

                    // Swap logic: Pickup A, Pickup B, Pickup A (put B back)
                    swap(client, handler, foundSlot, targetSlot);
                }

            } else if (destination.equalsIgnoreCase("armor")) {
                // Shift-click works for armor
                LOGGER.info("Equipping armor via Quick Move");
                int from = foundSlot;
                openInventory(client);
                hand.then(() -> {
                    client.gameMode.handleContainerInput(syncId, from, 0, ContainerInput.QUICK_MOVE, client.player);
                    return true;
                });

            } else if (destination.equalsIgnoreCase("offhand")) {
                int targetSlot = 45;
                if (foundSlot == 45) {
                    finished = true; // Already there
                    return;
                }
                LOGGER.info("Swapping slot " + foundSlot + " with Offhand (45)");
                swap(client, handler, foundSlot, targetSlot);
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

    /** The inventory screen, open for the swap: the server needs no screen, whoever watches does. */
    private void openInventory(Minecraft client) {
        client.setScreenAndShow(new InventoryScreen(client.player));
        hand.opened();
        swapping = true;
        // a glance at where it went before the screen goes
        timer = Pace.linger();
    }

    /** Pick up A, drop it on B, and put what was on B back where A was. */
    private void swap(Minecraft client, InventoryMenu handler, int from, int to) {
        int syncId = handler.containerId;
        openInventory(client);
        hand.then(() -> {
            client.gameMode.handleContainerInput(syncId, from, 0, ContainerInput.PICKUP, client.player);
            return true;
        });
        hand.then(() -> {
            client.gameMode.handleContainerInput(syncId, to, 0, ContainerInput.PICKUP, client.player);
            return true;
        });
        hand.then(() -> {
            if (handler.getCarried().isEmpty()) {
                return false;
            }
            client.gameMode.handleContainerInput(syncId, from, 0, ContainerInput.PICKUP, client.player);
            return true;
        });
    }

    @Override
    public void stop(Minecraft client) {
        hand.clear();
        if (swapping && client.player != null) {
            client.player.closeContainer();
        }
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
