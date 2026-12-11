package com.example.beacraft.utils;

import com.example.beacraft.BeaCraftConfig;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeavesBlock;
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

    // what digging through a block near someone's door, bed or chest costs, in walked blocks:
    // not forbidden (she must never be walled in), but a long way round comes first
    static final double NEAR_HOME_COST = 40.0;

    private final Homes homes;

    public MinecraftWorldOracle(Minecraft client) {
        this.world = client.level;
        this.player = client.player;
        this.homes = client.level != null ? new Homes(builds(client)) : null;
    }

    /** The world as {@link Builds} asks it, over this level and what she set down in it herself. */
    public static Builds.World builds(Minecraft client) {
        Level level = client.level;
        Footprints mine = footprints(client);
        Set<Block> markers = markerSet(level);
        return new Builds.World() {
            @Override
            public String id(BlockPos pos) {
                return Hands.id(level.getBlockState(pos));
            }

            @Override
            public boolean marker(BlockPos pos) {
                return markers.contains(level.getBlockState(pos).getBlock());
            }

            @Override
            public boolean hers(BlockPos pos) {
                return mine.hers(pos);
            }

            @Override
            public boolean grownLeaves(BlockPos pos) {
                BlockState s = level.getBlockState(pos);
                if (s.is(BlockTags.LEAVES)) {
                    return !s.hasProperty(LeavesBlock.PERSISTENT) || !s.getValue(LeavesBlock.PERSISTENT);
                }
                // a nether fungus grows wart blocks and shroomlights where a tree grows leaves
                return s.is(BlockTags.WART_BLOCKS) || s.is(Blocks.SHROOMLIGHT);
            }
        };
    }

    /** What she learned of the ground of the world she is in. */
    public static Footprints footprints(Minecraft client) {
        return Footprints.of(com.example.beacraft.GameStateGatherer.worldKey(client));
    }

    /**
     * Which blocks lie near someone's door, bed or chest, worked out per 8x8x8 cell the first
     * time a path asks: a path asks about thousands of blocks, and a cell is scanned once.
     */
    static final class Homes {
        private static final int CELL = 8;
        private final Builds.World world;
        private final java.util.Map<Long, java.util.List<BlockPos>> cells = new java.util.HashMap<>();

        Homes(Builds.World world) {
            this.world = world;
        }

        boolean nearHome(BlockPos pos) {
            long key = BlockPos.asLong(pos.getX() >> 3, pos.getY() >> 3, pos.getZ() >> 3);
            java.util.List<BlockPos> markers = cells.computeIfAbsent(key, k -> {
                BlockPos lo = new BlockPos(pos.getX() & ~(CELL - 1), pos.getY() & ~(CELL - 1), pos.getZ() & ~(CELL - 1));
                return Builds.markersAround(java.util.List.of(lo, lo.offset(CELL - 1, CELL - 1, CELL - 1)), world);
            });
            return !markers.isEmpty() && Builds.near(pos, markers) != null;
        }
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
        if (homes != null && homes.nearHome(pos)) {
            return NEAR_HOME_COST; // a wall of someone's house: a long walk round is better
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

    // what people set down to live with, resolved once per world like the protected set
    private static java.lang.ref.WeakReference<Level> markersFor = new java.lang.ref.WeakReference<>(null);
    private static Set<Block> markers = Set.of();

    /** Every block {@link Builds#MARKERS} names, in this world. */
    public static synchronized Set<Block> markerSet(Level level) {
        if (level != markersFor.get()) {
            ProtectedBlocks rules = new ProtectedBlocks(Builds.MARKERS);
            Set<Block> out = new HashSet<>();
            for (Block b : BuiltInRegistries.BLOCK) {
                BlockState s = b.defaultBlockState();
                String id = BuiltInRegistries.BLOCK.getKey(b).getPath();
                Predicate<String> tagged = tag -> s.is(TagKey.create(Registries.BLOCK, ResourceLocation.parse(tag)));
                if (rules.protects(id, tagged) || rules.protects(Hands.id(s), tagged)) {
                    out.add(b);
                }
            }
            markers = Set.copyOf(out);
            markersFor = new java.lang.ref.WeakReference<>(level);
        }
        return markers;
    }

    /** Forget the world the set was resolved for: the agent left, the next world resolves its own. */
    public static synchronized void forget() {
        resolvedFor = new java.lang.ref.WeakReference<>(null);
        resolved = Set.of();
        markersFor = new java.lang.ref.WeakReference<>(null);
        markers = Set.of();
    }
}
