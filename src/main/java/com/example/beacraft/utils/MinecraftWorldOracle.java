package com.example.beacraft.utils;

import com.example.beacraft.BeaCraftConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Predicate;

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

    // the protected blocks, resolved once per world: tags only exist once the server has sent them.
    // weak: a world left behind on disconnect must not be kept alive by this
    private static java.lang.ref.WeakReference<Level> resolvedFor = new java.lang.ref.WeakReference<>(null);
    private static Set<Block> resolved = Set.of();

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
    public boolean isTall(BlockPos pos) {
        var shape = world.getBlockState(pos).getCollisionShape(world, pos);
        return !shape.isEmpty() && shape.max(Direction.Axis.Y) > 1.0;
    }

    @Override
    public boolean isOpenable(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        // an iron door needs redstone, not a hand
        return state.getBlock() instanceof DoorBlock door && door.type().canOpenByHand()
                || state.getBlock() instanceof FenceGateBlock;
    }

    @Override
    public double breakCost(BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        if (state.isAir()) {
            return 0.0;
        }
        if (protectedSet(world).contains(state.getBlock())) {
            return Double.POSITIVE_INFINITY; // someone built it to use: a path goes round it
        }
        // accounts for the tool in hand, enchantments, footing and haste
        float progressPerTick = state.getDestroyProgress(player, world, pos);
        if (progressPerTick <= 0.0f) {
            return Double.POSITIVE_INFINITY; // bedrock, barriers, or nothing to dig with
        }
        // ticks to break, expressed in walked blocks (a block is walked in ~5 ticks)
        return (1.0 / progressPerTick) / 5.0;
    }

    /** Every block the configured list protects, in this world. */
    public static synchronized Set<Block> protectedSet(Level level) {
        if (level != resolvedFor.get()) {
            ProtectedBlocks rules = new ProtectedBlocks(BeaCraftConfig.current().protectedBlocks());
            Set<Block> out = new HashSet<>();
            for (Block b : BuiltInRegistries.BLOCK) {
                BlockState s = b.defaultBlockState();
                String id = BuiltInRegistries.BLOCK.getKey(b).getPath();
                Predicate<String> tagged = tag -> s.is(TagKey.create(Registries.BLOCK, ResourceLocation.parse(tag)));
                if (rules.protects(id, tagged) || rules.protects(Hands.id(s), tagged)) {
                    out.add(b);
                }
            }
            resolved = Set.copyOf(out);
            resolvedFor = new java.lang.ref.WeakReference<>(level);
        }
        return resolved;
    }

    /** Forget the world the set was resolved for: the agent left, the next world resolves its own. */
    public static synchronized void forget() {
        resolvedFor = new java.lang.ref.WeakReference<>(null);
        resolved = Set.of();
    }
}
