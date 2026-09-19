package com.example.beacraft.utils;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;

/** The live game, seen through the narrow hole the pathfinder looks through. */
public final class MinecraftWorldOracle implements WorldOracle {

    /** Carpets and snow layers are stepped over, not climbed. */
    private static final double STEPPABLE_HEIGHT = 0.625;

    private final World world;
    private final PlayerEntity player;

    public MinecraftWorldOracle(MinecraftClient client) {
        this.world = client.world;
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
        return shape.isEmpty() || shape.getMax(Direction.Axis.Y) <= STEPPABLE_HEIGHT;
    }

    @Override
    public boolean isWater(BlockPos pos) {
        return world.getBlockState(pos).getFluidState().isIn(FluidTags.WATER);
    }

    @Override
    public boolean isHazard(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (state.getFluidState().isIn(FluidTags.LAVA)) {
            return true;
        }
        if (state.isIn(BlockTags.FIRE)) {
            return true;
        }
        return state.isOf(Blocks.MAGMA_BLOCK)
                || state.isOf(Blocks.CACTUS)
                || state.isOf(Blocks.POWDER_SNOW)
                || state.isOf(Blocks.SWEET_BERRY_BUSH)
                || state.isOf(Blocks.WITHER_ROSE)
                || state.isOf(Blocks.CAMPFIRE)
                || state.isOf(Blocks.SOUL_CAMPFIRE);
    }

    @Override
    public double breakCost(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (state.isAir()) {
            return 0.0;
        }
        // accounts for the tool in hand, enchantments, footing and haste
        float progressPerTick = state.calcBlockBreakingDelta(player, world, pos);
        if (progressPerTick <= 0.0f) {
            return Double.POSITIVE_INFINITY; // bedrock, barriers, or nothing to dig with
        }
        // ticks to break, expressed in walked blocks (a block is walked in ~5 ticks)
        return (1.0 / progressPerTick) / 5.0;
    }
}
