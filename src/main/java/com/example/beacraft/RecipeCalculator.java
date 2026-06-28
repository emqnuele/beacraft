package com.example.beacraft;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.recipe.RecipeEntry;
import net.minecraft.recipe.RecipeManager;
import net.minecraft.recipe.RecipeType;
import net.minecraft.registry.Registries;
import net.minecraft.recipe.CraftingRecipe;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class RecipeCalculator {

    public static List<CraftableResult> getCraftableItems(MinecraftClient client, int gridWidth, int gridHeight) {
        List<CraftableResult> results = new ArrayList<>();
        ClientPlayerEntity player = client.player;
        if (player == null || client.world == null)
            return results;

        RecipeManager recipeManager = client.world.getRecipeManager();
        // Get all crafting recipes
        List<RecipeEntry<CraftingRecipe>> recipes = recipeManager.listAllOfType(RecipeType.CRAFTING);

        // Snapshot inventory
        PlayerInventory inv = player.getInventory();
        Map<String, Integer> availableItems = new HashMap<>();

        for (int i = 0; i < inv.size(); i++) {
            ItemStack stack = inv.getStack(i);
            if (!stack.isEmpty()) {
                String itemId = Registries.ITEM.getId(stack.getItem()).toString();
                availableItems.put(itemId, availableItems.getOrDefault(itemId, 0) + stack.getCount());
            }
        }

        for (RecipeEntry<CraftingRecipe> entry : recipes) {
            CraftingRecipe recipe = entry.value();

            // Check dimensions
            // Some recipes don't strictly enforce width/height in the same way, but most
            // shaped recipes do.
            // Shapeless recipes fit anywhere as long as count <= grid size.
            // Simplified check: if recipe requires > gridWidth or > gridHeight, skip.
            // Note: Minecraft recipes can be confusing regarding dimensions.
            // A 3x1 recipe needs a 3-wide grid.

            // Getting width/height from recipe is sometimes tricky depending on
            // implementation (Shaped vs Shapeless).
            // But we can check if it fits.
            // For now, let's trust the recipe's fit method if we could, but we are on
            // client.
            // Actually, `recipe.fits(gridWidth, gridHeight)` is the standard check.
            if (!recipe.fits(gridWidth, gridHeight)) {
                continue;
            }

            // Check ingredients
            // This is a complex problem (Knapsack/Bin Packing-ish) if we want exact max
            // craftable.
            // But we requested "Simple Smart Filtering".
            // We just need to know if we can craft AT LEAST ONE.

            if (canCraft(recipe, availableItems)) {
                // Calculate max craftable?
                // For simplified version, just sending "Yes I can craft this" is enough for the
                // LLM.
                // But the doc says "max_craftable" would be nice.
                // Let's at least capture the item name.

                ItemStack result = recipe.getResult(client.world.getRegistryManager());
                String resultId = Registries.ITEM.getId(result.getItem()).toString();

                int max = calculateMaxCraftable(recipe, availableItems);
                if (max > 0) {
                    results.add(new CraftableResult(resultId, max));
                }
            }
        }

        // Remove duplicates (e.g. multiple recipes for same item), keeping max count
        // Or just return list.
        return mergeResults(results);
    }

    public static boolean canCraft(CraftingRecipe recipe, Map<String, Integer> availableItems) {
        return calculateMaxCraftable(recipe, availableItems) > 0;
    }

    public static Map<String, Integer> getAvailableItems(net.minecraft.entity.player.PlayerInventory inv) {
        Map<String, Integer> availableItems = new HashMap<>();
        for (int i = 0; i < inv.size(); i++) {
            ItemStack stack = inv.getStack(i);
            if (!stack.isEmpty()) {
                String itemId = Registries.ITEM.getId(stack.getItem()).toString();
                availableItems.put(itemId, availableItems.getOrDefault(itemId, 0) + stack.getCount());
            }
        }
        return availableItems;
    }

    // SIMPLIFIED APPROACH:
    // Assume ingredients are distinct items for now or just check simple counts.
    // A truly robust calculator is complex.
    // Let's implement a "Greedy" check.

    public static int calculateMaxCraftable(CraftingRecipe recipe, Map<String, Integer> availableItems) {

        return checkRecipeLimit(recipe, availableItems);
    }

    private static int checkRecipeLimit(CraftingRecipe recipe, Map<String, Integer> totalAvailable) {
        // This needs handle tags.
        // Recipe structure: getIngredients() -> DefaultedList<Ingredient>
        // Each ingredient has a list of matching item stacks.

        // We need to find a combination of items in inventory that satisfies all
        // ingredients.
        // This is a constraint satisfaction problem.

        // HEURISTIC:
        // For each ingredient slot, find the item in inventory that matches and has
        // highest count?
        // No, we need to subtract.

        // Let's assume we want to find MAX craftable.
        // We can brute force "can I craft k?" via binary search or just linear check?
        // Given usage, linear check 1..64 is fine.

        int max = 0;
        // Optimization: just check up to 64
        // But wait, we need to decrement a copy of inventory.

        Map<String, Integer> temp = new HashMap<>(totalAvailable);

        // Limit to 64 batches for performance
        for (int k = 0; k < 64; k++) {
            if (canCraftSingle(recipe, temp)) {
                max++;
            } else {
                break;
            }
        }
        return max;
    }

    private static boolean canCraftSingle(CraftingRecipe recipe, Map<String, Integer> currentInv) {
        // For each ingredient in the recipe
        for (var ingredient : recipe.getIngredients()) {
            if (ingredient.isEmpty())
                continue;

            // Check if we have ANY item that matches this ingredient
            boolean found = false;

            // Ingredient matches multiple items (e.g. oak_planks, birch_planks)
            // We need to pick one that we have in 'currentInv'
            for (var stack : ingredient.getMatchingStacks()) {
                String id = Registries.ITEM.getId(stack.getItem()).toString();
                if (currentInv.containsKey(id) && currentInv.get(id) > 0) {
                    // Use it
                    currentInv.put(id, currentInv.get(id) - 1);
                    found = true;
                    break;
                }
            }

            if (!found)
                return false;
        }
        return true;
    }

    private static List<CraftableResult> mergeResults(List<CraftableResult> input) {
        Map<String, Integer> map = new HashMap<>();
        for (var r : input) {
            map.put(r.itemId, Math.max(map.getOrDefault(r.itemId, 0), r.count));
        }
        List<CraftableResult> out = new ArrayList<>();
        for (var entry : map.entrySet()) {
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
