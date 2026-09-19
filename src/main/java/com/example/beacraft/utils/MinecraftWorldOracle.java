package com.example.beacraft.utils;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

/** The live game, seen through the narrow hole the pathfinder looks through. */
public final class MinecraftWorldOracle implements WorldOracle {

    /** Carpets and snow layers are stepped over, not climbed. */
    private static final double STEPPABLE_HEIGHT = 0.625;

    private final Level world;
    private final Player player;

    public MinecraftWorldOracle(Minecraft client) {
        this.world = client.level;
        this.player = client.player;
    }

    @Override
    public boolean isSolid(BlockPos pos) {
        return !world.getBlockState(pos).getCollisionShape(world, pos).isEmpty();
    }

    @Override
    public boolean isPassable(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        var shape = state.getCollisionShape(world, pos);
        return shape.isEmpty() || shape.max(Direction.Axis.Y) <= STEPPABLE_HEIGHT;
    }

    @Override
    public boolean isWater(BlockPos pos) {
        return world.getBlockState(pos).getFluidState().is(FluidTags.WATER);
    }

    @Override
    public boolean isHazard(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (state.getFluidState().is(FluidTags.LAVA)) {
            return true;
        }
        if (state.is(BlockTags.FIRE)) {
            return true;
        }
        return state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.WITHER_ROSE)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE);
    }

    @Override
    public double breakCost(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (state.isAir()) {
            return 0.0;
        }
        // accounts for the tool in hand, enchantments, footing and haste
        float progressPerTick = state.getDestroyProgress(player, world, pos);
        if (progressPerTick <= 0.0f) {
            return Double.POSITIVE_INFINITY; // bedrock, barriers, or nothing to dig with
        }
        // ticks to break, expressed in walked blocks (a block is walked in ~5 ticks)
        return (1.0 / progressPerTick) / 5.0;
    }
}
