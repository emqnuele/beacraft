package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;

public interface Skill {
    void start(JsonObject params, Minecraft client);

    void tick(Minecraft client);

    void stop(Minecraft client);

    boolean isFinished();

    default JsonObject getFeedback() {
        return null; // By default, no detailed feedback
    }

    default String getResult() {
        return "SUCCESS";
    }
}
