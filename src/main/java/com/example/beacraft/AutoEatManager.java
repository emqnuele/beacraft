package com.example.beacraft;

import com.example.beacraft.skills.EatSkill;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AutoEatManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-auto-eat");
    private static int cooldown = 0;

    public static void reset() {
        cooldown = 0;
    }

    public static void tick(Minecraft client) {
        if (client.player == null || client.level == null)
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
        if (client.player.getFoodData().getFoodLevel() < 20) {
            // We are hungry and doing nothing.
            // Let's eat!
            // with nothing edible this fired every five seconds and failed every time
            if (!EatSkill.hasFood(client)) {
                return;
            }
            int food = client.player.getFoodData().getFoodLevel();
            LOGGER.info("AutoEat: Hunger detected (" + food + "/20). Starting EatSkill.");

            ActionManager.startReflex("eat", new EatSkill(), new JsonObject(), "eat",
                    "eating: food was " + food + "/20");

            // Set cooldown to prevent spam if EatSkill fails instantly (e.g. no food)
            cooldown = 100; // 5 seconds
        }
    }
}
