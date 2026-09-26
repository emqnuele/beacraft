package com.example.beacraft.utils;

import net.minecraft.world.phys.AABB;

/** When the game hands her a dropped item on its own. */
public final class Pickups {

    private Pickups() {
    }

    /**
     * Vanilla takes every item touching her box grown by a block sideways and
     * half a block up and down (bytecode, 26.2: {@code Player.aiStep}). A drop
     * one block down in a hole beside her is outside it, however close.
     */
    public static boolean touches(AABB body, AABB item) {
        return body.inflate(1.0, 0.5, 1.0).intersects(item);
    }
}
