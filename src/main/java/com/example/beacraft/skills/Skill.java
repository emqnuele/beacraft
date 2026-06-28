package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;

public interface Skill {
    void start(JsonObject params, MinecraftClient client);

    void tick(MinecraftClient client);

    void stop(MinecraftClient client);

    boolean isFinished();

    default JsonObject getFeedback() {
        return null; // By default, no detailed feedback
    }

    default String getResult() {
        return "SUCCESS";
    }
}
