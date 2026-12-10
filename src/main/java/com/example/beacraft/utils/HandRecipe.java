package com.example.beacraft.utils;

import com.example.beacraft.RecipeCalculator;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A recipe she knows without the recipe book: what goes in which cell.
 *
 * <p>The book only offers what she has unlocked, and a modded server may unlock
 * nothing: every craft then failed with the planks' ingredients in her pocket.
 * A person puts the logs in the grid anyway, because they know how planks are
 * made. The server sends every recipe it has, the mods' too, so she can.
 */
public final class HandRecipe {
    /** The path of the item it makes, "oak_planks". */
    public final String item;
    public final int count;
    public final int width;
    public final int height;
    /** Row by row, {@code width * height} of them; null is an empty cell. */
    public final List<Ingredient> cells;

    public HandRecipe(String item, int count, int width, int height, List<Ingredient> cells) {
        this.item = item;
        this.count = Math.max(1, count);
        this.width = width;
        this.height = height;
        this.cells = cells;
    }

    public boolean fits(int gridWidth, int gridHeight) {
        return width <= gridWidth && height <= gridHeight;
    }

    /** The ingredients of one craft, one for each cell that takes something. */
    public List<Ingredient> requirements() {
        List<Ingredient> out = new ArrayList<>();
        for (Ingredient cell : cells) {
            if (cell != null) {
                out.add(cell);
            }
        }
        return out;
    }

    /** The recipe for what she asked for: one she can make now first, then one that needs no table. */
    public static HandRecipe find(Minecraft client, String query, Map<String, Integer> have) {
        HandRecipe best = null;
        int bestRank = Integer.MAX_VALUE;
        for (HandRecipe recipe : all(client, query)) {
            int rank = (RecipeCalculator.maxCraftable(recipe.requirements(), have) > 0 ? 0 : 2)
                    + (recipe.fits(2, 2) ? 0 : 1);
            if (rank < bestRank) {
                best = recipe;
                bestRank = rank;
            }
        }
        return best;
    }

    private static List<HandRecipe> all(Minecraft client, String query) {
        List<HandRecipe> out = new ArrayList<>();
        for (RecipeHolder<CraftingRecipe> holder : client.level.getRecipeManager()
                .getAllRecipesFor(RecipeType.CRAFTING)) {
            ItemStack made = holder.value().getResultItem(client.level.registryAccess());
            if (!made.isEmpty() && ItemQuery.matches(Hands.id(made), query)) {
                HandRecipe recipe = read(holder.value(), made);
                if (recipe != null) {
                    out.add(recipe);
                }
            }
        }
        return out;
    }

    /** The cells of one recipe; null for the special ones, which have none. */
    private static HandRecipe read(CraftingRecipe recipe, ItemStack made) {
        List<Ingredient> cells = new ArrayList<>();
        for (Ingredient ingredient : recipe.getIngredients()) {
            cells.add(ingredient.isEmpty() ? null : ingredient);
        }
        if (recipe instanceof ShapedRecipe shaped && cells.size() == shaped.getWidth() * shaped.getHeight()) {
            return new HandRecipe(Hands.id(made), made.getCount(), shaped.getWidth(), shaped.getHeight(), cells);
        }
        if (recipe instanceof ShapelessRecipe && !cells.isEmpty()) {
            int width = shapelessWidth(cells.size());
            while (cells.size() % width != 0) {
                cells.add(null);
            }
            return new HandRecipe(Hands.id(made), made.getCount(), width, cells.size() / width, cells);
        }
        return null;
    }

    /** The side of the smallest grid that holds this many ingredients in any order. */
    static int shapelessWidth(int ingredients) {
        return ingredients <= 1 ? 1 : ingredients <= 4 ? 2 : 3;
    }
}
