package com.example.beacraft;

import com.example.beacraft.skills.EatSkill;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AutoEatManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-auto-eat");
    private static int cooldown = 0;

    public static void reset() {
        cooldown = 0;
    }

    public static void tick(MinecraftClient client) {
        if (client.player == null || client.world == null)
            return;

        // Decrease cooldown
        if (cooldown > 0) {
            cooldown--;
            return;
        }

        // 1. Condition: Must be Idle (ActionManager has no active skill)
        if (ActionManager.getCurrentSkill() != null) {
            return;
        }

        // 2. Condition: Must be Hungry
        // foodLevel is 0-20. 20 is full.
        if (client.player.getHungerManager().getFoodLevel() < 20) {
            // We are hungry and doing nothing.
            // Let's eat!
            LOGGER.info("AutoEat: Hunger detected (" + client.player.getHungerManager().getFoodLevel()
                    + "/20). Starting EatSkill.");

            ActionManager.startSkill(new EatSkill(), new JsonObject());

            // Set cooldown to prevent spam if EatSkill fails instantly (e.g. no food)
            cooldown = 100; // 5 seconds
        }
    }
}
