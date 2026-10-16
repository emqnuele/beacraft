package com.example.beacraft;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * What the player could make right now.
 *
 * <p>The client's recipe book lists every recipe the server synced, unlocked or
 * not, so each one is checked against the player's own book: only what she has
 * unlocked is offered, and it never claims something the server would refuse.
 */
public class RecipeCalculator {

    /** Crafting more than a stack's worth in one answer is not useful. */
    private static final int MAX_BATCHES = 64;

    public static List<CraftableResult> getCraftableItems(Minecraft client, int gridWidth, int gridHeight) {
        List<CraftableResult> results = new ArrayList<>();
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return results;
        }

        Map<String, Integer> available = getAvailableItems(player.getInventory());

        for (RecipeCollection collection : player.getRecipeBook().getCollections()) {
            for (RecipeHolder<?> entry : collection.getRecipes()) {
                if (!isUnlockedCrafting(player, entry)) {
                    continue;
                }
                List<Ingredient> requirements = requirementsOf(entry);
                if (requirements.isEmpty() || !fits(entry, gridWidth, gridHeight)) {
                    continue;
                }

                int batches = maxCraftable(requirements, available);
                if (batches <= 0) {
                    continue;
                }

                ItemStack result = entry.value().getResultItem(client.level.registryAccess());
                if (!result.isEmpty()) {
                    results.add(new CraftableResult(
                            BuiltInRegistries.ITEM.getKey(result.getItem()).toString(), batches));
                }
            }
        }

        return mergeResults(results);
    }

    /** A crafting recipe the player has unlocked: smelting and the like are not a grid's business. */
    public static boolean isUnlockedCrafting(LocalPlayer player, RecipeHolder<?> entry) {
        return entry.value() instanceof CraftingRecipe && player.getRecipeBook().contains(entry);
    }

    /** The ingredients that need something in a slot; a shaped recipe's gaps are not requirements. */
    public static List<Ingredient> requirementsOf(RecipeHolder<?> entry) {
        List<Ingredient> out = new ArrayList<>();
        for (Ingredient ingredient : entry.value().getIngredients()) {
            if (!ingredient.isEmpty()) {
                out.add(ingredient);
            }
        }
        return out;
    }

    /**
     * Whether a recipe fits a grid. A shaped recipe fits by its pattern, not by how
     * many ingredients it has: a slab is three planks in a row, which no 2x2 holds.
     */
    public static boolean fits(RecipeHolder<?> entry, int gridWidth, int gridHeight) {
        return entry.value().canCraftInDimensions(gridWidth, gridHeight);
    }

    public static Map<String, Integer> getAvailableItems(Inventory inv) {
        Map<String, Integer> availableItems = new HashMap<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty()) {
                String itemId = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                availableItems.put(itemId, availableItems.getOrDefault(itemId, 0) + stack.getCount());
            }
        }
        return availableItems;
    }

    public static int maxCraftable(List<Ingredient> requirements, Map<String, Integer> availableItems) {
        Map<String, Integer> remaining = new HashMap<>(availableItems);
        int batches = 0;
        while (batches < MAX_BATCHES && consumeOnce(requirements, remaining)) {
            batches++;
        }
        return batches;
    }

    /** Greedy: take the first matching item we hold for each ingredient. */
    private static boolean consumeOnce(List<Ingredient> requirements, Map<String, Integer> remaining) {
        Map<String, Integer> attempt = new HashMap<>(remaining);

        for (Ingredient ingredient : requirements) {
            if (ingredient.isEmpty()) {
                continue;
            }
            String taken = null;
            for (ItemStack candidate : ingredient.getItems()) {
                String id = BuiltInRegistries.ITEM.getKey(candidate.getItem()).toString();
                if (attempt.getOrDefault(id, 0) > 0) {
                    taken = id;
                    break;
                }
            }
            if (taken == null) {
                return false;
            }
            attempt.put(taken, attempt.get(taken) - 1);
        }

        remaining.clear();
        remaining.putAll(attempt);
        return true;
    }

    private static List<CraftableResult> mergeResults(List<CraftableResult> input) {
        Map<String, Integer> map = new HashMap<>();
        for (CraftableResult r : input) {
            map.put(r.itemId, Math.max(map.getOrDefault(r.itemId, 0), r.count));
        }
        List<CraftableResult> out = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : map.entrySet()) {
            out.add(new CraftableResult(entry.getKey(), entry.getValue()));
        }
        return out;
    }

    public static class CraftableResult {
        public String itemId;
        public int count;

        public CraftableResult(String id, int c) {
            this.itemId = id;
            this.count = c;
        }
    }
}
