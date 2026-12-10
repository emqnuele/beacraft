package com.example.beacraft.utils;

import com.example.beacraft.BeaCraftConfig;
import com.example.beacraft.skills.MineSkill;
import com.example.beacraft.skills.MoveSkill;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/**
 * A block she works at: a crafting table, a furnace, a chest.
 *
 * <p>Finds the nearest one, walks into reach and opens it the way a player
 * does, with a click on the face turned towards her. With none around and one
 * in her pocket, it sets that one down beside her first, and takes it back up
 * once the work is done (unless the owner turned that off). The skill using it
 * does its work while {@link #ready()} holds, then calls {@link #leave()}.
 */
public final class Workstation {

    /** What she is looking for, how far she looks, and what may be set down when there is none. */
    public enum Kind {
        CRAFTING_TABLE("crafting table", 16, Blocks.CRAFTING_TABLE, false, m -> m instanceof CraftingMenu),
        FURNACE("furnace", 16, Blocks.FURNACE, true, m -> m instanceof FurnaceMenu),
        STORAGE("chest or barrel", 32, null, true, m -> m instanceof ChestMenu);

        final String noun;
        final int radius;
        final Block portable;
        // found through the chunks' block entity lists instead of reading every block around her
        final boolean blockEntity;
        final Predicate<AbstractContainerMenu> menu;

        Kind(String noun, int radius, Block portable, boolean blockEntity, Predicate<AbstractContainerMenu> menu) {
            this.noun = noun;
            this.radius = radius;
            this.portable = portable;
            this.blockEntity = blockEntity;
            this.menu = menu;
        }

        boolean is(Block b) {
            return switch (this) {
                case CRAFTING_TABLE -> StandIns.is(b, Blocks.CRAFTING_TABLE);
                case FURNACE -> StandIns.is(b, Blocks.FURNACE);
                case STORAGE -> StandIns.is(b, Blocks.CHEST) || StandIns.is(b, Blocks.TRAPPED_CHEST)
                        || StandIns.is(b, Blocks.BARREL);
            };
        }

        public String noun() {
            return noun;
        }

        public int radius() {
            return radius;
        }
    }

    private enum State { FIND, PLACING, WALKING, AIMING, OPENING, OPEN, CLOSING, PICKING_UP, DONE }

    private static final int MAX_WALKS = 3;
    private static final int MAX_TARGETS = 2;
    private static final int MAX_CLICKS = 2;
    private static final int MAX_PLACES = 3;
    // ticks for the server to answer a click with the screen
    private static final int OPEN_WAIT = 20;
    // the longest a turn towards it may take before she clicks anyway
    private static final int MAX_AIM_TICKS = 30;

    private final Kind kind;
    private final BlockPos asked;
    private final boolean mayPlace;
    private final List<String> log = new ArrayList<>();

    private State state = State.FIND;
    private String code = "";
    private String why = "";
    private final List<BlockPos> candidates = new ArrayList<>();
    private BlockPos target;
    // what the target really is: a barrel is not a chest
    private String name = "";
    private BlockPos placedAt;
    private boolean pickedUp;
    private int targets;
    private int walks;
    private int clicks;
    private int places;
    private int wait;
    private int aimTicks;
    private final Set<BlockPos> triedSpots = new HashSet<>();
    private final List<BlockPos> setDown = new ArrayList<>();
    private MoveSkill move;
    private Placer placer;
    private MineSkill miner;
    private int carriedBefore;

    /**
     * @param at a block the agent named, or null for the nearest one
     * @param mayPlace set down the one she carries when there is none around
     */
    public Workstation(Kind kind, BlockPos at, boolean mayPlace) {
        this.kind = kind;
        this.asked = at;
        this.mayPlace = mayPlace && kind.portable != null;
    }

    public boolean ready() {
        return state == State.OPEN;
    }

    /** It went wrong; keep ticking until {@link #done()}, which takes back a table she set down. */
    public boolean failed() {
        return !code.isEmpty();
    }

    /** Opened, used, closed, and picked back up if she set it down. */
    public boolean done() {
        return state == State.DONE;
    }

    public String code() {
        return code;
    }

    public String why() {
        return why;
    }

    /** What it did since the last call, in order; the skill using it adds its own lines in between. */
    public List<String> drain() {
        List<String> out = new ArrayList<>(log);
        log.clear();
        return out;
    }

    public BlockPos pos() {
        return target;
    }

    /** Where she set her own one down, or null when she used one that was there. */
    public BlockPos placedAt() {
        return placedAt;
    }

    public boolean pickedUp() {
        return pickedUp;
    }

    /** "the crafting table at (2, -57, 0)" or "a crafting table she set down at … (and picked back up)". */
    public String describe() {
        if (target == null) {
            return "a " + kind.noun;
        }
        if (placedAt == null) {
            return "the " + name + " at " + Fmt.pos(target);
        }
        return "a " + kind.noun + " she set down at " + Fmt.pos(placedAt) + (pickedUp ? " and picked back up" : "");
    }

    public String progress() {
        return state.name().toLowerCase(java.util.Locale.ROOT) + " " + (target != null ? name + " at "
                + Fmt.pos(target) : "for a " + kind.noun);
    }

    public void tick(Minecraft client) {
        if (client.player == null || client.level == null || client.gameMode == null) {
            fail("FAILURE_NO_WORLD", "there is no world.");
            return;
        }
        switch (state) {
            case FIND -> find(client);
            case PLACING -> placing(client);
            case WALKING -> walking(client);
            case AIMING -> aiming(client);
            case OPENING -> opening(client);
            case CLOSING -> closing(client);
            case PICKING_UP -> pickingUp(client);
            default -> { }
        }
    }

    /** The work at the open screen is over: close it, and take back what she set down. */
    public void leave() {
        if (state == State.OPEN) {
            state = State.CLOSING;
        } else if (state != State.DONE) {
            state = State.DONE;
        }
    }

    public void stop(Minecraft client) {
        if (move != null) {
            move.stop(client);
            move = null;
        }
        if (placer != null) {
            placer.stop(client);
            placer = null;
        }
        if (miner != null) {
            miner.stop(client);
            miner = null;
        }
        Hands.closeContainer(client);
        if (state != State.DONE && placedAt != null && !pickedUp) {
            log.add("left the " + kind.noun + " at " + Fmt.pos(placedAt));
        }
        state = State.DONE;
    }

    // --- finding it ---------------------------------------------------------------

    private void find(Minecraft client) {
        Hands.closeContainer(client);
        if (asked != null) {
            if (!kind.is(client.level.getBlockState(asked).getBlock())) {
                fail("FAILURE_NOT_FOUND", "there is no " + kind.noun + " at " + Fmt.pos(asked) + ": "
                        + Hands.id(client.level.getBlockState(asked)) + " is there.");
                return;
            }
            candidates.add(asked);
        } else {
            candidates.addAll(nearby(client));
        }
        if (candidates.isEmpty()) {
            if (mayPlace && carried(client) > 0) {
                setDown.addAll(StandingSpots.setDownSpots(client.player.blockPosition(),
                        new MinecraftWorldOracle(client)));
                placeNext(client);
                return;
            }
            fail(kind == Kind.STORAGE ? "FAILURE_NO_CONTAINER" : "FAILURE_NO_" + kind.name(),
                    "there is no " + kind.noun + " within " + kind.radius + " blocks"
                            + (mayPlace ? " and you carry none" : "") + ".");
            return;
        }
        nextTarget(client);
    }

    private List<BlockPos> nearby(Minecraft client) {
        BlockPos c = client.player.blockPosition();
        Vec3 eyes = client.player.getEyePosition();
        int r = kind.radius;
        List<BlockPos> out = new ArrayList<>();
        if (kind.blockEntity) {
            // chests, barrels and furnaces keep a block entity: the chunks' lists are a few dozen entries,
            // where the cube of radius 32 was 274,625 block reads in one tick
            for (int cx = (c.getX() - r) >> 4; cx <= (c.getX() + r) >> 4; cx++) {
                for (int cz = (c.getZ() - r) >> 4; cz <= (c.getZ() + r) >> 4; cz++) {
                    for (BlockPos p : client.level.getChunk(cx, cz).getBlockEntities().keySet()) {
                        if (Math.abs(p.getX() - c.getX()) <= r && Math.abs(p.getY() - c.getY()) <= r
                                && Math.abs(p.getZ() - c.getZ()) <= r && kind.is(client.level.getBlockState(p).getBlock())) {
                            out.add(p.immutable());
                        }
                    }
                }
            }
        } else {
            BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
            for (int dx = -r; dx <= r; dx++) {
                for (int dy = -r; dy <= r; dy++) {
                    for (int dz = -r; dz <= r; dz++) {
                        p.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                        if (kind.is(client.level.getBlockState(p).getBlock())) {
                            out.add(p.immutable());
                        }
                    }
                }
            }
        }
        out.sort(Comparator.comparingDouble((BlockPos b) -> Vec3.atCenterOf(b).distanceToSqr(eyes))
                .thenComparing(BlockPos::asLong));
        return out;
    }

    private void nextTarget(Minecraft client) {
        if (candidates.isEmpty() || targets >= MAX_TARGETS) {
            fail("FAILURE_UNREACHABLE", "could not get within reach of " + (target != null ? "the " + name
                    + " at " + Fmt.pos(target) : "any " + kind.noun) + ".");
            return;
        }
        targets++;
        target = candidates.remove(0);
        name = Hands.id(client.level.getBlockState(target)).replace('_', ' ');
        walks = 0;
        approach(client);
    }

    // --- setting her own one down -------------------------------------------------

    private int carried(Minecraft client) {
        return Inventories.counts(client.player.getInventory()).getOrDefault(Hands.id(kind.portable
                .defaultBlockState()), 0);
    }

    private void placeNext(Minecraft client) {
        if (setDown.isEmpty() || places >= MAX_PLACES) {
            if (places == 0) {
                fail("FAILURE_NO_ROOM", "there is no room beside you to set the " + kind.noun + " down.");
            } else {
                fail("FAILURE_NOT_PLACED", "the " + kind.noun + " did not go down in any of the " + places
                        + " spots tried.");
            }
            return;
        }
        places++;
        BlockPos spot = setDown.remove(0);
        placer = new Placer(spot, BlockSpec.parse(Hands.id(kind.portable.defaultBlockState())), new Placer.Options());
        placer.start(new JsonObject(), client);
        state = State.PLACING;
    }

    private void placing(Minecraft client) {
        placer.tick(client);
        if (!placer.isFinished()) {
            return;
        }
        Placer p = placer;
        placer = null;
        if (!"SUCCESS".equals(p.getResult()) || !kind.is(client.level.getBlockState(p.pos()).getBlock())) {
            log.add("could not set the " + kind.noun + " down at " + Fmt.pos(p.pos()) + ": " + p.message());
            if (p.getResult().equals(Placer.DIFFERENT_BLOCK)) {
                // what the item makes does not change with the spot
                fail(p.getResult(), "the " + kind.noun + " cannot be set down: " + p.message());
                return;
            }
            placeNext(client);
            return;
        }
        placedAt = p.pos();
        log.add("set a " + kind.noun + " down at " + Fmt.pos(placedAt));
        target = placedAt;
        name = kind.noun;
        walks = 0;
        approach(client);
    }

    // --- getting to it --------------------------------------------------------------

    private void approach(Minecraft client) {
        if (client.player.isWithinBlockInteractionRange(target, 0.0)) {
            clicks = 0;
            aimTicks = 0;
            state = State.AIMING;
            return;
        }
        if (walks >= MAX_WALKS) {
            log.add("could not get within reach of the " + name + " at " + Fmt.pos(target));
            nextTarget(client);
            return;
        }
        List<BlockPos> spots = new ArrayList<>(StandingSpots.within(target, new MinecraftWorldOracle(client),
                StandingSpots.BOX_REACH, client.player.blockPosition()));
        spots.removeIf(triedSpots::contains);
        if (spots.isEmpty()) {
            log.add("nowhere to stand within reach of the " + name + " at " + Fmt.pos(target));
            nextTarget(client);
            return;
        }
        BlockPos spot = spots.get(0);
        walks++;
        triedSpots.add(spot);
        move = new MoveSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", spot.getX());
        p.addProperty("y", spot.getY());
        p.addProperty("z", spot.getZ());
        move.start(p, client);
        if (walks == 1) {
            log.add("walking to the " + name + " at " + Fmt.pos(target));
        }
        state = State.WALKING;
    }

    private void walking(Minecraft client) {
        move.tick(client);
        if (!move.isFinished()) {
            return;
        }
        move = null;
        approach(client);
    }

    // --- opening it -------------------------------------------------------------------

    /** The face turned towards her, as a player would click it. */
    private Direction faceTowards(Minecraft client) {
        Vec3 eyes = client.player.getEyePosition();
        Vec3 centre = Vec3.atCenterOf(target);
        return Direction.getApproximateNearest(eyes.x - centre.x, eyes.y - centre.y, eyes.z - centre.z);
    }

    private Vec3 hitOn(Direction face) {
        return Vec3.atCenterOf(target).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
    }

    /** The head turns to it first; a hand does not open a chest it is not looking at. */
    private void aiming(Minecraft client) {
        if (Gaze.turnTo(client, hitOn(faceTowards(client))) || ++aimTicks >= MAX_AIM_TICKS) {
            state = State.OPENING;
            click(client);
        }
    }

    private void click(Minecraft client) {
        clicks++;
        Direction face = faceTowards(client);
        Vec3 hit = hitOn(face);
        float[] look = Gaze.anglesTo(client.player.getEyePosition(), hit);
        Gaze.steady(client);
        client.player.setYRot(look[0]);
        client.player.setXRot(look[1]);
        // crouched, the click would place what she holds against it instead of opening it
        client.options.keyShift.setDown(false);
        client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, target,
                false));
        client.player.swing(InteractionHand.MAIN_HAND);
        wait = OPEN_WAIT;
    }

    private void opening(Minecraft client) {
        if (kind.menu.test(client.player.containerMenu)) {
            state = State.OPEN;
            return;
        }
        if (--wait > 0) {
            return;
        }
        if (clicks < MAX_CLICKS) {
            click(client);
            return;
        }
        AbstractContainerMenu open = client.player.containerMenu;
        if (open != client.player.inventoryMenu) {
            Hands.closeContainer(client);
            fail("FAILURE_NOT_OPENED", "the " + name + " at " + Fmt.pos(target) + " opened a screen you cannot use ("
                    + open.getClass().getSimpleName() + "), probably a mod's: clicking it again will not help.");
            return;
        }
        fail("FAILURE_NOT_OPENED", "the " + name + " at " + Fmt.pos(target) + " did not open.");
    }

    // --- leaving it ---------------------------------------------------------------------

    private void closing(Minecraft client) {
        Hands.closeContainer(client);
        if (placedAt == null || !BeaCraftConfig.current().pickUpPlacedTable()) {
            if (placedAt != null) {
                log.add("left the " + kind.noun + " at " + Fmt.pos(placedAt));
            }
            state = State.DONE;
            return;
        }
        carriedBefore = carried(client);
        miner = new MineSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", placedAt.getX());
        p.addProperty("y", placedAt.getY());
        p.addProperty("z", placedAt.getZ());
        p.addProperty("vein", false);
        p.addProperty("pickup", true);
        miner.start(p, client);
        state = State.PICKING_UP;
    }

    private void pickingUp(Minecraft client) {
        miner.tick(client);
        if (!miner.isFinished()) {
            return;
        }
        MineSkill m = miner;
        miner = null;
        pickedUp = carried(client) > carriedBefore;
        log.add(pickedUp ? "picked the " + kind.noun + " back up"
                : "left the " + kind.noun + " at " + Fmt.pos(placedAt) + ": " + m.message());
        state = State.DONE;
    }

    private void fail(String code, String why) {
        this.code = code;
        this.why = why;
        // a table she set down goes back in her pocket even when the work never happened
        state = placedAt != null && !pickedUp ? State.CLOSING : State.DONE;
    }
}
