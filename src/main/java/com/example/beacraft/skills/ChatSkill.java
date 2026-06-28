package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ChatSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-chat");
    private boolean finished = false;
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        if (params.has("message")) {
            String msg = params.get("message").getAsString();
            if (client.player != null) {
                LOGGER.info("Sending chat message: " + msg);
                client.player.networkHandler.sendChatMessage(msg);
            }
        } else {
            LOGGER.warn("Chat action missing 'message' parameter");
            result = "FAILURE_MISSING_ARGS";
        }
        // Chat is instant, so we finish immediately
        finished = true;
    }

    @Override
    public void tick(MinecraftClient client) {
        // No tick logic needed
        finished = true;
    }

    @Override
    public void stop(MinecraftClient client) {
        // Nothing to stop
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", "Chat packet sent");
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
