package com.example.beacraft.utils;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BudgetsTest {

    @Test
    @DisplayName("each long action has its own budget, the rest the default")
    void table() {
        assertEquals(90, Budgets.seconds("move_to"));
        assertEquals(180, Budgets.seconds("find_block"));
        assertEquals(60, Budgets.seconds("mine_block"));
        assertEquals(600, Budgets.seconds("build"));
        assertEquals(30, Budgets.seconds("craft_item"));
        assertEquals(150, Budgets.seconds("smelt_item"));
        assertEquals(Budgets.DEFAULT_SECONDS, Budgets.seconds("pillar_up"));
        assertEquals(1200, Budgets.ticks("mine_block"));
    }

    @Test
    @DisplayName("following someone has no limit: it lasts until she is told to stop")
    void followingIsOpenEnded() {
        assertEquals(0, Budgets.seconds("follow_player"));
        assertEquals(0, Budgets.ticks("follow_player"));
    }
}
