package com.example.beacraft.utils;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HandRecipeTest {

    private static HandRecipe.Shape shape(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        return HandRecipe.Shape.of(o.get("type").getAsString(), o);
    }

    private static String at(HandRecipe.Shape s, int i) {
        JsonElement e = s.cells().get(i);
        return e == null ? "-" : e.getAsString();
    }

    @Test
    void aShapedRecipeKeepsItsHoles() {
        HandRecipe.Shape s = shape("{\"type\":\"minecraft:crafting_shaped\",\"key\":{\"#\":\"stick\",\"X\":\"#planks\"},"
                + "\"pattern\":[\"XXX\",\" # \",\" # \"]}");
        assertEquals(3, s.width());
        assertEquals(3, s.height());
        StringBuilder grid = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            grid.append(at(s, i)).append(' ');
        }
        assertEquals("#planks #planks #planks - stick - - stick - ", grid.toString());
    }

    @Test
    void aRowShorterThanTheOthersIsFilledOut() {
        HandRecipe.Shape s = shape("{\"type\":\"minecraft:crafting_shaped\",\"key\":{\"X\":\"a\"},"
                + "\"pattern\":[\"XX\",\"X\"]}");
        assertEquals(4, s.cells().size());
        assertEquals("-", at(s, 3));
    }

    @Test
    void planksAreOneCellAndFitAPocketGrid() {
        HandRecipe.Shape s = shape("{\"type\":\"minecraft:crafting_shapeless\",\"ingredients\":[\"#oak_logs\"]}");
        assertEquals(1, s.width());
        assertEquals(1, s.height());
    }

    @Test
    void shapelessIngredientsFillTheSmallestSquare() {
        HandRecipe.Shape three = shape("{\"type\":\"minecraft:crafting_shapeless\",\"ingredients\":[\"a\",\"b\",\"c\"]}");
        assertEquals(2, three.width());
        assertEquals(2, three.height());
        HandRecipe.Shape five = shape(
                "{\"type\":\"minecraft:crafting_shapeless\",\"ingredients\":[\"a\",\"b\",\"c\",\"d\",\"e\"]}");
        assertEquals(3, five.width());
        assertEquals(2, five.height());
    }

    @Test
    void whatIsNotMadeInAGridIsNotARecipe() {
        assertNull(shape("{\"type\":\"minecraft:smelting\",\"ingredient\":\"a\"}"));
    }
}
