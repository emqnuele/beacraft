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

    /**
     * Aiming right now (a click, a swing): a glance asked for meanwhile waits,
     * because the server takes the look it last received for the click.
     */
    default boolean holdsHead() {
        return false;
    }

    /**
     * Goes on for as long as it is wanted (following someone): the request is
     * answered as soon as it has started, and its end is reported on its own.
     */
    default boolean answersAtStart() {
        return false;
    }
}
