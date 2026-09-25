package com.example.beacraft.skills;

import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.MinecraftWorldOracle;
import com.example.beacraft.utils.StandingSpots;
import com.example.beacraft.utils.WorldOracle;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Puts distance between her and a point: a threat, or simply where she is.
 *
 * <p>It picks a standable spot that far away, straight away from the point if it
 * can and turning up to half a circle if it cannot, and walks a real path there.
 */
public class MoveAwaySkill implements Skill {

    private static final int[] TURNS = { 0, 45, -45, 90, -90, 135, -135, 180 };
    private static final int SEARCH_HEIGHT = 8;
    // a wall one way is no reason to give up: the next directions round are tried too
    private static final int MAX_TRIES = 3;

    private double distance = 20;
    private Vec3 from;
    private Vec3 start;
    private MoveSkill move;
    private BlockPos goal;
    private final java.util.ArrayDeque<BlockPos> goals = new java.util.ArrayDeque<>();
    private int tries;
    private String result = "SUCCESS";
    private String message = "";
    private boolean finished;

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (client.player == null || client.level == null) {
            finish("FAILURE_NO_WORLD", "there is no world to move in");
            return;
        }
        distance = params.has("distance") ? Math.max(2, Math.min(64, params.get("distance").getAsDouble())) : 20;
        start = client.player.position();
        from = params.has("from_x") && params.has("from_z")
                ? new Vec3(params.get("from_x").getAsDouble(), start.y, params.get("from_z").getAsDouble())
                : start;
        goals.addAll(pickGoals(client));
        if (goals.isEmpty()) {
            finish("FAILURE_NO_ROUTE", "found nowhere to stand " + (int) distance + " blocks away");
            return;
        }
        walkToNext(client);
    }

    private void walkToNext(Minecraft client) {
        tries++;
        goal = goals.poll();
        move = new MoveSkill().withoutNudge();
        JsonObject p = new JsonObject();
        p.addProperty("x", goal.getX());
        p.addProperty("y", goal.getY());
        p.addProperty("z", goal.getZ());
        move.start(p, client);
    }

    /** One standable spot per direction, straight away first, then turning. */
    private java.util.List<BlockPos> pickGoals(Minecraft client) {
        java.util.List<BlockPos> out = new java.util.ArrayList<>();
        WorldOracle world = new MinecraftWorldOracle(client);
        double dx = start.x - from.x;
        double dz = start.z - from.z;
        double base = dx * dx + dz * dz < 0.01 ? Math.toRadians(client.player.getYRot() + 90) : Math.atan2(dz, dx);
        for (int turn : TURNS) {
            double angle = base + Math.toRadians(turn);
            int x = (int) Math.floor(from.x + Math.cos(angle) * distance);
            int z = (int) Math.floor(from.z + Math.sin(angle) * distance);
            BlockPos feet = standableIn(x, client.player.blockPosition().getY(), z, world);
            if (feet != null && !out.contains(feet)) {
                out.add(feet);
            }
        }
        return out;
    }

    /** The standable height in this column nearest to hers, or null. */
    private static BlockPos standableIn(int x, int y0, int z, WorldOracle world) {
        for (int dy = 0; dy <= SEARCH_HEIGHT; dy++) {
            for (int sign : new int[] { 1, -1 }) {
                BlockPos feet = new BlockPos(x, y0 + dy * sign, z);
                if (StandingSpots.standable(feet, world)) {
                    return feet;
                }
            }
        }
        return null;
    }

    @Override
    public void tick(Minecraft client) {
        if (finished || move == null) {
            return;
        }
        move.tick(client);
        if (!move.isFinished()) {
            return;
        }
        double got = Math.sqrt(client.player.position().distanceToSqr(from.x, client.player.getY(), from.z));
        if (got < distance * 0.6 && tries < MAX_TRIES && !goals.isEmpty()) {
            walkToNext(client);
            return;
        }
        if (got >= distance * 0.6) {
            finish("SUCCESS", "moved away to " + Fmt.pos(client.player.blockPosition()) + ", "
                    + Fmt.num(got) + " blocks from where she started");
        } else {
            finish("FAILURE_BLOCKED", "only got " + Fmt.num(got) + " of " + (int) distance + " blocks away");
        }
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        finished = true;
    }

    @Override
    public void stop(Minecraft client) {
        if (move != null) {
            move.stop(client);
        }
        if (!finished) {
            finish("INTERRUPTED", "stopped while moving away");
        }
    }

    @Override
    public boolean isFinished() {
        return finished;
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
    public String describeProgress() {
        return goal != null ? "moving away towards " + Fmt.pos(goal) : "moving away";
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        return json;
    }
}
