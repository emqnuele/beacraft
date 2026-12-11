package com.example.beacraft.skills;

import com.example.beacraft.utils.Builds;
import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.Gaze;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.MinecraftWorldOracle;
import com.example.beacraft.utils.RotationUtils;
import com.example.beacraft.utils.ServerTruth;
import com.example.beacraft.utils.Sight;
import com.example.beacraft.utils.StandingSpots;
import com.example.beacraft.utils.VeinSearch;
import com.example.beacraft.utils.WorldOracle;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Breaks a block, and the rest of its tree or vein, and picks up what drops.
 *
 * <p>It breaks through the game mode, not by holding the attack key: vanilla
 * only honours a held attack key while the window has the mouse grabbed and no
 * screen is open, so a stream with the game in the background mined nothing.
 * A block counts only once the world agrees it is gone, and the answer says
 * what was mined, what was picked up and what was left, and why.
 */
public class MineSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-mine");

    // walks that end short of a spot, per block, before that block is given up
    private static final int MAX_NAV_FAILURES = 2;
    // ticks the server gets to answer for a broken block before it counts as not broken
    private static final int ANSWER_TICKS = 40;
    // a block the server keeps putting back is protected (a claim, spawn protection): stop trying
    private static final int MAX_ROLLBACKS = 3;
    // a block that has not broken in this long is not going to
    private static final int MAX_BREAK_TICKS = 400;
    private static final float AIM_SPEED = 12.0f;
    // the longest the head may take to turn to a block before the swings start anyway
    private static final int MAX_AIM_TICKS = 30;
    private static final int MAX_PILLAR = 12;
    // blocks broken to clear the line to one target: past reach (4.5) there is nothing left to clear
    private static final int MAX_CLEARED = 8;

    private enum State { PREPARE, NAVIGATING, PILLARING, BREAKING, CONFIRMING, DESCENDING, PICKUP, FINISHED }

    private State state = State.PREPARE;
    private String result = "SUCCESS";
    private String reason = "";

    private boolean pickup = true;
    private String kind = "";

    private final ArrayDeque<BlockPos> queue = new ArrayDeque<>();
    private BlockPos target;
    // the head has reached this block and the swings have begun
    private boolean swinging;
    private int total;
    private int blocksMined;
    private final List<BlockPos> outOfReach = new ArrayList<>();
    private final List<String> otherMisses = new ArrayList<>();
    private final Set<BlockPos> triedSpots = new HashSet<>();
    private int navFailures;
    private int breakTicks;
    private int answerTicks;
    private int rollbacks;
    private int protectedBlocks;
    // her own mining (not a cell cleared for a path or a build): someone's place is left alone
    private boolean guarded;
    // blocks of the tree or vein left because they were part of someone's build
    private int spared;
    // what the target was when she started on it, and what sat on top of it
    private net.minecraft.world.level.block.Block breaking;
    private net.minecraft.world.level.block.Block onTop;
    private boolean toolChecked;
    // where she swings and which face, chosen by what she can see
    private Vec3 aim;
    private Direction face;
    // the target is only in the way of this one, which comes back once it is gone
    private BlockPos waiting;
    private boolean clearing;
    private int cleared;

    private MoveSkill move;
    private PillarSkill pillar;
    private MineDownSkill descend;
    private int pillared;
    private PickupSkill picker;
    private String picked = "";
    private java.util.Map<String, Integer> before = java.util.Map.of();
    private final List<String> log = new ArrayList<>();

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (!params.has("x") || !params.has("y") || !params.has("z")) {
            fail("FAILURE_MISSING_ARGS", "mine_block needs x, y and z.");
            return;
        }
        boolean vein = !params.has("vein") || params.get("vein").getAsBoolean();
        pickup = !params.has("pickup") || params.get("pickup").getAsBoolean();
        BlockPos start = new BlockPos((int) Math.floor(params.get("x").getAsDouble()),
                (int) Math.floor(params.get("y").getAsDouble()),
                (int) Math.floor(params.get("z").getAsDouble()));
        if (client.player == null || client.level == null) {
            fail("FAILURE_NO_WORLD", "there is no world to mine in.");
            return;
        }

        BlockState first = client.level.getBlockState(start);
        if (first.isAir() || first.getCollisionShape(client.level, start).isEmpty() && !first.getFluidState().isEmpty()) {
            fail("FAILURE_NOTHING_THERE", "there is nothing to mine at " + Fmt.pos(start) + ".");
            return;
        }
        kind = Hands.id(first);
        before = com.example.beacraft.utils.Inventories.counts(client.player.getInventory());
        if (!vein) {
            // a cell of a path, a pillar or a build: the skill that asked has already decided
            queue.add(start);
            total = 1;
            state = State.PREPARE;
            return;
        }
        // her own mining: a tree or a vein, and never a piece of someone's place
        guarded = true;
        boolean anyway = params.has("anyway") && params.get("anyway").getAsBoolean();
        List<BlockPos> blocks = veinOf(client, start);
        Builds.World world = MinecraftWorldOracle.builds(client);
        String whose = anyway ? null : Builds.whose(start, blocks, world);
        if (whose != null) {
            fail("FAILURE_SOMEONES_BUILD", kind + " at " + Fmt.pos(start) + " " + whose + ". Leave it be. "
                    + "If it is yours, or its owner asked you to, mine_block it again with anyway: true.");
            return;
        }
        List<BlockPos> fair = Builds.fair(blocks, world);
        // asked for anyway: that block, but still none of the house around it
        fair.remove(start);
        queue.add(start);
        queue.addAll(fair);
        spared = blocks.size() - queue.size();
        if (queue.size() > 1) {
            log.add("found " + queue.size() + " connected " + kind);
        }
        if (spared > 0) {
            log.add("left " + spared + " of them alone: part of someone's build");
        }
        total = queue.size();
        state = State.PREPARE;
    }

    /** The block at {@code start} and, for a log or an ore, the rest of its tree or vein. */
    public static List<BlockPos> veinOf(Minecraft client, BlockPos start) {
        String kind = Hands.id(client.level.getBlockState(start));
        if (!(kind.endsWith("_log") || kind.endsWith("_ore") || kind.endsWith("_stem"))) {
            return new ArrayList<>(List.of(start));
        }
        String family = family(kind);
        return VeinSearch.connected(start,
                p -> family.equals(family(Hands.id(client.level.getBlockState(p)))), VeinSearch.MAX_BLOCKS);
    }

    /** oak_log and stripped oak belong to one tree; iron_ore and deepslate_iron_ore to one vein. */
    private static String family(String id) {
        String s = id.replace("deepslate_", "").replace("stripped_", "");
        return s.endsWith("_wood") ? s.substring(0, s.length() - 5) + "_log" : s;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || client.player == null || client.level == null) {
            return;
        }
        switch (state) {
            case PREPARE -> prepare(client);
            case NAVIGATING -> navigate(client);
            case PILLARING -> pillarUp(client);
            case BREAKING -> breakTarget(client);
            case CONFIRMING -> confirm(client);
            case DESCENDING -> comeDown(client);
            case PICKUP -> pickUp(client);
            default -> { }
        }
    }

    // --- one block at a time --------------------------------------------------

    private void prepare(Minecraft client) {
        Hands.closeContainer(client);
        if (target == null) {
            target = queue.poll();
            navFailures = 0;
            breakTicks = 0;
            rollbacks = 0;
            cleared = 0;
            triedSpots.clear();
            if (target == null) {
                afterLastBlock(client);
                return;
            }
        }
        BlockState here = client.level.getBlockState(target);
        if (here.isAir() || here.getCollisionShape(client.level, target).isEmpty() && !here.getFluidState().isEmpty()) {
            // gone already: somebody else, it fell, or water took its place
            if (clearing) {
                resume();
            } else {
                target = null;
            }
            return;
        }

        if (!toolChecked) {
            toolChecked = true;
            // a block cleared out of a path is not being harvested: bare hands will do
            if (pickup && !Hands.canHarvest(client.player.getInventory(), here)) {
                String needs = Hands.weakestHarvester(here);
                fail("FAILURE_WRONG_TOOL", kind + " needs " + (needs != null ? "a " + needs + " or better" : "a proper tool")
                        + " to drop anything, and you carry none.");
                return;
            }
        }
        if (here.getDestroyProgress(client.player, client.level, target) <= 0.0f) {
            otherMisses.add(Hands.id(here) + " at " + Fmt.pos(target) + " cannot be broken");
            drop();
            return;
        }

        WorldOracle world = new MinecraftWorldOracle(client);
        boolean hidden = false;
        if (inReach(client, target)) {
            Sight.View view = sight(client, client.player.getEyePosition(), target);
            BlockPos inTheWay = view.blockedBy();
            // clearing a path or a build cell never takes more apart than the one cell asked for
            if (inTheWay == null || !pickup || clearing) {
                startBreaking(client, here, view);
                return;
            }
            if (canClear(world, inTheWay, client.player.blockPosition())) {
                clearFirst(inTheWay);
                return;
            }
            triedSpots.add(client.player.blockPosition()); // what is in the way stays: another side
            hidden = true;
        }
        if (clearing) {
            resume(); // pushed out of reach of what was in the way: start over from the block behind it
            return;
        }

        for (BlockPos spot : StandingSpots.around(target, world, StandingSpots.REACH, client.player.blockPosition())) {
            if (triedSpots.contains(spot)) {
                continue;
            }
            if (pickup && !canMineFrom(client, world, spot)) {
                hidden = true;
                continue;
            }
            walkTo(client, spot);
            return;
        }
        if (pillared == 0 && tryPillar(client, world)) {
            return;
        }
        outOfReach.add(target);
        log.add(Hands.id(here) + " at " + Fmt.pos(target) + (hidden
                ? " is behind something she must not break from everywhere she can stand"
                : " is out of reach from anywhere she can stand"));
        target = null;
    }

    private void walkTo(Minecraft client, BlockPos spot) {
        move = new MoveSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", spot.getX());
        p.addProperty("y", spot.getY());
        p.addProperty("z", spot.getZ());
        p.addProperty("allowPillaring", false);
        p.addProperty("allowBridging", false);
        move.start(p, client);
        triedSpots.add(spot);
        state = State.NAVIGATING;
    }

    private void navigate(Minecraft client) {
        move.tick(client);
        if (!move.isFinished()) {
            return;
        }
        move = null;
        if (!inReach(client, target)) {
            navFailures++;
            log.add("could not get within reach of " + Fmt.pos(target) + " (try " + navFailures + ")");
            if (navFailures >= MAX_NAV_FAILURES) {
                outOfReach.add(target);
                target = null;
            }
        }
        state = State.PREPARE;
    }

    /**
     * The top of a tree out of reach from the ground: stand under it, pillar
     * up, mine from there, and dig the pillar back up afterwards.
     */
    private boolean tryPillar(Minecraft client, WorldOracle world) {
        BlockPos feet = client.player.blockPosition();
        if (target.getY() <= feet.getY() + 2 || !hasPillarBlocks(client.player.getInventory())) {
            return false;
        }
        // the column under the block, where the lower logs used to be
        BlockPos base = null;
        for (BlockPos p = target.below(); p.getY() > target.getY() - 16; p = p.below()) {
            if (world.isSolid(p)) {
                base = p.above();
                break;
            }
        }
        if (base == null || !StandingSpots.standable(base, world)) {
            return false;
        }
        if (!feet.equals(base)) {
            if (triedSpots.contains(base)) {
                return false;
            }
            walkTo(client, base); // over to the column first, then up
            return true;
        }
        int height = target.getY() - base.getY() - 2;
        if (height < 1 || height > MAX_PILLAR) {
            return false;
        }
        pillar = new PillarSkill();
        JsonObject p = new JsonObject();
        p.addProperty("height", height);
        pillar.start(p, client);
        pillared = height;
        log.add("pillared " + height + " up at " + Fmt.pos(base) + " to reach " + Fmt.pos(target));
        state = State.PILLARING;
        return true;
    }

    private static boolean hasPillarBlocks(Inventory inv) {
        for (int i = 0; i < Hands.SLOTS; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.getItem() instanceof BlockItem bi && bi.getBlock().defaultBlockState().canOcclude()
                    && !(bi.getBlock() instanceof FallingBlock)) {
                return true;
            }
        }
        return false;
    }

    private void pillarUp(Minecraft client) {
        pillar.tick(client);
        if (!pillar.isFinished()) {
            return;
        }
        if (!"SUCCESS".equals(pillar.getResult())) {
            log.add("the pillar stopped short: " + pillar.getResult());
        }
        pillar = null;
        state = State.PREPARE;
    }

    private void breakTarget(Minecraft client) {
        BlockState now = client.level.getBlockState(target);
        // broken as far as the client can tell: air, or the water that flowed in
        if (now.getBlock() != breaking) {
            answerTicks = 0;
            state = State.CONFIRMING;
            return;
        }
        if (++breakTicks > MAX_BREAK_TICKS) {
            client.gameMode.stopDestroyBlock();
            otherMisses.add(Hands.id(now) + " at " + Fmt.pos(target) + " did not break in "
                    + (MAX_BREAK_TICKS / 20) + " s");
            drop();
            state = State.PREPARE;
            return;
        }
        if (!inReach(client, target)) {
            client.gameMode.stopDestroyBlock();
            state = State.PREPARE; // pushed away, or fell: back into reach first
            return;
        }

        Vec3 eyes = client.player.getEyePosition();
        double dx = aim.x - eyes.x;
        double dy = aim.y - eyes.y;
        double dz = aim.z - eyes.z;
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        // eyes on the block before the first swing; the swings themselves never wait on the head
        if (!swinging && !Gaze.turn(client, yaw, pitch) && breakTicks < MAX_AIM_TICKS) {
            return;
        }
        swinging = true;
        Gaze.steady(client);
        client.player.setYRot(RotationUtils.smoothAngle(client.player.getYRot(), yaw, AIM_SPEED));
        client.player.setXRot(RotationUtils.smoothAngle(client.player.getXRot(), pitch, AIM_SPEED));

        // the game mode, not the attack key: vanilla only honours a held attack
        // key while the window has the mouse grabbed and no screen is open
        if (client.gameMode.continueDestroyBlock(target, face)) {
            client.player.swing(InteractionHand.MAIN_HAND);
        }
    }

    /**
     * The client shows a broken block the moment it breaks; the server's
     * answer comes later, and only that one counts. Water or lava flowing into
     * the hole is a broken block, and so is sand from above falling into it.
     */
    private void confirm(Minecraft client) {
        if (!ServerTruth.settled(client.level, target)) {
            if (++answerTicks < ANSWER_TICKS) {
                return;
            }
            otherMisses.add("the server never answered for " + breakingId() + " at " + Fmt.pos(target) + " (lag?)");
            drop();
            state = State.PREPARE;
            return;
        }
        BlockState now = client.level.getBlockState(target);
        if (now.getBlock() == breaking && !refill(client)) {
            if (++rollbacks >= MAX_ROLLBACKS) {
                protectedBlocks++;
                // a claim or spawn protection: a build here would be refused too
                MinecraftWorldOracle.footprints(client).refusedAt(target);
                otherMisses.add("the server put " + breakingId() + " at " + Fmt.pos(target) + " back " + rollbacks
                        + " times: it is protected here");
                drop();
                state = State.PREPARE;
                return;
            }
            log.add("the server put " + Fmt.pos(target) + " back; trying again");
            breakTicks = 0;
            swinging = false;
            state = State.BREAKING;
            return;
        }
        if (clearing) {
            log.add("broke " + breakingId() + " in the way at " + Fmt.pos(target));
            resume();
            state = State.PREPARE;
            return;
        }
        blocksMined++;
        String filled = now.getBlock() == breaking ? " (" + kind + " from above fell into its place)"
                : !now.getFluidState().isEmpty() ? " (" + Hands.id(now) + " flowed in)" : "";
        log.add("broke " + kind + " at " + Fmt.pos(target) + " standing at " + Fmt.pos(client.player.blockPosition())
                + filled);
        target = null;
        state = State.PREPARE;
    }

    // the same block again, because the one on top of it fell down: sand, gravel
    private boolean refill(Minecraft client) {
        if (!(breaking instanceof FallingBlock) || onTop != breaking
                || client.level.getBlockState(target.above()).getBlock() == breaking) {
            return false;
        }
        return true;
    }

    private void afterLastBlock(Minecraft client) {
        client.gameMode.stopDestroyBlock();
        if (pillared > 0 && descend == null) {
            descend = new MineDownSkill();
            JsonObject p = new JsonObject();
            p.addProperty("depth", pillared);
            descend.start(p, client);
            state = State.DESCENDING;
            return;
        }
        if (pickup && blocksMined > 0 && picker == null) {
            picker = new PickupSkill();
            picker.start(new JsonObject(), client);
            state = State.PICKUP;
            return;
        }
        conclude(client);
    }

    private void comeDown(Minecraft client) {
        descend.tick(client);
        if (!descend.isFinished()) {
            return;
        }
        log.add("SUCCESS".equals(descend.getResult()) ? "dug back down the pillar"
                : "could not dig back down the pillar (" + descend.getResult() + ")");
        pillared = 0;
        state = State.PREPARE;
    }

    private void pickUp(Minecraft client) {
        picker.tick(client);
        if (!picker.isFinished()) {
            return;
        }
        log.addAll(picker.log());
        conclude(client);
    }

    private void conclude(Minecraft client) {
        // what she carries now against what she carried before: pickup alone misses
        // the drops that flew into her inventory while she was still mining
        picked = client.player == null ? "" : com.example.beacraft.utils.Inventories.describe(
                com.example.beacraft.utils.Inventories.gained(before,
                        com.example.beacraft.utils.Inventories.counts(client.player.getInventory())));
        picked = picked.isEmpty() ? (blocksMined > 0 ? "nothing reached the inventory" : "") : "now carrying " + picked + " more";
        List<String> parts = new ArrayList<>();
        if (blocksMined > 0) {
            parts.add("mined " + blocksMined + (total > 1 ? " of " + total : "") + " " + kind);
        }
        if (!picked.isEmpty()) {
            parts.add(picked);
        }
        if (!outOfReach.isEmpty()) {
            parts.add(outOfReach.size() + " left out of reach at " + positions(outOfReach));
        }
        if (spared > 0) {
            parts.add(spared + " more left alone because they are part of someone's build");
        }
        parts.addAll(otherMisses);
        if (blocksMined == 0) {
            result = !outOfReach.isEmpty() && otherMisses.isEmpty() ? "FAILURE_UNREACHABLE"
                    : protectedBlocks > 0 && protectedBlocks == otherMisses.size() && outOfReach.isEmpty()
                            ? "FAILURE_PROTECTED" : "FAILURE_NOTHING_MINED";
            if (parts.isEmpty()) {
                parts.add("nothing was mined");
            }
        }
        reason = String.join("; ", parts) + ".";
        state = State.FINISHED;
        LOGGER.info("mine_block: " + reason);
    }

    // --- helpers ----------------------------------------------------------------

    private static boolean inReach(Minecraft client, BlockPos pos) {
        return client.player.isWithinBlockInteractionRange(pos, 0.0);
    }

    private void startBreaking(Minecraft client, BlockState here, Sight.View view) {
        Hands.hold(client, Hands.bestToolSlot(client.player.getInventory(), here));
        breakTicks = 0;
        swinging = false;
        breaking = here.getBlock();
        onTop = client.level.getBlockState(target.above()).getBlock();
        aim = view.aim();
        face = view.face();
        state = State.BREAKING;
    }

    /** What her crosshair meets on the way to {@code pos} from {@code eyes}, as vanilla picks a block. */
    private static Sight.View sight(Minecraft client, Vec3 eyes, BlockPos pos) {
        VoxelShape shape = client.level.getBlockState(pos).getShape(client.level, pos);
        AABB box = shape.isEmpty() ? new AABB(pos) : shape.bounds().move(pos);
        return Sight.look(eyes, pos, box, (from, to) -> client.level.clip(
                new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, client.player)));
    }

    /** Could she break what is in the way, standing in {@code feet}: not protected, not unbreakable, not her floor. */
    private boolean canClear(WorldOracle world, BlockPos inTheWay, BlockPos feet) {
        return cleared < MAX_CLEARED && !inTheWay.equals(feet.below()) && Double.isFinite(world.breakCost(inTheWay))
                // a lantern under the beam, a pane in front of the log: not hers to take down
                && !(guarded && Builds.someones(inTheWay, MinecraftWorldOracle.builds(Minecraft.getInstance())) != null);
    }

    /** From {@code feet}, is the target in sight, or only behind something she may break? */
    private boolean canMineFrom(Minecraft client, WorldOracle world, BlockPos feet) {
        Vec3 eyes = new Vec3(feet.getX() + 0.5, feet.getY() + StandingSpots.EYE, feet.getZ() + 0.5);
        BlockPos inTheWay = sight(client, eyes, target).blockedBy();
        return inTheWay == null || canClear(world, inTheWay, feet);
    }

    /** Break what is in the way first, then come back to the target. */
    private void clearFirst(BlockPos inTheWay) {
        cleared++;
        rollbacks = 0;
        if (queue.remove(inTheWay)) {
            // more of the same tree or vein: mined and counted like the rest of it
            queue.addFirst(target);
            target = inTheWay;
            return;
        }
        waiting = target;
        target = inTheWay;
        clearing = true;
    }

    // the way is clear, or no longer hers to clear: back to the block behind it
    private void resume() {
        target = waiting;
        waiting = null;
        clearing = false;
        rollbacks = 0;
    }

    // gives up on this block, and on the one behind it when it was only in the way
    private void drop() {
        if (clearing) {
            otherMisses.add(kind + " at " + Fmt.pos(waiting) + " stayed behind it");
        }
        target = null;
        waiting = null;
        clearing = false;
    }

    private String breakingId() {
        return breaking == null ? kind : Hands.id(breaking.defaultBlockState());
    }

    private static String positions(List<BlockPos> list) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < Math.min(4, list.size()); i++) {
            out.add(Fmt.pos(list.get(i)));
        }
        return String.join(", ", out) + (list.size() > 4 ? " …" : "");
    }

    private void fail(String code, String why) {
        result = code;
        reason = why;
        state = State.FINISHED;
        LOGGER.info("mine_block: " + why);
    }

    public int getBlocksMined() {
        return blocksMined;
    }

    @Override
    public void stop(Minecraft client) {
        if (move != null) {
            move.stop(client);
            move = null;
        }
        if (pillar != null) {
            pillar.stop(client);
            pillar = null;
        }
        if (descend != null && !descend.isFinished()) {
            descend.stop(client);
        }
        if (picker != null && !picker.isFinished()) {
            picker.stop(client);
        }
        if (client.gameMode != null) {
            client.gameMode.stopDestroyBlock();
        }
        if (client.options != null) {
            client.options.keyAttack.setDown(false);
            client.options.keyUp.setDown(false);
            client.options.keyJump.setDown(false);
        }
        if (state != State.FINISHED && reason.isEmpty()) {
            reason = "stopped after mining " + blocksMined + " " + kind;
        }
        state = State.FINISHED;
    }

    @Override
    public boolean holdsHead() {
        return state == State.BREAKING;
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
        return reason;
    }

    @Override
    public List<String> log() {
        return log;
    }

    @Override
    public String describeProgress() {
        String where = target != null ? " at " + Fmt.pos(target) : "";
        return "mining " + kind + where + ", " + blocksMined + " of " + total + " done";
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("blocks_mined", blocksMined);
        json.addProperty("message", reason);
        return json;
    }
}
