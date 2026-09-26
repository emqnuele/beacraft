package com.example.beacraft.utils;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;

/**
 * Whether a block does something of its own when clicked: opens (a chest, a
 * table), toggles (a door, a lever) or takes the item (a composter, a fence
 * and a lead).
 *
 * <p>A block placed against one of these needs a crouch, or the click uses it
 * instead. Against anything else a player just clicks, and a body that crouches
 * for every block of a wall bobs up and down the whole build. The game decides
 * it the same way: a click goes to the block's {@code useItemOn}, then its
 * {@code useWithoutItem}, and a block that overrides neither has nothing to do.
 */
public final class Clickable {

    private static final Map<Class<?>, Boolean> KNOWN = new ConcurrentHashMap<>();
    // a chest reacts and a plain block does not; if the names say otherwise they are not the ones read here
    private static final boolean NAMES_HOLD = overridesUse(ChestBlock.class) && !overridesUse(Block.class);

    private Clickable() {
    }

    public static boolean reacts(Block block) {
        return reacts(block.getClass());
    }

    static boolean reacts(Class<?> block) {
        if (!NAMES_HOLD) {
            return true;
        }
        return KNOWN.computeIfAbsent(block, Clickable::overridesUse);
    }

    private static boolean overridesUse(Class<?> block) {
        try {
            for (Class<?> c = block; c != null && c != BlockBehaviour.class; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals("useWithoutItem") || m.getName().equals("useItemOn")) {
                        return true;
                    }
                }
            }
            return false;
        } catch (RuntimeException | LinkageError e) {
            // cannot tell: crouching is the safe side, it never uses the block by mistake
            return true;
        }
    }
}
