package com.example.beacraft.utils;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class HandRecipeTest {

    // "" stands for an empty cell, the way the game hands a shaped recipe's holes over
    private static HandRecipe.Shape<String> shape(String kind, int width, int height, String... cells) {
        return HandRecipe.Shape.of(kind, width, height, Arrays.asList(cells), String::isEmpty);
    }

    private static String grid(HandRecipe.Shape<String> s) {
        StringBuilder out = new StringBuilder();
        for (String cell : s.cells()) {
            out.append(cell == null ? "-" : cell).append(' ');
        }
        return out.toString();
    }

    @Test
    void aShapedRecipeKeepsItsHoles() {
        HandRecipe.Shape<String> s = shape("shaped", 3, 3, "#planks", "#planks", "#planks", "", "stick", "", "",
                "stick", "");
        assertEquals(3, s.width());
        assertEquals(3, s.height());
        assertEquals("#planks #planks #planks - stick - - stick - ", grid(s));
    }

    @Test
    void aShapedRecipeWhoseCellsDoNotMatchItsSizeIsNotARecipe() {
        assertNull(shape("shaped", 2, 2, "a", "a", "a"));
    }

    @Test
    void planksAreOneCellAndFitAPocketGrid() {
        HandRecipe.Shape<String> s = shape("shapeless", 0, 0, "#oak_logs");
        assertEquals(1, s.width());
        assertEquals(1, s.height());
    }

    @Test
    void shapelessIngredientsFillTheSmallestSquare() {
        HandRecipe.Shape<String> three = shape("shapeless", 0, 0, "a", "b", "c");
        assertEquals(2, three.width());
        assertEquals(2, three.height());
        assertEquals("a b c - ", grid(three));
        HandRecipe.Shape<String> five = shape("shapeless", 0, 0, "a", "b", "c", "d", "e");
        assertEquals(3, five.width());
        assertEquals(2, five.height());
        assertEquals(1, HandRecipe.shapelessWidth(1));
        assertEquals(2, HandRecipe.shapelessWidth(4));
        assertEquals(3, HandRecipe.shapelessWidth(9));
    }

    @Test
    void whatIsNotMadeInAGridIsNotARecipe() {
        assertNull(shape("", 0, 0, "a"));
        assertNull(shape("shapeless", 0, 0, new String[0]));
    }

    @Test
    void cellsKeepTheirOrderAsAList() {
        List<String> cells = shape("shaped", 2, 1, "a", "").cells();
        assertEquals("a", cells.get(0));
        assertNull(cells.get(1));
    }
}
