package com.example.beacraft.utils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.CraftingTableBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.GrassBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClickableTest {

    @Test
    @DisplayName("plain blocks do nothing when clicked: no need to crouch against them")
    void plain() {
        assertFalse(Clickable.reacts(Block.class), "stone, dirt, cobblestone, planks");
        assertFalse(Clickable.reacts(GrassBlock.class));
        assertFalse(Clickable.reacts(RotatedPillarBlock.class), "logs");
        assertFalse(Clickable.reacts(StairBlock.class));
        assertFalse(Clickable.reacts(SlabBlock.class));
    }

    @Test
    @DisplayName("blocks that open, toggle or take an item react: a click on them needs a crouch to place")
    void clickable() {
        assertTrue(Clickable.reacts(CraftingTableBlock.class));
        assertTrue(Clickable.reacts(ChestBlock.class));
        assertTrue(Clickable.reacts(DoorBlock.class));
        assertTrue(Clickable.reacts(LeverBlock.class));
    }

    @Test
    @DisplayName("what a block inherits counts: a furnace reacts through its abstract parent")
    void inherited() {
        assertTrue(Clickable.reacts(FurnaceBlock.class));
    }
}
