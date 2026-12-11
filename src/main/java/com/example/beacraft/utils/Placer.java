package com.example.beacraft.utils;

import com.example.beacraft.BeaCraftConfig;
import com.example.beacraft.skills.MineSkill;
import com.example.beacraft.skills.MoveSkill;
import com.example.beacraft.skills.Skill;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Puts one block where it was asked for, the way a player would: walk into
 * reach, hold the block, look, click a face of something solid, check it is
 * there.
 *
 * <p>Which face to click and where to look is not guessed from a table: before
 * clicking, every face and look she could use is put to vanilla's own
 * {@code getPlacementState}, and the click is the one that makes the state
 * asked for (a door facing south, a log on its side, a torch on the wall). The
 * old placer clicked the top of the target cell itself, so a block that was in
 * the way pushed the new one up a cell, and it said "done" either way.
 */
public class Placer implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-placer");

    // the order a player reaches for: the floor first, then the walls, the ceiling last
    private static final Direction[] SUPPORT_ORDER = {
            Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP };
    private static final Direction[] HORIZONTAL = {
            Direction.SOUTH, Direction.WEST, Direction.NORTH, Direction.EAST };
    // ticks for the new rotation and the crouch to reach the server before the click does
    private static final int AIM_TICKS = 2;
    // the longest a turn towards the face may take before she clicks anyway
    private static final int MAX_TURN_TICKS = 30;
    // ticks before the first look at the result: the block is predicted at once, answered later
    private static final int VERIFY_TICKS = 6;
    // ticks the server gets to answer the click before the block counts as not placed
    private static final int ANSWER_TICKS = 40;
    // tries at getting the block into the hand before giving up on it
    private static final int MAX_SELECTS = 3;
    private static final int MAX_WALKS = 3;
    private static final int MAX_CLICKS = 2;
    /** The item makes some other block than its own: a mod's doing, and no other spot changes it. */
    static final String DIFFERENT_BLOCK = "FAILURE_DIFFERENT_BLOCK";

    /** How a caller wants the job done. */
    public static final class Options {
        /** Break whatever holds the cell first. */
        public boolean replace = false;
        /** Cells she must not stand in: a build keeps her out of what it has yet to fill. */
        public Predicate<BlockPos> keepOut = p -> false;
        /** Cells she stands in only when nowhere else will do: inside a build she gets walled in. */
        public Predicate<BlockPos> avoid = p -> false;
        /** Cells that must stay free besides the target (a door's top, a bed's head). */
        public List<BlockPos> alsoFree = List.of();
        /** Never walk: she is on top of a pillar, and a step is a fall. */
        public boolean stayPut = false;
    }

    private enum State { CHECK, CLEARING, WALKING, SELECT, AIM, TURN, PLACE, VERIFY, FINISHED }

    /** One way to click: which face of which block, looking where, and what vanilla says it makes. */
    private record Click(BlockPos support, Direction face, Vec3 hit, float yaw, float pitch, BlockState makes,
            boolean exact, boolean natural, int order) {
    }

    private final BlockPos pos;
    private final BlockSpec spec;
    private final Options options;

    private State state = State.CHECK;
    private String result = "SUCCESS";
    private String message = "";
    private final List<String> log = new ArrayList<>();
    private int timer;
    private int turnTicks;

    private Block block;
    private int slot = -1;
    // the mod's block the item would have made instead of the one asked for
    private BlockState makesInstead;
    private Click chosen;
    private final Set<Direction> refusedFaces = new HashSet<>();
    private boolean refused;
    private int walks;
    private int clicks;
    private int selects;
    private int waited;
    private boolean cleared;
    private boolean exact = true;
    private MoveSkill move;
    private MineSkill miner;
    private final Set<BlockPos> triedSpots = new HashSet<>();

    public Placer(BlockPos pos, BlockSpec spec, Options options) {
        this.pos = pos;
        this.spec = spec;
        this.options = options;
    }

    public BlockPos pos() {
        return pos;
    }

    /** Placed with every property asked for (false when, say, a door went in facing the wrong way). */
    /** The server took the block back: the land is protected, not the spot badly chosen. */
    public boolean refusedByServer() {
        return refused;
    }

    public boolean exact() {
        return exact;
    }

    @Override
    public void start(JsonObject params, Minecraft client) {
        state = State.CHECK;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED) {
            return;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            fail("FAILURE_NO_WORLD", "there is no world to place in.");
            return;
        }
        if (timer > 0) {
            timer--;
            return;
        }
        switch (state) {
            case CHECK -> check(client);
            case CLEARING -> clearing(client);
            case WALKING -> walking(client);
            case SELECT -> select(client);
            case AIM -> aim(client);
            case TURN -> turn(client);
            case PLACE -> place(client);
            case VERIFY -> verify(client);
            default -> { }
        }
    }

    // --- deciding ---------------------------------------------------------------

    private void check(Minecraft client) {
        Hands.closeContainer(client);
        BlockState there = client.level.getBlockState(pos);
        if (block == null && !resolve(client)) {
            return;
        }
        if (isWanted(there)) {
            if (matches(there, spec.props())) {
                finish("SUCCESS", spec.name() + " was already at " + Fmt.pos(pos) + ".");
                return;
            }
            if (!options.replace) {
                exact = false;
                finish("SUCCESS", Hands.id(there) + " is already at " + Fmt.pos(pos) + ", but " + differences(there)
                        + "; pass replace to set it again.");
                return;
            }
        }
        if (!there.canBeReplaced()) {
            if (!options.replace || cleared) {
                fail("FAILURE_OCCUPIED", Hands.id(there) + " is in the way at " + Fmt.pos(pos)
                        + (cleared ? " and would not break." : "; mine it first, or ask to replace it."));
                return;
            }
            startClearing(client);
            return;
        }
        for (BlockPos free : options.alsoFree) {
            if (!client.level.getBlockState(free).canBeReplaced()) {
                fail("FAILURE_OCCUPIED", spec.name() + " needs " + Fmt.pos(free) + " free too, and "
                        + Hands.id(client.level.getBlockState(free)) + " is there.");
                return;
            }
        }

        slot = findItem(client.player.getInventory());
        if (slot < 0) {
            fail("FAILURE_NO_ITEM", "you have no " + spec.name() + ".");
            return;
        }
        if (bodyInTheWay(client)) {
            if (options.stayPut) {
                fail("FAILURE_BODY_IN_THE_WAY", "she is standing where " + spec.name() + " would go at " + Fmt.pos(pos) + ".");
                return;
            }
            stepAside(client);
            return;
        }

        List<Click> anywhere = clicks(client);
        if (anywhere.isEmpty()) {
            if (!refusedFaces.isEmpty()) {
                // it went in from here and the server took it back: support was never the problem
                refused = true;
                MinecraftWorldOracle.footprints(client).refusedAt(pos);
                fail("FAILURE_NOT_PLACED", "the server refused " + spec.name() + " at " + Fmt.pos(pos)
                        + " from every side she could click (protected ground, or someone's claim).");
                return;
            }
            if (makesInstead != null) {
                fail(DIFFERENT_BLOCK, "here " + spec.name() + " turns into "
                        + BuiltInRegistries.BLOCK.getKey(makesInstead.getBlock()) + ", a mod's block she does not know. "
                        + "It is not the spot: moving or clearing room will not help.");
                return;
            }
            Entity body = somebodyInTheWay(client);
            if (body != null) {
                fail("FAILURE_BODY_IN_THE_WAY", body.getName().getString() + " is standing where " + spec.name()
                        + " would go at " + Fmt.pos(pos) + "; wait for them to move, or use another spot.");
                return;
            }
            fail("FAILURE_NO_SUPPORT", nothingToPlaceOn(client));
            return;
        }
        List<Click> fromHere = new ArrayList<>();
        for (Click c : anywhere) {
            if (client.player.isWithinBlockInteractionRange(c.support(), 0.0)) {
                fromHere.add(c);
            }
        }
        if (fromHere.isEmpty()) {
            if (options.stayPut) {
                fail("FAILURE_OUT_OF_REACH", Fmt.pos(pos) + " is out of reach from where she stands.");
                return;
            }
            walkIntoReach(client, anywhere);
            return;
        }
        state = State.SELECT;
    }

    /** Which block this is, and that the state asked for is one it can have. */
    private boolean resolve(Minecraft client) {
        Identifier id = Identifier.tryParse(spec.name());
        if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) {
            block = BuiltInRegistries.BLOCK.getValue(id);
        } else if (Blueprint.WOODEN.contains(spec.name()) || spec.name().equals("bed")) {
            // a generic name from a template: whatever wood (or colour) she carries decides
            Inventory inv = client.player.getInventory();
            for (int i = 0; i < Hands.SLOTS; i++) {
                ItemStack s = inv.getItem(i);
                if (s.getItem() instanceof BlockItem bi && Blueprint.itemMatches(spec.name(), Hands.id(s))) {
                    block = bi.getBlock();
                    break;
                }
            }
            if (block == null) {
                fail("FAILURE_NO_ITEM", "you have no " + spec.name() + " of any kind.");
                return false;
            }
        } else {
            fail("FAILURE_INVALID_ARGS", "'" + spec.name() + "' is not a block.");
            return false;
        }
        if (block.asItem() == net.minecraft.world.item.Items.AIR) {
            fail("FAILURE_INVALID_ARGS", spec.name() + " cannot be placed by hand.");
            return false;
        }
        for (Map.Entry<String, String> e : spec.props().entrySet()) {
            Property<?> property = block.getStateDefinition().getProperty(e.getKey());
            if (property == null) {
                fail("FAILURE_INVALID_ARGS", Hands.id(block.defaultBlockState()) + " has no '" + e.getKey() + "'.");
                return false;
            }
            if (property.getValue(e.getValue()).isEmpty()) {
                fail("FAILURE_INVALID_ARGS", e.getKey() + " of " + Hands.id(block.defaultBlockState())
                        + " is one of " + valuesOf(property) + ", not '" + e.getValue() + "'.");
                return false;
            }
        }
        return true;
    }

    private int findItem(Inventory inv) {
        // hotbar first, so nothing is shuffled when it does not need to be
        for (int i = 0; i < Hands.SLOTS; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && s.getItem() == block.asItem()) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Every click that puts the block in, best first: the ones that make
     * exactly the state asked for, then looking straight at the face before
     * looking along a compass direction (what a door or a staircase facing a
     * given way needs), then the floor before the walls before the ceiling.
     */
    private List<Click> clicks(Minecraft client) {
        List<Click> out = new ArrayList<>();
        makesInstead = null;
        ItemStack stack = client.player.getInventory().getItem(slot);
        if (!(stack.getItem() instanceof BlockItem item)) {
            return out;
        }
        float yaw0 = client.player.getYRot();
        float pitch0 = client.player.getXRot();
        try {
            int order = 0;
            for (Direction d : SUPPORT_ORDER) {
                BlockPos support = pos.relative(d);
                Direction face = d.getOpposite();
                BlockState s = client.level.getBlockState(support);
                if (s.canBeReplaced() || s.getCollisionShape(client.level, support).isEmpty()
                        || refusedFaces.contains(face)) {
                    order++;
                    continue;
                }
                for (double dy : face.getAxis() == Direction.Axis.Y ? new double[] { 0.0 }
                        : new double[] { 0.0, -0.25, 0.25 }) {
                    Vec3 hit = Vec3.atCenterOf(support).add(face.getStepX() * 0.5, face.getStepY() * 0.5 + dy,
                            face.getStepZ() * 0.5);
                    tryHit(client, item, stack, support, face, hit, order, out);
                }
                order++;
            }
            if (out.isEmpty() && BeaCraftConfig.current().allowAirPlace()) {
                tryHit(client, item, stack, pos, Direction.UP, Vec3.atCenterOf(pos), order, out);
            }
        } finally {
            client.player.setYRot(yaw0);
            client.player.setXRot(pitch0);
        }
        out.sort(Comparator.comparing((Click c) -> !c.exact()).thenComparing(c -> !c.natural())
                .thenComparingInt(Click::order));
        return out;
    }

    // one hit point, looked at straight and from the four compass points
    private void tryHit(Minecraft client, BlockItem item, ItemStack stack, BlockPos support, Direction face, Vec3 hit,
            int order, List<Click> out) {
        Vec3 eyes = client.player.getEyePosition();
        double dx = hit.x - eyes.x;
        double dy = hit.y - eyes.y;
        double dz = hit.z - eyes.z;
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        simulate(client, item, stack, support, face, hit, yaw, pitch, true, order, out);
        for (Direction h : HORIZONTAL) {
            simulate(client, item, stack, support, face, hit, h.toYRot(), pitch, false, order, out);
        }
    }

    private void simulate(Minecraft client, BlockItem item, ItemStack stack, BlockPos support, Direction face,
            Vec3 hit, float yaw, float pitch, boolean natural, int order, List<Click> out) {
        client.player.setYRot(yaw);
        client.player.setXRot(pitch);
        BlockPlaceContext ctx = new BlockPlaceContext(client.player, InteractionHand.MAIN_HAND, stack,
                new BlockHitResult(hit, face, support, false));
        if (!ctx.canPlace()) {
            return;
        }
        BlockPlaceContext placed = item.updatePlacementContext(ctx);
        if (placed == null || !placed.getClickedPos().equals(pos)) {
            return;
        }
        BlockState makes = item.getPlacementState(placed);
        if (makes == null || !isWanted(makes)) {
            if (makes != null && StandIns.isModded(makes.getBlock())) {
                makesInstead = makes;
            }
            return;
        }
        out.add(new Click(support, face, hit, yaw, pitch, makes, matches(makes, spec.props()), natural, order));
    }

    private boolean isWanted(BlockState s) {
        return s.getBlock() == block || Blueprint.satisfied(spec.name(), Hands.id(s));
    }

    private static boolean matches(BlockState s, Map<String, String> props) {
        for (Map.Entry<String, String> e : props.entrySet()) {
            Property<?> property = s.getBlock().getStateDefinition().getProperty(e.getKey());
            if (property == null || !e.getValue().equals(valueName(s, property))) {
                return false;
            }
        }
        return true;
    }

    private static <T extends Comparable<T>> String valueName(BlockState s, Property<T> property) {
        return property.getName(s.getValue(property));
    }

    private String differences(BlockState s) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : spec.props().entrySet()) {
            Property<?> property = s.getBlock().getStateDefinition().getProperty(e.getKey());
            String now = property == null ? "none" : valueName(s, property);
            if (!e.getValue().equals(now)) {
                out.add(e.getKey() + " is " + now + ", not " + e.getValue());
            }
        }
        return String.join(" and ", out);
    }

    private static String valuesOf(Property<?> property) {
        List<String> names = new ArrayList<>();
        for (Object v : property.getPossibleValues()) {
            names.add(nameOf(property, v));
        }
        return String.join(", ", names);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Comparable<T>> String nameOf(Property<T> property, Object value) {
        return property.getName((T) value);
    }

    private String nothingToPlaceOn(Minecraft client) {
        for (Direction d : SUPPORT_ORDER) {
            BlockState s = client.level.getBlockState(pos.relative(d));
            if (!s.canBeReplaced() && !s.getCollisionShape(client.level, pos.relative(d)).isEmpty()) {
                // there is something to click, vanilla just will not put this block there
                return spec + " cannot go at " + Fmt.pos(pos) + ": nothing around it holds it the way it needs"
                        + (spec.props().isEmpty() ? "." : " (" + spec.props() + ").");
            }
        }
        return "nothing to place against at " + Fmt.pos(pos) + "; build up from a solid block.";
    }

    // a villager or an animal in the cell: the game refuses the block without saying why
    private Entity somebodyInTheWay(Minecraft client) {
        if (block.defaultBlockState().getCollisionShape(client.level, pos).isEmpty()) {
            return null;
        }
        List<Entity> there = client.level.getEntities(client.player, new AABB(pos),
                e -> e.blocksBuilding && !e.isRemoved());
        return there.isEmpty() ? null : there.get(0);
    }

    private boolean bodyInTheWay(Minecraft client) {
        if (block.defaultBlockState().getCollisionShape(client.level, pos).isEmpty()) {
            return false; // a torch or a carpet goes in where she stands
        }
        AABB body = client.player.getBoundingBox();
        if (body.intersects(new AABB(pos))) {
            return true;
        }
        for (BlockPos free : options.alsoFree) {
            if (body.intersects(new AABB(free))) {
                return true;
            }
        }
        return false;
    }

    // --- getting there ----------------------------------------------------------

    private void startClearing(Minecraft client) {
        cleared = true;
        miner = new MineSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", pos.getX());
        p.addProperty("y", pos.getY());
        p.addProperty("z", pos.getZ());
        p.addProperty("vein", false);
        p.addProperty("pickup", false);
        miner.start(p, client);
        log.add("breaking " + Hands.id(client.level.getBlockState(pos)) + " at " + Fmt.pos(pos) + " to make room");
        state = State.CLEARING;
    }

    private void clearing(Minecraft client) {
        miner.tick(client);
        if (!miner.isFinished()) {
            return;
        }
        if (!"SUCCESS".equals(miner.getResult())) {
            log.add("could not clear it: " + miner.message());
        }
        miner = null;
        state = State.CHECK;
    }

    private void walkIntoReach(Minecraft client, List<Click> anywhere) {
        if (walks >= MAX_WALKS) {
            double d = Math.sqrt(client.player.distanceToSqr(Vec3.atCenterOf(pos)));
            fail("FAILURE_OUT_OF_REACH", Fmt.pos(pos) + " is " + Fmt.num(d) + " blocks away and there is no way closer.");
            return;
        }
        WorldOracle world = new MinecraftWorldOracle(client);
        BlockPos from = client.player.blockPosition();
        Direction side = lookSide(anywhere);
        for (Click c : anywhere) {
            List<BlockPos> spots = new ArrayList<>(StandingSpots.within(c.support(), world, StandingSpots.BOX_REACH, from));
            spots.removeIf(s -> triedSpots.contains(s) || blocks(s) || options.keepOut.test(s)
                    || options.keepOut.test(s.above()));
            Comparator<BlockPos> better = Comparator.comparing(this::avoided);
            if (side != null) {
                // stand on the side she will be looking from: a door placed facing south is placed looking south
                better = better.thenComparing(s -> !onSide(s, side));
            }
            spots.sort(better);
            if (!spots.isEmpty()) {
                walkTo(client, spots.get(0), "to reach " + Fmt.pos(pos));
                return;
            }
        }
        double d = Math.sqrt(client.player.distanceToSqr(Vec3.atCenterOf(pos)));
        fail("FAILURE_OUT_OF_REACH", Fmt.pos(pos) + " is " + Fmt.num(d)
                + " blocks away, and there is nowhere to stand within reach of it.");
    }

    // the one compass direction every exact click needs, if there is one
    private static Direction lookSide(List<Click> anywhere) {
        Direction side = null;
        for (Click c : anywhere) {
            if (!c.exact()) {
                break;
            }
            if (c.natural()) {
                return null;
            }
            Direction d = Direction.fromYRot(c.yaw());
            if (side != null && side != d) {
                return null;
            }
            side = d;
        }
        return side;
    }

    private boolean onSide(BlockPos spot, Direction look) {
        int dx = pos.getX() - spot.getX();
        int dz = pos.getZ() - spot.getZ();
        return dx * look.getStepX() + dz * look.getStepZ() > 0;
    }

    private boolean avoided(BlockPos feet) {
        return options.avoid.test(feet) || options.avoid.test(feet.above());
    }

    // standing here would put her body in a cell the block needs
    private boolean blocks(BlockPos feet) {
        for (BlockPos body : new BlockPos[] { feet, feet.above() }) {
            if (body.equals(pos) || options.alsoFree.contains(body)) {
                return true;
            }
        }
        return false;
    }

    private void stepAside(Minecraft client) {
        if (walks >= MAX_WALKS) {
            fail("FAILURE_BODY_IN_THE_WAY", "you are standing where " + spec.name() + " would go at "
                    + Fmt.pos(pos) + ", and there is nowhere to step aside to.");
            return;
        }
        WorldOracle world = new MinecraftWorldOracle(client);
        List<BlockPos> spots = new ArrayList<>(StandingSpots.within(pos, world, StandingSpots.BOX_REACH,
                client.player.blockPosition()));
        spots.removeIf(s -> triedSpots.contains(s) || blocks(s) || options.keepOut.test(s)
                || options.keepOut.test(s.above()));
        spots.sort(Comparator.comparing(this::avoided));
        if (!spots.isEmpty()) {
            walkTo(client, spots.get(0), "out of the way of " + Fmt.pos(pos));
            return;
        }
        fail("FAILURE_BODY_IN_THE_WAY", "you are standing where " + spec.name() + " would go at " + Fmt.pos(pos)
                + "; step aside first.");
    }

    private void walkTo(Minecraft client, BlockPos spot, String why) {
        walks++;
        triedSpots.add(spot);
        move = new MoveSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", spot.getX());
        p.addProperty("y", spot.getY());
        p.addProperty("z", spot.getZ());
        p.addProperty("allowPillaring", false);
        p.addProperty("allowBridging", false);
        p.addProperty("allowMining", false);
        move.start(p, client);
        log.add("walking to " + Fmt.pos(spot) + " " + why);
        state = State.WALKING;
    }

    private void walking(Minecraft client) {
        move.tick(client);
        if (!move.isFinished()) {
            return;
        }
        move = null;
        state = State.CHECK;
    }

    // --- placing ----------------------------------------------------------------

    private void select(Minecraft client) {
        slot = findItem(client.player.getInventory());
        if (slot < 0) {
            fail("FAILURE_NO_ITEM", "you have no " + spec.name() + ".");
            return;
        }
        if (++selects > MAX_SELECTS) {
            // the swap into the hand never lands (a full hotbar the server disagrees with, a lagging inventory)
            fail("FAILURE_NO_ITEM", "could not get " + spec.name() + " into her hand after " + MAX_SELECTS + " tries.");
            return;
        }
        if (Hands.hold(client, slot)) {
            timer = 2;
        }
        state = State.AIM;
    }

    private void aim(Minecraft client) {
        slot = client.player.getInventory().getSelectedSlot();
        if (client.player.getInventory().getItem(slot).getItem() != block.asItem()) {
            state = State.CHECK; // the swap did not land: start over
            return;
        }
        chosen = null;
        for (Click c : clicks(client)) {
            if (client.player.isWithinBlockInteractionRange(c.support(), 0.0)) {
                chosen = c;
                break;
            }
        }
        if (chosen == null) {
            state = State.CHECK;
            return;
        }
        turnTicks = 0;
        state = State.TURN;
        turn(client);
    }

    /** The head turns to the face first, the way a hand moves a mouse; the last tenths of a degree are exact. */
    private void turn(Minecraft client) {
        if (!Gaze.turn(client, chosen.yaw(), chosen.pitch()) && ++turnTicks < MAX_TURN_TICKS) {
            return;
        }
        Gaze.steady(client);
        client.player.setYRot(chosen.yaw());
        client.player.setXRot(chosen.pitch());
        // crouched, a click on a chest or a table places against it instead of opening it; against stone it is a bob
        client.options.keyShift.setDown(Clickable.reacts(client.level.getBlockState(chosen.support()).getBlock()));
        timer = AIM_TICKS;
        state = State.PLACE;
    }

    private void place(Minecraft client) {
        Gaze.steady(client);
        client.player.setYRot(chosen.yaw());
        client.player.setXRot(chosen.pitch());
        clicks++;
        InteractionResult r = client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND,
                new BlockHitResult(chosen.hit(), chosen.face(), chosen.support(), false));
        client.player.swing(InteractionHand.MAIN_HAND);
        LOGGER.debug("clicked " + chosen.face() + " of " + chosen.support() + " for " + pos
                + (client.options.keyShift.isDown() ? " crouched" : "") + ": " + r);
        timer = VERIFY_TICKS;
        waited = 0;
        state = State.VERIFY;
    }

    private void verify(Minecraft client) {
        client.options.keyShift.setDown(false);
        // the client shows the block the moment it is clicked; only the server's answer says it stayed
        if (!ServerTruth.settled(client.level, pos)) {
            if (++waited < ANSWER_TICKS) {
                return;
            }
            fail("FAILURE_NOT_PLACED", "the server has not answered for " + spec.name() + " at " + Fmt.pos(pos)
                    + " after " + (ANSWER_TICKS / 20) + " s: the connection is lagging; look before building on it.");
            return;
        }
        BlockState now = client.level.getBlockState(pos);
        if (isWanted(now)) {
            exact = matches(now, spec.props());
            String how = exact || spec.props().isEmpty() ? "" : ", but " + differences(now);
            String against = chosen.support().equals(pos) ? "" : " against " + Hands.id(client.level.getBlockState(
                    chosen.support())) + " " + chosen.face().getName() + " of it";
            log.add("placed " + Hands.id(now) + " at " + Fmt.pos(pos) + against);
            mine(client, now);
            finish("SUCCESS", "placed " + Hands.id(now) + " at " + Fmt.pos(pos) + how + ".");
            return;
        }
        if (now.canBeReplaced() && clicks < MAX_CLICKS) {
            log.add("the server did not take the click on the " + chosen.face().getName() + " face; trying another");
            refusedFaces.add(chosen.face());
            state = State.CHECK;
            return;
        }
        if (now.canBeReplaced()) {
            refused = true;
            MinecraftWorldOracle.footprints(client).refusedAt(pos);
        }
        fail("FAILURE_NOT_PLACED", now.canBeReplaced()
                ? "the server did not accept " + spec.name() + " at " + Fmt.pos(pos) + "."
                : Hands.id(now) + " is at " + Fmt.pos(pos) + " instead of " + spec.name() + ".");
    }

    /** Hers now, with the other half of a door or a bed: her own table is no one's house. */
    private void mine(Minecraft client, BlockState now) {
        Footprints footprints = MinecraftWorldOracle.footprints(client);
        footprints.placed(pos);
        for (Direction d : Direction.values()) {
            if (client.level.getBlockState(pos.relative(d)).getBlock() == now.getBlock()) {
                footprints.placed(pos.relative(d));
            }
        }
    }

    // --- the answer -------------------------------------------------------------

    private void fail(String code, String why) {
        finish(code, why);
        LOGGER.info("place " + spec + " at " + pos + ": " + why);
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        release(Minecraft.getInstance());
    }

    private void release(Minecraft client) {
        if (client.options != null) {
            client.options.keyShift.setDown(false);
        }
    }

    @Override
    public void stop(Minecraft client) {
        if (move != null) {
            move.stop(client);
            move = null;
        }
        if (miner != null) {
            miner.stop(client);
            miner = null;
        }
        if (state != State.FINISHED) {
            result = "INTERRUPTED";
            message = "stopped before " + spec.name() + " was placed at " + Fmt.pos(pos) + ".";
            state = State.FINISHED;
        }
        release(client);
    }

    @Override
    public boolean holdsHead() {
        return state == State.AIM || state == State.TURN || state == State.PLACE || state == State.VERIFY;
    }

    @Override
    public boolean isFinished() {
        return state == State.FINISHED;
    }

    @Override
    public String getResult() {
        return result;
    }

    @Override
    public String message() {
        return message;
    }

    @Override
    public List<String> log() {
        return log;
    }

    @Override
    public String describeProgress() {
        return "placing " + spec.name() + " at " + Fmt.pos(pos) + " (" + state.name().toLowerCase(java.util.Locale.ROOT)
                + ")";
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        json.addProperty("x", pos.getX());
        json.addProperty("y", pos.getY());
        json.addProperty("z", pos.getZ());
        return json;
    }
}
