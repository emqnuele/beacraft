package com.example.beacraft.utils;

import com.example.beacraft.RecipeCalculator;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.Ingredient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A recipe she knows without the recipe book: what goes in which cell.
 *
 * <p>The client is only told the recipes it has unlocked, and a modded server
 * may unlock none: every craft then failed with the planks' ingredients in her
 * pocket. A person puts the logs in the grid anyway, because they know how
 * planks are made. The game's own jar carries the vanilla recipes, so she can.
 */
public final class HandRecipe {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-hand-recipe");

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

    /** The items each cell takes, "minecraft:cobblestone", in the recipe's order; null for an empty cell. */
    public List<List<String>> options() {
        List<List<String>> out = new ArrayList<>();
        for (Ingredient cell : cells) {
            out.add(cell == null ? null : cell.items()
                    .map(h -> BuiltInRegistries.ITEM.getKey(h.value()).toString()).toList());
        }
        return out;
    }

    /** Whether she can make it at least once with what she has. */
    public boolean feasible(Map<String, Integer> have) {
        return RecipeCalculator.maxCraftable(requirements(), have) > 0;
    }

    /** Every recipe for what she asked for that she knows by heart; the game's own, all of them. */
    public static List<HandRecipe> candidates(Minecraft client, String query) {
        return all(client, query);
    }

    /** The game's own recipe: on this version they all are, read from the game's jar. */
    public boolean vanilla() {
        return true;
    }

    private static List<HandRecipe> all(Minecraft client, String query) {
        List<HandRecipe> out = new ArrayList<>();
        for (Identifier id : BuiltInRegistries.ITEM.keySet()) {
            if (!id.getNamespace().equals("minecraft") || !ItemQuery.matches(id.getPath(), query)) {
                continue;
            }
            try (InputStream in = Minecraft.class.getResourceAsStream(
                    "/data/minecraft/recipe/" + id.getPath() + ".json")) {
                if (in != null) {
                    HandRecipe recipe = read(JsonParser.parseReader(
                            new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
                    if (recipe != null && recipe.item.equals(id.getPath())) {
                        out.add(recipe);
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("Could not read the recipe of " + id, e);
            }
        }
        return out;
    }

    /** One recipe file; null for anything that is not made in a crafting grid. */
    static HandRecipe read(JsonObject json) {
        String type = json.get("type").getAsString();
        Shape shape = Shape.of(type, json);
        if (shape == null) {
            return null;
        }
        List<Ingredient> cells = new ArrayList<>();
        for (JsonElement cell : shape.cells) {
            Ingredient ingredient = cell == null ? null : ingredient(cell);
            if (cell != null && ingredient == null) {
                return null;
            }
            cells.add(ingredient);
        }
        JsonObject result = json.getAsJsonObject("result");
        String made = ItemQuery.normalize(result.get("id").getAsString());
        int count = result.has("count") ? result.get("count").getAsInt() : 1;
        return new HandRecipe(made, count, shape.width, shape.height, cells);
    }

    private static Ingredient ingredient(JsonElement json) {
        List<Item> items = new ArrayList<>();
        addItems(json, items);
        return items.isEmpty() ? null : Ingredient.of(items.toArray(new Item[0]));
    }

    // "minecraft:stick", "#minecraft:planks", {"item": …}, {"tag": …}, or any of several
    private static void addItems(JsonElement json, List<Item> into) {
        if (json.isJsonArray()) {
            json.getAsJsonArray().forEach(e -> addItems(e, into));
            return;
        }
        String name;
        if (json.isJsonObject()) {
            JsonObject o = json.getAsJsonObject();
            name = o.has("tag") ? "#" + o.get("tag").getAsString() : o.get("item").getAsString();
        } else {
            name = json.getAsString();
        }
        if (name.startsWith("#")) {
            TagKey<Item> tag = TagKey.create(Registries.ITEM, Identifier.parse(name.substring(1)));
            for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(tag)) {
                into.add(holder.value());
            }
        } else {
            BuiltInRegistries.ITEM.getOptional(Identifier.parse(name)).ifPresent(into::add);
        }
    }

    /** Where everything goes, before any of it is looked up: the part that needs no running game. */
    record Shape(int width, int height, List<JsonElement> cells) {

        static Shape of(String type, JsonObject json) {
            List<JsonElement> cells = new ArrayList<>();
            if (type.equals("minecraft:crafting_shaped")) {
                JsonArray rows = json.getAsJsonArray("pattern");
                JsonObject key = json.getAsJsonObject("key");
                int width = 0;
                for (JsonElement row : rows) {
                    width = Math.max(width, row.getAsString().length());
                }
                for (JsonElement row : rows) {
                    for (int x = 0; x < width; x++) {
                        char c = x < row.getAsString().length() ? row.getAsString().charAt(x) : ' ';
                        cells.add(c == ' ' ? null : key.get(String.valueOf(c)));
                    }
                }
                return new Shape(width, rows.size(), cells);
            }
            if (type.equals("minecraft:crafting_shapeless")) {
                json.getAsJsonArray("ingredients").forEach(cells::add);
                int width = cells.size() == 1 ? 1 : cells.size() <= 4 ? 2 : 3;
                while (cells.size() % width != 0) {
                    cells.add(null);
                }
                return new Shape(width, cells.size() / width, cells);
            }
            return null;
        }
    }
}
