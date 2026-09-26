package com.example.beacraft.utils;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

/**
 * What the server has said about a block, as against what the client guessed.
 *
 * <p>A block placed or broken through the game mode changes on the client at
 * once, as a prediction; the server's own state is kept aside until it answers
 * the click, and only then is it put back into the world. Reading the world
 * before that answer reads the guess: with a quarter of a second of ping, a
 * block a server refused (a claim, spawn protection, an anticheat) still
 * looked placed when the check ran, and the answer said it was.
 */
public final class ServerTruth {

    private ServerTruth() {
    }

    /** No change of hers to this block is still waiting for the server to answer. */
    public static boolean settled(ClientLevel level, BlockPos pos) {
        return !level.getBlockStatePredictionHandler().serverVerifiedStates.containsKey(pos.asLong());
    }
}
