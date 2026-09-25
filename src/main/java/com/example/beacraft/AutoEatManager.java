package com.example.beacraft;

import com.example.beacraft.skills.EatSkill;
import com.example.beacraft.skills.Skill;
import com.example.beacraft.utils.Reflexes;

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

        if (cooldown > 0) {
            cooldown--;
            return;
        }

        // already eating, on her own or because she was asked to
        Skill running = ActionManager.getCurrentSkill();
        if (running instanceof EatSkill) {
            return;
        }
        // a fight or a flight has the body; the fight heals on its own
        if (running != null && !ActionManager.isOnRequest()) {
            return;
        }

        int food = client.player.getFoodData().getFoodLevel();
        float health = client.player.getHealth();
        boolean idle = running == null;
        // with nothing edible this fired every five seconds and failed every time
        if (!Reflexes.shouldEat(food, health, idle) || !EatSkill.hasFood(client)) {
            return;
        }

        LOGGER.info("AutoEat: food " + food + "/20, health " + health + (idle ? "" : " (emergency)"));
        String why = idle ? "eat" : "eating: hurt and hungry";
        ActionManager.startReflex("eat", new EatSkill(true), new JsonObject(), why,
                (idle ? "eating: food was " : "eating first, hurt and hungry: food was ") + food + "/20");
        cooldown = 100; // 5 seconds
    }
}
