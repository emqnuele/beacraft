package com.example.beacraft.utils;

import com.example.beacraft.RecipeCalculator;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * A recipe she knows without the recipe book: what goes in which cell.
 *
 * <p>The book only offers what she has unlocked, and a modded server may unlock
 * nothing: every craft then failed with the planks' ingredients in her pocket.
 * A person puts the logs in the grid anyway, because they know how planks are
 * made. The server sends every recipe it has, the mods' too, so she can, and
 * so she can also see beforehand what a grid will make on this server: a mod
 * recipe of the same shape can take the same cells and make something else.
 */
public final class HandRecipe {
    /** The path of the item it makes, "oak_planks". */
    public final String item;
    public final int count;
    public final int width;
    public final int height;
    /** Row by row, {@code width * height} of them; null is an empty cell. */
    public final List<Ingredient> cells;
    private final boolean vanilla;

    public HandRecipe(String item, int count, int width, int height, List<Ingredient> cells, boolean vanilla) {
        this.vanilla = vanilla;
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

    /** The items each cell takes, "minecraft:cobblestone", in the recipe's order; null for an empty cell. */
    public List<List<String>> options() {
        List<List<String>> out = new ArrayList<>();
        for (Ingredient cell : cells) {
            List<String> ids = new ArrayList<>();
            if (cell != null) {
                for (ItemStack option : cell.getItems()) {
                    String id = BuiltInRegistries.ITEM.getKey(option.getItem()).toString();
                    if (!ids.contains(id)) {
                        ids.add(id);
                    }
                }
            }
            out.add(cell == null ? null : ids);
        }
        return out;
    }

    /** Whether she can make it at least once with what she has. */
    public boolean feasible(Map<String, Integer> have) {
        return RecipeCalculator.maxCraftable(requirements(), have) > 0;
    }

    /** Every crafting recipe the server sent for what she asked for, the mods' too. */
    public static List<HandRecipe> candidates(Minecraft client, String query) {
        return all(client, query);
    }

    /** The game's own recipe, not one a mod added. */
    public boolean vanilla() {
        return vanilla;
    }

    /**
     * What this grid makes on this server, by the recipes it sent: the item's
     * path, or empty when nothing takes it. The server picks among all its
     * recipes, so a mod's recipe of the same shape can answer before this one.
     */
    public String makes(Minecraft client, CraftChoice.Plan plan) {
        List<ItemStack> stacks = new ArrayList<>();
        for (String id : plan.cells()) {
            stacks.add(id == null ? ItemStack.EMPTY
                    : new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(id))));
        }
        CraftingInput input = CraftingInput.of(width, height, stacks);
        Optional<RecipeHolder<CraftingRecipe>> match = client.level.getRecipeManager()
                .getRecipeFor(RecipeType.CRAFTING, input, client.level);
        if (match.isEmpty()) {
            return "";
        }
        ItemStack out = match.get().value().assemble(input, client.level.registryAccess());
        return out.isEmpty() ? "" : Hands.id(out);
    }

    private static List<HandRecipe> all(Minecraft client, String query) {
        List<HandRecipe> out = new ArrayList<>();
        for (RecipeHolder<CraftingRecipe> holder : client.level.getRecipeManager()
                .getAllRecipesFor(RecipeType.CRAFTING)) {
            ItemStack made = holder.value().getResultItem(client.level.registryAccess());
            if (!made.isEmpty() && ItemQuery.matches(Hands.id(made), query)) {
                HandRecipe recipe = read(holder.value(), made,
                        holder.id().getNamespace().equals("minecraft"));
                if (recipe != null) {
                    out.add(recipe);
                }
            }
        }
        return out;
    }

    /** The cells of one recipe; null for the special ones, which have none. */
    private static HandRecipe read(CraftingRecipe recipe, ItemStack made, boolean vanilla) {
        String kind = recipe instanceof ShapedRecipe ? "shaped"
                : recipe instanceof ShapelessRecipe ? "shapeless" : "";
        int width = recipe instanceof ShapedRecipe shaped ? shaped.getWidth() : 0;
        int height = recipe instanceof ShapedRecipe shaped ? shaped.getHeight() : 0;
        Shape<Ingredient> shape = Shape.of(kind, width, height, recipe.getIngredients(), Ingredient::isEmpty);
        if (shape == null) {
            return null;
        }
        return new HandRecipe(Hands.id(made), made.getCount(), shape.width(), shape.height(), shape.cells(),
                vanilla);
    }

    /** The side of the smallest grid that holds this many ingredients in any order. */
    static int shapelessWidth(int ingredients) {
        return ingredients <= 1 ? 1 : ingredients <= 4 ? 2 : 3;
    }

    /**
     * Where everything goes, the part that needs no running game: a shaped
     * recipe's cells row by row with its holes as null, a shapeless one's laid
     * in the smallest square that holds them.
     */
    record Shape<T>(int width, int height, List<T> cells) {

        /** Null for anything that is not made in a crafting grid, or whose cells do not match its size. */
        static <T> Shape<T> of(String kind, int width, int height, List<T> ingredients, Predicate<T> empty) {
            List<T> cells = new ArrayList<>();
            for (T ingredient : ingredients) {
                cells.add(empty.test(ingredient) ? null : ingredient);
            }
            if (kind.equals("shaped")) {
                return width > 0 && cells.size() == width * height ? new Shape<>(width, height, cells) : null;
            }
            if (kind.equals("shapeless") && !cells.isEmpty()) {
                int side = shapelessWidth(cells.size());
                while (cells.size() % side != 0) {
                    cells.add(null);
                }
                return new Shape<>(side, cells.size() / side, cells);
            }
            return null;
        }
    }
}
