package com.example.beacraft.skills;

import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.MinecraftWorldOracle;
import com.example.beacraft.utils.StandingSpots;
import com.example.beacraft.utils.WorldOracle;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Gets her out from under the ground, to where she can see the sky.
 *
 * <p>Out means sky over her head and the ground around no higher than her
 * feet. First a walk to the nearest open ground that breaks nothing: out of a
 * cave the way she came. With no such way, she digs a staircase up, one step
 * forward and one up at a time, in the direction with no lava or water behind
 * the blocks she would open. The Nether has a ceiling, not a surface.
 */
public class GoToSurfaceSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-surface");

    private static final int LOOK_AROUND = 8;
    private static final int MAX_STEPS = 64;
    // falling gravel refills a dug cell; this many tries per cell before the step is given up
    private static final int MAX_DIGS_PER_CELL = 6;

    private enum State { CHECK, WALK, STEP, DIG, CLIMB, FINISHED }

    private State state = State.CHECK;
    private String result = "SUCCESS";
    private String message = "";
    private final List<String> log = new ArrayList<>();

    private BlockPos startPos;
    private MoveSkill move;
    private MineSkill miner;
    private Direction dir;
    private BlockPos next;
    private final List<BlockPos> toClear = new ArrayList<>();
    private int digs;
    private int steps;
    private boolean announced;

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (client.player == null || client.level == null) {
            finish("FAILURE_NO_WORLD", "there is no world.");
            return;
        }
        startPos = client.player.blockPosition();
        if (client.level.dimensionType().hasCeiling()) {
            finish("FAILURE_NO_SURFACE", "this dimension has a ceiling, not a surface: there is no sky to reach.");
            return;
        }
        state = State.CHECK;
    }

    /**
     * Out: sky over her head, and the ground ahead no higher than her feet. The
     * sky alone is not enough: at the top of her own staircase her head sees it
     * from a hole one block deep, with the grass still at eye level.
     */
    private boolean underSky(Minecraft client) {
        BlockPos feet = client.player.blockPosition();
        if (!client.level.canSeeSky(feet.above())) {
            return false;
        }
        List<Direction> around = dir != null ? List.of(dir) : Direction.Plane.HORIZONTAL.stream().toList();
        for (Direction d : around) {
            BlockPos n = feet.relative(d);
            if (groundHeight(client, n.getX(), n.getZ()) <= feet.getY()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || client.player == null || client.level == null) {
            return;
        }
        switch (state) {
            case CHECK -> check(client);
            case WALK -> walk(client);
            case STEP -> step(client);
            case DIG -> dig(client);
            case CLIMB -> climb(client);
            default -> { }
        }
    }

    private void check(Minecraft client) {
        Hands.closeContainer(client);
        if (underSky(client)) {
            finish("SUCCESS", "already under open sky at " + Fmt.pos(client.player.blockPosition()) + ".");
            return;
        }
        BlockPos open = nearestOpenGround(client);
        if (open != null) {
            move = new MoveSkill();
            JsonObject p = new JsonObject();
            p.addProperty("x", open.getX());
            p.addProperty("y", open.getY());
            p.addProperty("z", open.getZ());
            p.addProperty("allowMining", false);
            p.addProperty("allowPillaring", false);
            p.addProperty("allowBridging", false);
            move.start(p, client);
            log.add("walking out to open ground at " + Fmt.pos(open));
            state = State.WALK;
            return;
        }
        state = State.STEP;
    }

    /**
     * The first free cell above the ground of a column, leaves not counted. Built on MOTION_BLOCKING,
     * the one the client keeps up to date: the no-leaves map is never refreshed there once she digs.
     */
    private static int groundHeight(Minecraft client, int x, int z) {
        int y = client.level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
        while (y > client.level.getMinBuildHeight() && client.level.getBlockState(new BlockPos(x, y - 1, z)).is(BlockTags.LEAVES)) {
            y--;
        }
        return y;
    }

    /** The nearest standable cell with open sky above it, in the columns around her. */
    private BlockPos nearestOpenGround(Minecraft client) {
        WorldOracle world = new MinecraftWorldOracle(client);
        BlockPos feet = client.player.blockPosition();
        BlockPos best = null;
        for (int dx = -LOOK_AROUND; dx <= LOOK_AROUND; dx++) {
            for (int dz = -LOOK_AROUND; dz <= LOOK_AROUND; dz++) {
                int x = feet.getX() + dx;
                int z = feet.getZ() + dz;
                BlockPos top = new BlockPos(x, groundHeight(client, x, z), z);
                if (StandingSpots.standable(top, world) && (best == null || top.distSqr(feet) < best.distSqr(feet))) {
                    best = top;
                }
            }
        }
        return best;
    }

    private void walk(Minecraft client) {
        move.tick(client);
        if (!move.isFinished()) {
            return;
        }
        move = null;
        if (underSky(client)) {
            done(client);
            return;
        }
        log.add("no way out without digging from " + Fmt.pos(client.player.blockPosition()));
        state = State.STEP;
    }

    // --- the staircase -----------------------------------------------------------------

    private void step(Minecraft client) {
        if (underSky(client)) {
            done(client);
            return;
        }
        if (steps >= MAX_STEPS) {
            finish("FAILURE_TOO_DEEP", "dug " + steps + " steps up from " + Fmt.pos(startPos)
                    + " and still no sky; now at " + Fmt.pos(client.player.blockPosition()) + ".");
            return;
        }
        BlockPos feet = client.player.blockPosition();
        String why = null;
        for (Direction d : order(client)) {
            String problem = trouble(feet, d, client);
            if (problem == null) {
                dir = d;
                why = null;
                break;
            }
            why = why == null ? problem : why;
        }
        if (dir == null || trouble(feet, dir, client) != null) {
            finish("FAILURE_BLOCKED", "cannot dig up from " + Fmt.pos(feet) + ": " + why + ".");
            return;
        }
        next = feet.relative(dir).above();
        toClear.clear();
        for (BlockPos p : new BlockPos[] { feet.above(2), next, next.above() }) {
            if (!new MinecraftWorldOracle(client).isPassable(p)) {
                toClear.add(p);
            }
        }
        if (!announced) {
            announced = true;
            log.add("digging a staircase up, heading " + dir.getName());
        }
        digs = 0;
        state = State.DIG;
    }

    /** Keep the heading once chosen; the other three are tried when it goes bad. */
    private List<Direction> order(Minecraft client) {
        List<Direction> out = new ArrayList<>();
        if (dir != null) {
            out.add(dir);
        } else {
            out.add(client.player.getDirection());
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            if (!out.contains(d)) {
                out.add(d);
            }
        }
        return out;
    }

    /** Why a step up in this direction is a bad idea, or null when it is fine. */
    private static String trouble(BlockPos feet, Direction d, Minecraft client) {
        WorldOracle world = new MinecraftWorldOracle(client);
        BlockPos next = feet.relative(d).above();
        if (!world.isSolid(next.below())) {
            return "nothing to step up onto to the " + d.getName();
        }
        for (BlockPos p : new BlockPos[] { feet.above(2), next, next.above() }) {
            if (!Double.isFinite(world.breakCost(p))) {
                return Hands.id(client.level.getBlockState(p)) + " will not break at " + Fmt.pos(p);
            }
            for (Direction side : Direction.values()) {
                BlockPos n = p.relative(side);
                if (world.isHazard(n) || world.isWater(n)) {
                    return (world.isWater(n) ? "water" : Hands.id(client.level.getBlockState(n))) + " behind "
                            + Fmt.pos(p);
                }
            }
        }
        return null;
    }

    private void dig(Minecraft client) {
        if (miner != null) {
            miner.tick(client);
            if (!miner.isFinished()) {
                return;
            }
            miner = null;
        }
        WorldOracle world = new MinecraftWorldOracle(client);
        toClear.removeIf(world::isPassable);
        if (toClear.isEmpty()) {
            move = new MoveSkill();
            JsonObject p = new JsonObject();
            p.addProperty("x", next.getX());
            p.addProperty("y", next.getY());
            p.addProperty("z", next.getZ());
            p.addProperty("allowPillaring", false);
            p.addProperty("allowBridging", false);
            move.start(p, client);
            state = State.CLIMB;
            return;
        }
        if (++digs > MAX_DIGS_PER_CELL * 3) {
            finish("FAILURE_BLOCKED", "the way up at " + Fmt.pos(toClear.get(0)) + " keeps filling in.");
            return;
        }
        BlockPos cell = toClear.get(0);
        miner = new MineSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", cell.getX());
        p.addProperty("y", cell.getY());
        p.addProperty("z", cell.getZ());
        p.addProperty("vein", false);
        p.addProperty("pickup", false);
        miner.start(p, client);
    }

    private void climb(Minecraft client) {
        move.tick(client);
        if (!move.isFinished()) {
            return;
        }
        move = null;
        if (!client.player.blockPosition().equals(next)) {
            // the step did not take: pick a heading again from where she is
            dir = null;
        } else {
            steps++;
        }
        state = State.STEP;
    }

    private void done(Minecraft client) {
        BlockPos at = client.player.blockPosition();
        int up = at.getY() - startPos.getY();
        finish("SUCCESS", "reached open sky at " + Fmt.pos(at) + ", " + up + " blocks up"
                + (steps > 0 ? ", digging " + steps + " steps" : "") + ".");
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        LOGGER.info("go_to_surface: " + code + " " + why);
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
            message = "stopped on the way up" + (client.player != null ? " at " + Fmt.pos(client.player.blockPosition())
                    : "") + ".";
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
    public String describeProgress() {
        return "on the way up from " + Fmt.pos(startPos) + ", " + steps + " steps dug";
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        json.addProperty("steps", steps);
        return json;
    }
}
