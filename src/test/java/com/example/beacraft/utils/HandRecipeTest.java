package com.example.beacraft.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HandRecipeTest {

    @Test
    void shapelessIngredientsFillTheSmallestSquare() {
        assertEquals(1, HandRecipe.shapelessWidth(1));
        assertEquals(2, HandRecipe.shapelessWidth(2));
        assertEquals(2, HandRecipe.shapelessWidth(4));
        assertEquals(3, HandRecipe.shapelessWidth(5));
        assertEquals(3, HandRecipe.shapelessWidth(9));
    }
}
