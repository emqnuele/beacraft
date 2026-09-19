package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;

public class InventorySkill implements Skill {
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (params.has("slot")) {
            int slot = params.get("slot").getAsInt();
            if (slot >= 0 && slot <= 8) {
                client.execute(() -> {
                    if (client.player != null) {
                        client.player.getInventory().getSelectedSlot() = slot;
                    }
                });
            } else {
                result = "FAILURE_INVALID_ARGS";
            }
        } else {
            result = "FAILURE_MISSING_ARGS";
        }
    }

    @Override
    public void stop(Minecraft client) {
    }

    @Override
    public void tick(Minecraft client) {
    }

    @Override
    public boolean isFinished() {
        return true;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", "Inventory slot selected");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
