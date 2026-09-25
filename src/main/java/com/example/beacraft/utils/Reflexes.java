package com.example.beacraft.utils;

import java.util.Set;

/**
 * When the body acts on its own. The thresholds are the owner's decision and
 * mindcraft's (src/agent/agent.js#L191-L195, src/agent/modes.js#L79-L83).
 */
public final class Reflexes {

    /** She eats on her own at this much food or less, when nothing else is going on. */
    public static final int EAT_AT_FOOD = 14;
    /** Below this health, being hungry at all is an emergency worth interrupting for. */
    public static final float EMERGENCY_HEALTH = 10.0f;
    /** Below this health, hit, and with nothing to fight back with, she runs. */
    public static final float FLEE_HEALTH = 6.0f;
    public static final int FLEE_DISTANCE = 20;

    // food that hurts more than it feeds
    private static final Set<String> BANNED_FOOD = Set.of("rotten_flesh", "spider_eye", "poisonous_potato",
            "pufferfish", "chicken");

    private Reflexes() {
    }

    public static boolean isBannedFood(String itemId) {
        return BANNED_FOOD.contains(ItemQuery.normalize(itemId));
    }

    /** Hungry enough to eat right now, given whether she is busy. */
    public static boolean shouldEat(int food, float health, boolean idle) {
        return idle ? food <= EAT_AT_FOOD : isEatingEmergency(food, health);
    }

    /** Hurt and hungry: the one case eating may interrupt what she was asked to do. */
    public static boolean isEatingEmergency(int food, float health) {
        return health < EMERGENCY_HEALTH && food <= 19;
    }

    public static boolean shouldFlee(float health, boolean hasWeapon) {
        return health < FLEE_HEALTH && !hasWeapon;
    }

    /** Swords, axes, spears, a mace, a trident: something to fight back with. */
    public static boolean isWeapon(String itemId) {
        String id = ItemQuery.normalize(itemId);
        return id.endsWith("_sword") || id.endsWith("_axe") || id.endsWith("_spear") || id.equals("mace")
                || id.equals("trident");
    }
}
