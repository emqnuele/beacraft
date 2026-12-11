package com.example.beacraft.utils;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CraftChoiceTest {

    private static final List<String> STONE = List.of("minecraft:cobblestone", "minecraft:blackstone",
            "minecraft:cobbled_deepslate");
    private static final List<String> STICK = List.of("minecraft:stick");

    // a pickaxe: three of X on top, two sticks down the middle
    private static List<List<String>> pickaxe(List<String> x) {
        return Arrays.asList(x, x, x, null, STICK, null, null, STICK, null);
    }

    @Test
    void aRecipeSheCanMakeBeatsTheBooksOddOne() {
        // the chest: the book only has bamboo_chest + lever, which she lacks; she has the planks
        int odd = CraftChoice.rank(false, true, false, true);
        int plain = CraftChoice.rank(true, false, true, false);
        assertTrue(plain < odd);
    }

    @Test
    void theBookGoesFirstWhenBothWork() {
        assertTrue(CraftChoice.rank(true, true, true, false) < CraftChoice.rank(true, false, true, false));
    }

    @Test
    void whenNothingWorksTheGamesOwnRecipeIsTheOneNamed() {
        assertTrue(CraftChoice.rank(false, false, true, false) < CraftChoice.rank(false, true, true, true));
        assertTrue(CraftChoice.rank(false, false, true, false) < CraftChoice.rank(false, false, false, true));
    }

    @Test
    void cellsThatTakeTheSameThingGetTheSameItem() {
        Map<String, Integer> have = Map.of("minecraft:cobblestone", 3, "minecraft:blackstone", 3,
                "minecraft:stick", 2);
        CraftChoice.Plan plan = CraftChoice.plans(pickaxe(STONE), have, 1, Set.of(), 1).get(0);
        assertEquals("minecraft:cobblestone", plan.cells().get(0));
        assertEquals("minecraft:cobblestone", plan.cells().get(2));
        assertEquals("minecraft:stick", plan.cells().get(4));
        assertEquals(null, plan.cells().get(3));
    }

    @Test
    void whatMadeTheWrongThingGoesLast() {
        Map<String, Integer> have = Map.of("minecraft:cobblestone", 3, "minecraft:blackstone", 3,
                "minecraft:stick", 2);
        CraftChoice.Plan plan = CraftChoice.plans(pickaxe(STONE), have, 1, Set.of("minecraft:cobblestone"), 1)
                .get(0);
        assertEquals("minecraft:blackstone", plan.cells().get(0));
    }

    @Test
    void anItemAnotherKindOfCellTakesIsTheLastChoice() {
        // X takes planks or cobblestone, the handle takes sticks or planks: planks in X reads two ways
        List<String> x = List.of("minecraft:oak_planks", "minecraft:cobblestone");
        List<String> handle = List.of("minecraft:stick", "minecraft:oak_planks");
        Map<String, Integer> have = Map.of("minecraft:oak_planks", 9, "minecraft:cobblestone", 3,
                "minecraft:stick", 2);
        CraftChoice.Plan plan = CraftChoice.plans(Arrays.asList(x, x, x, null, handle, null, null, handle, null),
                have, 1, Set.of(), 1).get(0);
        assertEquals("minecraft:cobblestone", plan.cells().get(0));
        assertEquals("minecraft:stick", plan.cells().get(4));
    }

    @Test
    void aModsItemComesAfterTheGamesOwn() {
        List<String> x = List.of("somemod:mossy_rubble", "minecraft:cobblestone");
        Map<String, Integer> have = Map.of("somemod:mossy_rubble", 3, "minecraft:cobblestone", 3,
                "minecraft:stick", 2);
        assertEquals("minecraft:cobblestone", CraftChoice.plans(pickaxe(x), have, 1, Set.of(), 1).get(0)
                .cells().get(0));
    }

    @Test
    void aShortItemIsMixedCellByCell() {
        // two cobblestone and one blackstone still make one pickaxe
        Map<String, Integer> have = Map.of("minecraft:cobblestone", 2, "minecraft:blackstone", 1,
                "minecraft:stick", 2);
        CraftChoice.Plan plan = CraftChoice.plans(pickaxe(STONE), have, 1, Set.of(), 1).get(0);
        long cobble = plan.cells().stream().filter("minecraft:cobblestone"::equals).count();
        assertEquals(2, cobble);
        assertEquals(1, plan.cells().stream().filter("minecraft:blackstone"::equals).count());
    }

    @Test
    void fewerCraftsWhenTheGridCannotHoldThemAll() {
        Map<String, Integer> have = Map.of("minecraft:cobblestone", 6, "minecraft:stick", 2);
        CraftChoice.Plan plan = CraftChoice.plans(pickaxe(STONE), have, 4, Set.of(), 1).get(0);
        assertEquals(1, plan.times());
    }

    @Test
    void nothingHeldForACellIsNoPlan() {
        Map<String, Integer> have = Map.of("minecraft:stick", 2);
        assertTrue(CraftChoice.plans(pickaxe(STONE), have, 1, Set.of(), 1).isEmpty());
    }

    @Test
    void onlyCellsWithAnotherChoiceAreToBlame() {
        Map<String, Integer> have = Map.of("minecraft:cobblestone", 3, "minecraft:blackstone", 3,
                "minecraft:stick", 2);
        CraftChoice.Plan plan = CraftChoice.plans(pickaxe(STONE), have, 1, Set.of(), 1).get(0);
        assertEquals(Set.of("minecraft:cobblestone"), CraftChoice.ambiguous(pickaxe(STONE), plan, have));
        Map<String, Integer> onlyCobble = Map.of("minecraft:cobblestone", 3, "minecraft:stick", 2);
        CraftChoice.Plan only = CraftChoice.plans(pickaxe(STONE), onlyCobble, 1, Set.of(), 1).get(0);
        assertTrue(CraftChoice.ambiguous(pickaxe(STONE), only, onlyCobble).isEmpty());
    }

    @Test
    void severalPlansComeBestFirst() {
        Map<String, Integer> have = Map.of("minecraft:cobblestone", 3, "minecraft:blackstone", 3,
                "minecraft:stick", 2);
        List<CraftChoice.Plan> plans = CraftChoice.plans(pickaxe(STONE), have, 1, Set.of(), 16);
        assertEquals(2, plans.size());
        assertEquals("minecraft:cobblestone", plans.get(0).cells().get(0));
        assertEquals("minecraft:blackstone", plans.get(1).cells().get(0));
    }
}
