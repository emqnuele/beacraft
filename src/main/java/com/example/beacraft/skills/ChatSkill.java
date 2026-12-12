package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ChatSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-chat");
    private boolean finished = false;
    private String result = "SUCCESS";
    private String message = "the chat action needs a message.";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (params.has("message")) {
            String msg = params.get("message").getAsString();
            String prefix = com.example.beacraft.utils.Planners.baritonePrefix();
            if (prefix != null && !prefix.isEmpty() && msg.startsWith(prefix)) {
                // Baritone would run it as a command and nobody would read it
                result = "FAILURE_BARITONE_PREFIX";
                message = "a chat line starting with '" + prefix + "' is a Baritone command on this client; say it"
                        + " without the '" + prefix + "'.";
            } else if (client.player != null && msg.startsWith("/") && msg.length() > 1) {
                // sendChat posts a slash line as plain text; the chat screen runs it through sendCommand
                LOGGER.info("Running command: " + msg);
                client.player.connection.sendCommand(msg.substring(1));
                message = "ran the command: " + msg;
            } else if (client.player != null) {
                LOGGER.info("Sending chat message: " + msg);
                client.player.connection.sendChat(msg);
                message = "said in chat: " + msg;
            }
        } else {
            LOGGER.warn("Chat action missing 'message' parameter");
            result = "FAILURE_MISSING_ARGS";
        }
        // Chat is instant, so we finish immediately
        finished = true;
    }

    @Override
    public void tick(Minecraft client) {
        // No tick logic needed
        finished = true;
    }

    @Override
    public void stop(Minecraft client) {
        // Nothing to stop
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
