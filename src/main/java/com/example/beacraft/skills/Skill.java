package com.example.beacraft.skills;

import com.example.beacraft.Protocol;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;

import java.util.List;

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

    /** One plain sentence on how it went: the part of the answer the agent reads first. */
    default String message() {
        return Protocol.messageOf(getFeedback());
    }

    /** Where it has got to, for the answer when the watchdog gives up on it. */
    default String describeProgress() {
        return "";
    }

    /** What it did, step by step, so a failure explains itself. */
    default List<String> log() {
        return List.of();
    }
}
