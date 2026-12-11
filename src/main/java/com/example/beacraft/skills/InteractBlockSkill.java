package com.example.beacraft.skills;

import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.GameNotices;
import com.example.beacraft.utils.Gaze;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.MinecraftWorldOracle;
import com.example.beacraft.utils.StandingSpots;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Right-clicks a block: a lever, a button, a door, a bell, a bed.
 *
 * <p>She walks into reach first and clicks the face turned towards her, and
 * the answer says what the click changed. A click from out of reach used to
 * answer "done" while the server ignored it. A screen it opens is closed again:
 * chests, furnaces and tables have their own actions, and a screen left open
 * lets go of every key the body holds.
 */
public class InteractBlockSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-interact");

    private static final int MAX_WALKS = 3;
    // ticks for the server to answer the click with a new block state or a screen
    private static final int SETTLE_TICKS = 10;
    // past this with the click still unanswered, the change is not known
    private static final int ANSWER_TICKS = 40;
    // the longest a turn towards it may take before she clicks anyway
    private static final int MAX_AIM_TICKS = 30;

    private enum State { APPROACH, WALKING, CLICK, WAIT, FINISHED }

    private State state = State.FINISHED;
    private BlockPos target;
    private BlockState before;
    private MoveSkill move;
    private int walks;
    private int timer;
    private int waited;
    private int aimTicks;
    // when the click went out: what the game says from then on is about it
    private long clickedAt;
    private final Set<BlockPos> tried = new HashSet<>();
    private String result = "SUCCESS";
    private String message = "";
    private final List<String> log = new ArrayList<>();

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (!params.has("x") || !params.has("y") || !params.has("z")) {
            finish("FAILURE_MISSING_ARGS", "use_block needs x, y and z.");
            return;
        }
        if (client.player == null || client.level == null) {
            finish("FAILURE_NO_WORLD", "there is no world.");
            return;
        }
        target = new BlockPos((int) Math.floor(params.get("x").getAsDouble()),
                (int) Math.floor(params.get("y").getAsDouble()), (int) Math.floor(params.get("z").getAsDouble()));
        if (client.level.getBlockState(target).isAir()) {
            finish("FAILURE_NOTHING_THERE", "there is nothing at " + Fmt.pos(target) + " to use.");
            return;
        }
        state = State.APPROACH;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || client.player == null || client.level == null || client.gameMode == null) {
            return;
        }
        switch (state) {
            case APPROACH -> approach(client);
            case WALKING -> {
                move.tick(client);
                if (move.isFinished()) {
                    move = null;
                    state = State.APPROACH;
                }
            }
            case CLICK -> click(client);
            case WAIT -> waitForIt(client);
            default -> { }
        }
    }

    private void approach(Minecraft client) {
        Hands.closeContainer(client);
        if (client.player.isWithinBlockInteractionRange(target, 0.0)) {
            state = State.CLICK;
            return;
        }
        List<BlockPos> spots = new ArrayList<>(StandingSpots.within(target, new MinecraftWorldOracle(client),
                StandingSpots.BOX_REACH, client.player.blockPosition()));
        spots.removeIf(tried::contains);
        if (walks >= MAX_WALKS || spots.isEmpty()) {
            finish("FAILURE_OUT_OF_REACH", Fmt.pos(target) + " is " + Fmt.num(Math.sqrt(client.player.distanceToSqr(
                    Vec3.atCenterOf(target)))) + " blocks away and there is nowhere to stand within reach of it.");
            return;
        }
        walks++;
        BlockPos spot = spots.get(0);
        tried.add(spot);
        move = new MoveSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", spot.getX());
        p.addProperty("y", spot.getY());
        p.addProperty("z", spot.getZ());
        move.start(p, client);
        log.add("walking to " + Fmt.pos(spot) + " to reach " + Fmt.pos(target));
        state = State.WALKING;
    }

    private void click(Minecraft client) {
        Vec3 eyes = client.player.getEyePosition();
        Vec3 centre = Vec3.atCenterOf(target);
        Direction face = Direction.getApproximateNearest(eyes.x - centre.x, eyes.y - centre.y, eyes.z - centre.z);
        Vec3 hit = centre.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        // the head turns to it first; a hand does not pull a lever it is not looking at
        if (!Gaze.turnTo(client, hit) && ++aimTicks < MAX_AIM_TICKS) {
            return;
        }
        before = client.level.getBlockState(target);
        float[] look = Gaze.anglesTo(eyes, hit);
        client.player.setYRot(look[0]);
        client.player.setXRot(look[1]);
        // crouched, the click would place what she holds instead of using the block
        client.options.keyShift.setDown(false);
        clickedAt = System.currentTimeMillis();
        client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, target,
                false));
        client.player.swing(InteractionHand.MAIN_HAND);
        timer = SETTLE_TICKS;
        state = State.WAIT;
    }

    private void waitForIt(Minecraft client) {
        if (--timer > 0) {
            return;
        }
        // a door swings on the client at once; only the server's answer says it stayed open
        if (!com.example.beacraft.utils.ServerTruth.settled(client.level, target) && ++waited < ANSWER_TICKS) {
            return;
        }
        String name = Hands.id(before);
        String said = GameNotices.said(GameNotices.since(clickedAt, 2));
        if (name.endsWith("_bed")) {
            sleep(client, said);
            return;
        }
        if (client.player.containerMenu != client.player.inventoryMenu) {
            Hands.closeContainer(client);
            finish("SUCCESS", "used " + name + " at " + Fmt.pos(target) + ": it opens a screen, closed again. For a"
                    + " chest, furnace or table use view_container, store_item, smelt_item or craft_item.");
            return;
        }
        BlockState now = client.level.getBlockState(target);
        String changed = changes(before, now);
        finish("SUCCESS", "used " + name + " at " + Fmt.pos(target)
                + (changed.isEmpty() ? "; nothing about it changed." : ": " + changed + ".") + said);
    }

    /**
     * A bed either has her lying in it or tells her why not. It used to answer
     * "nothing about it changed", twelve times by day, while the game was
     * saying "you can sleep only at night" on her screen.
     */
    private void sleep(Minecraft client, String said) {
        if (client.player.isSleeping()) {
            finish("SUCCESS", "you are lying in the bed at " + Fmt.pos(target) + ". The night passes once"
                    + " everyone on the server is asleep; your spawn point is this bed." + said);
            return;
        }
        finish("FAILURE_CANNOT_SLEEP", "the bed at " + Fmt.pos(target) + " did not let you lie down."
                + (said.isEmpty() ? " The game gave no reason: usually it is daytime, a monster is near, or"
                        + " someone is already in it." : said));
    }

    /** "open is now true, powered is now true", or "it is now X" when it became another block. */
    private static String changes(BlockState before, BlockState now) {
        if (before.getBlock() != now.getBlock()) {
            return "it is now " + Hands.id(now);
        }
        List<String> out = new ArrayList<>();
        for (Property<?> property : now.getProperties()) {
            String a = valueName(before, property);
            String b = valueName(now, property);
            if (!a.equals(b)) {
                out.add(property.getName() + " is now " + b);
            }
        }
        return String.join(", ", out);
    }

    private static <T extends Comparable<T>> String valueName(BlockState s, Property<T> property) {
        return property.getName(s.getValue(property));
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        LOGGER.info("use_block: " + code + " " + why);
    }

    @Override
    public void stop(Minecraft client) {
        if (move != null) {
            move.stop(client);
            move = null;
        }
        if (state != State.FINISHED) {
            result = "INTERRUPTED";
            message = "stopped before using " + (target != null ? Fmt.pos(target) : "the block") + ".";
            state = State.FINISHED;
        }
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
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        if (target != null) {
            json.addProperty("x", target.getX());
            json.addProperty("y", target.getY());
            json.addProperty("z", target.getZ());
        }
        return json;
    }
}
