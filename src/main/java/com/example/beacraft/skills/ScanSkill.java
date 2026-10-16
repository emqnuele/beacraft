package com.example.beacraft.skills;

import com.example.beacraft.utils.Fmt;
import com.example.beacraft.utils.SmartBlockMatcher;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * scan: where the nearest blocks of a kind are, without moving.
 *
 * <p>It runs beside whatever the body is doing, shell by shell outwards, and
 * matches blocks the way find_block does, so what it names is what find_block
 * would go and get.
 */
public class ScanSkill implements Skill {

    public static final int DEFAULT_RADIUS = 32;
    public static final int MAX_RADIUS = 64;
    private static final int DEFAULT_COUNT = 5;
    private static final int MAX_COUNT = 20;
    // a 64-block cube is 2.1 million blocks: spread over a second, not one frame
    private static final int BLOCKS_PER_TICK = 100_000;

    private String query;
    private java.util.function.Predicate<net.minecraft.world.level.block.state.BlockState> wanted;
    private int radius;
    private int count;
    private BlockPos center;
    private int shell;
    private final List<BlockPos> found = new ArrayList<>();
    private boolean finished;
    private String result = "SUCCESS";
    private String message = "";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (!params.has("block") || params.get("block").getAsString().isBlank()) {
            finish("FAILURE_MISSING_ARGS", "scan needs a block to look for.");
            return;
        }
        if (client.player == null) {
            finish("FAILURE_NO_WORLD", "there is no world to look at.");
            return;
        }
        query = params.get("block").getAsString().strip();
        radius = params.has("radius") ? Math.max(1, Math.min(MAX_RADIUS, params.get("radius").getAsInt()))
                : DEFAULT_RADIUS;
        count = params.has("count") ? Math.max(1, Math.min(MAX_COUNT, params.get("count").getAsInt()))
                : DEFAULT_COUNT;
        center = client.player.blockPosition();
        wanted = SmartBlockMatcher.compile(query);
    }

    @Override
    public void tick(Minecraft client) {
        if (finished || client.level == null) {
            return;
        }
        int checked = 0;
        while (shell <= radius && checked < BLOCKS_PER_TICK) {
            scanShell(client, shell);
            checked += shell == 0 ? 1 : 24 * shell * shell + 2;
            shell++;
            if (found.size() >= count && shell > nthDistance()) {
                break; // every block of shell r is at least r away: nothing nearer is left
            }
        }
        if (shell > radius || (found.size() >= count && shell > nthDistance())) {
            conclude();
        }
    }

    private double nthDistance() {
        found.sort(Comparator.comparingDouble(p -> p.distSqr(center)));
        return Math.sqrt(found.get(count - 1).distSqr(center));
    }

    // only the surface of the cube of side 2r+1: its top and bottom, then the four sides
    private void scanShell(Minecraft client, int r) {
        if (r == 0) {
            check(client, center);
            return;
        }
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                check(client, center.offset(x, r, z));
                check(client, center.offset(x, -r, z));
            }
        }
        for (int x = -r; x <= r; x++) {
            for (int y = -r + 1; y <= r - 1; y++) {
                check(client, center.offset(x, y, r));
                check(client, center.offset(x, y, -r));
            }
        }
        for (int y = -r + 1; y <= r - 1; y++) {
            for (int z = -r + 1; z <= r - 1; z++) {
                check(client, center.offset(r, y, z));
                check(client, center.offset(-r, y, z));
            }
        }
    }

    private void check(Minecraft client, BlockPos p) {
        if (p.getY() < client.level.getMinBuildHeight() || p.getY() > (client.level.getMaxBuildHeight() - 1)) {
            return;
        }
        if (wanted.test(client.level.getBlockState(p))) {
            found.add(p);
        }
    }

    private void conclude() {
        found.sort(Comparator.comparingDouble(p -> p.distSqr(center)));
        if (found.isEmpty()) {
            finish("FAILURE_NONE_FOUND", "there is no " + query + " within " + radius + " blocks.");
            return;
        }
        List<String> parts = new ArrayList<>();
        for (BlockPos p : found.subList(0, Math.min(count, found.size()))) {
            parts.add(Fmt.pos(p) + " " + Fmt.num(Math.sqrt(p.distSqr(center))) + "m");
        }
        finish("SUCCESS", "nearest " + query + ": " + String.join(", ", parts) + ".");
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        finished = true;
    }

    @Override
    public void stop(Minecraft client) {
        if (finished) {
            return;
        }
        if (found.isEmpty()) {
            // cut short: "there is none" would be a claim about blocks it never looked at
            finish("INTERRUPTED", "stopped after looking within " + Math.max(0, shell - 1) + " blocks; no "
                    + query + " so far.");
            return;
        }
        conclude();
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
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message);
        JsonArray list = new JsonArray();
        for (BlockPos p : found.subList(0, Math.min(count, found.size()))) {
            JsonObject o = new JsonObject();
            o.addProperty("x", p.getX());
            o.addProperty("y", p.getY());
            o.addProperty("z", p.getZ());
            o.addProperty("distance", Math.round(Math.sqrt(p.distSqr(center)) * 10.0) / 10.0);
            list.add(o);
        }
        json.add("blocks", list);
        return json;
    }
}
