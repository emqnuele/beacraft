package com.example.beacraft.skills;

import com.google.gson.JsonObject;

import net.minecraft.client.MinecraftClient;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class EatSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-eat");
    private boolean finished = false;
    private int timer = 0;
    private int eatTimer = 0;
    private int step = 0;
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        this.step = 0;
        this.timer = 0;
        this.eatTimer = 0;
        this.finished = false;
        this.result = "SUCCESS";
        LOGGER.info("Starting EatSkill.");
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
            switch (step) {
                case 0: // Find best food
                    int bestFoodSlot = findBestFoodSlot(client);

                    if (bestFoodSlot == -1) {
                        LOGGER.warn("No suitable food found in inventory.");
                        result = "FAILURE_NO_FOOD";
                        finished = true;
                        return;
                    }

                    LOGGER.info("Found best food at slot " + bestFoodSlot);

                    // Equip logic
                    // 36-44 is hotbar in ScreenHandler
                    if (bestFoodSlot >= 36 && bestFoodSlot <= 44) {
                        int hotbarSlot = bestFoodSlot - 36;
                        if (client.player.getInventory().selectedSlot != hotbarSlot) {
                            client.player.getInventory().selectedSlot = hotbarSlot;
                            client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(hotbarSlot));
                        }
                    } else {
                        // Swap with current hotbar slot
                        int currentHotbarSlot = client.player.getInventory().selectedSlot;
                        int targetSlot = 36 + currentHotbarSlot;
                        int syncId = client.player.playerScreenHandler.syncId;

                        client.interactionManager.clickSlot(syncId, bestFoodSlot, 0, SlotActionType.PICKUP,
                                client.player);
                        client.interactionManager.clickSlot(syncId, targetSlot, 0, SlotActionType.PICKUP,
                                client.player);
                        if (!client.player.playerScreenHandler.getCursorStack().isEmpty()) {
                            client.interactionManager.clickSlot(syncId, bestFoodSlot, 0, SlotActionType.PICKUP,
                                    client.player);
                        }
                    }

                    timer = 5; // Wait for swap
                    step++;
                    break;

                case 1: // Start eating
                    LOGGER.info("Starting to eat...");
                    client.options.useKey.setPressed(true);
                    // Food usage time varies, but 32 is standard.
                    // We can check item usage time if we want to be perfect, but 35 is safe.
                    eatTimer = 35;
                    step++;
                    break;

                case 2: // Wait for finish
                    if (eatTimer > 0) {
                        eatTimer--;
                        if (!client.options.useKey.isPressed()) {
                            client.options.useKey.setPressed(true);
                        }
                    } else {
                        LOGGER.info("Finished eating.");
                        client.options.useKey.setPressed(false);
                        finished = true;
                    }
                    break;
            }

        } catch (Exception e) {
            LOGGER.error("Error in EatSkill", e);
            client.options.useKey.setPressed(false);
            result = "FAILURE_EXCEPTION";
            finished = true;
        }
    }

    private int findBestFoodSlot(MinecraftClient client) {
        int bestSlot = -1;
        int bestScore = -1;

        PlayerScreenHandler handler = client.player.playerScreenHandler;
        // Search slots 9 to 44 (Main Inventory + Hotbar) + 45 (Offhand)
        // Usually we iterate 9 to 44. Offhand is 45.
        // Let's include 45 just in case.

        for (int i = 9; i <= 45; i++) {
            if (i >= handler.slots.size())
                continue;

            ItemStack stack = handler.getSlot(i).getStack();
            if (stack.isEmpty())
                continue;

            // Basic check: Is it food?
            if (stack.get(DataComponentTypes.FOOD) == null &&
                    stack.getItem() != Items.ENCHANTED_GOLDEN_APPLE && // Sometimes components differ
                    stack.getItem() != Items.GOLDEN_APPLE) {
                continue;
            }

            int score = getFoodScore(stack);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private int getFoodScore(ItemStack stack) {
        Item item = stack.getItem();
        String id = net.minecraft.registry.Registries.ITEM.getId(item).toString();

        // Priority: Enchanted Gapple > Gapple > Golden Carrot > Meat > Bread > Others
        if (item == Items.ENCHANTED_GOLDEN_APPLE)
            return 1000;
        if (item == Items.GOLDEN_APPLE)
            return 900;
        if (item == Items.GOLDEN_CARROT)
            return 800;

        // Meat Analysis
        if (id.contains("cooked")
                && (id.contains("beef") || id.contains("pork") || id.contains("mutton") || id.contains("chicken")))
            return 600;
        if (id.contains("cooked"))
            return 550; // Other cooked stuff (cod, salmon)

        if (item == Items.BREAD)
            return 500;
        if (item == Items.BAKED_POTATO)
            return 450;

        // Raw Meat
        if (id.contains("beef") || id.contains("pork"))
            return 400;

        // Veggies/Fruits
        if (item == Items.CARROT)
            return 300;
        if (item == Items.APPLE)
            return 250;
        if (item == Items.MELON_SLICE)
            return 200;

        if (item == Items.ROTTEN_FLESH || item == Items.SPIDER_EYE)
            return -10; // Avoid bad food unless desperate? For now, avoid.

        return 100; // Generic edible
    }

    @Override
    public void stop(MinecraftClient client) {
        client.options.useKey.setPressed(false);
        finished = true;
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public String getResult() {
        return result;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", "Finished eating");
        return json;
    }
}
