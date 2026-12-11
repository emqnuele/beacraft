package com.example.beacraft.skills;

import com.example.beacraft.ActionManager;
import com.example.beacraft.utils.Builds;
import com.example.beacraft.utils.Hands;
import com.example.beacraft.utils.InventoryTracker;
import com.example.beacraft.utils.MinecraftWorldOracle;
import com.example.beacraft.utils.SmartBlockMatcher;
import com.example.beacraft.utils.StandingSpots;
import com.example.beacraft.utils.VeinSearch;
import com.example.beacraft.utils.WorldOracle;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds blocks of a kind, mines them and picks up the drops until she carries
 * {@code count} more of it, or there is nothing left she can get to.
 *
 * <p>Each find is handed whole to {@link MineSkill}, which walks into reach on
 * its own and gives up on a block after two failed walks. A block that yields
 * nothing is never looked at again, with the rest of its vein: a log floating
 * out of reach used to be found, skipped and found again on every tick.
 */
public class FindSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-find");

    public static final int DEFAULT_RADIUS = 48;
    public static final int MAX_RADIUS = 100;
    private static final int BLOCKS_PER_TICK = 40000;
    private static final int LOCKED_RADIUS = 8;
    // blocks mined without one more of what she was sent for: they drop something else, or nothing
    private static final int MAX_MINED_WITHOUT_GAIN = 6;

    private enum State { SEARCHING, MINING, FINISHED }

    private State state = State.SEARCHING;
    private MineSkill mineSkill;
    private BlockPos target;

    private String query;
    private java.util.function.Predicate<BlockState> wanted;
    private int currentRadius;
    private int maxRadius = DEFAULT_RADIUS;
    private int targetCount = 7;
    private InventoryTracker tracker;

    private boolean isLocked;
    private BlockPos lastMinedPos;
    private int candidates;
    private int blocksMined;
    private int minedWithoutGain;
    private int collectedBefore;
    private java.util.Map<String, Integer> carriedAtStart = java.util.Map.of();
    private final Set<BlockPos> unreachable = new HashSet<>();
    // blocks of someone's build: a wall of stripped logs, a tree beside a door
    private final Set<BlockPos> spared = new HashSet<>();
    private final List<String> log = new ArrayList<>();
    private long startedAt;
    private String result = "SUCCESS";
    private String message = "";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (!params.has("block")) {
            finish("FAILURE_MISSING_ARGS", "find_block needs a block to look for.");
            return;
        }
        query = params.get("block").getAsString();
        maxRadius = params.has("radius") ? Math.max(1, Math.min(MAX_RADIUS, params.get("radius").getAsInt()))
                : DEFAULT_RADIUS;
        targetCount = params.has("count") ? Math.max(1, params.get("count").getAsInt()) : 7;
        tracker = new InventoryTracker(client, query, targetCount);
        wanted = SmartBlockMatcher.compile(query);
        carriedAtStart = client.player != null
                ? com.example.beacraft.utils.Inventories.counts(client.player.getInventory()) : java.util.Map.of();
        startedAt = System.currentTimeMillis();
        state = State.SEARCHING;
        ActionManager.updatePhase("find_block");
        LOGGER.info("Looking for " + query + " (radius " + maxRadius + ", count " + targetCount + ")");
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED || client.player == null || client.level == null) {
            return;
        }
        tracker.tick(client);
        if (tracker.isFinished() && state != State.MINING) {
            conclude(client);
            return;
        }
        switch (state) {
            case SEARCHING -> search(client);
            case MINING -> mine(client);
            default -> { }
        }
    }

    private void search(Minecraft client) {
        ActionManager.updatePhase("find_block");
        BlockPos center = isLocked && lastMinedPos != null ? lastMinedPos : client.player.blockPosition();
        int limit = isLocked ? LOCKED_RADIUS : maxRadius;
        int checked = 0;
        WorldOracle world = new MinecraftWorldOracle(client);
        while (currentRadius <= limit && checked < BLOCKS_PER_TICK) {
            List<BlockPos> matches = scanShell(client, center, currentRadius);
            matches.removeIf(p -> unreachable.contains(p) || spared.contains(p));
            checked += shellVolume(currentRadius);
            if (!matches.isEmpty()) {
                // a block with open air beside it before a buried one: the buried
                // one means digging, and often a detour to get at it
                Vec3 ref = Vec3.atCenterOf(center);
                matches.sort(Comparator.comparing((BlockPos p) -> !StandingSpots.exposed(p, world))
                        .thenComparingDouble(p -> Vec3.atCenterOf(p).distanceToSqr(ref)));
                BlockPos fair = firstFair(client, matches);
                if (fair != null) {
                    startMining(client, fair);
                    return;
                }
                continue; // all of this shell was someone's: the same shell again finds what is left

            }
            currentRadius++;
        }
        if (currentRadius > limit) {
            if (isLocked) {
                isLocked = false; // this tree is done: look further afield
                lastMinedPos = null;
                currentRadius = 0;
                return;
            }
            conclude(client);
        }
    }

    /**
     * The first of {@code matches} that is no part of someone's place. The rest of a house is
     * set aside with the block, and never looked at again: one door shields a whole wall.
     */
    private BlockPos firstFair(Minecraft client, List<BlockPos> matches) {
        Builds.World world = MinecraftWorldOracle.builds(client);
        for (BlockPos p : matches) {
            if (spared.contains(p)) {
                continue;
            }
            List<BlockPos> vein = MineSkill.veinOf(client, p);
            if (Builds.whose(p, vein, world) == null) {
                return p;
            }
            spared.add(p);
            // the tree goes with its log; of an ore vein only what a house reaches
            spared.addAll(Builds.trunk(Hands.id(client.level.getBlockState(p))) ? vein
                    : vein.stream().filter(v -> Builds.someones(v, world) != null).toList());
        }
        return null;
    }

    private void startMining(Minecraft client, BlockPos pos) {
        if (!tracker.hasRoom(client)) {
            finish("FAILURE_INVENTORY_FULL", "collected " + tracker.getCollectedCount() + "/" + targetCount + " "
                    + query + " and the inventory is full: nothing more would be picked up. Store or drop something.");
            return;
        }
        collectedBefore = tracker.getCollectedCount();
        target = pos;
        candidates++;
        ActionManager.updatePhase("mine_block");
        mineSkill = new MineSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", pos.getX());
        p.addProperty("y", pos.getY());
        p.addProperty("z", pos.getZ());
        mineSkill.start(p, client);
        state = State.MINING;
    }

    private void mine(Minecraft client) {
        mineSkill.tick(client);
        if (!mineSkill.isFinished()) {
            return;
        }
        int mined = mineSkill.getBlocksMined();
        blocksMined += mined;
        log.add(mineSkill.getResult() + ": " + mineSkill.message());
        if ("FAILURE_WRONG_TOOL".equals(mineSkill.getResult())) {
            finish("FAILURE_WRONG_TOOL", mineSkill.message());
            return;
        }
        if (mined == 0) {
            // never again: this block and every block of its vein
            BlockState kind = client.level.getBlockState(target);
            unreachable.add(target);
            if (!kind.isAir()) {
                unreachable.addAll(VeinSearch.connected(target,
                        p -> client.level.getBlockState(p).getBlock() == kind.getBlock(), VeinSearch.MAX_BLOCKS));
            }
        } else {
            isLocked = true;
            lastMinedPos = target;
            minedWithoutGain = tracker.getCollectedCount() > collectedBefore ? 0 : minedWithoutGain + mined;
            if (minedWithoutGain >= MAX_MINED_WITHOUT_GAIN) {
                String got = com.example.beacraft.utils.Inventories.describe(com.example.beacraft.utils.Inventories
                        .gained(carriedAtStart, com.example.beacraft.utils.Inventories.counts(client.player.getInventory())));
                finish("FAILURE_NO_DROPS", "mined " + minedWithoutGain + " " + query + " in a row without getting any: "
                        + "they drop something else, or nothing without the right tool (silk touch, shears)"
                        + (got.isEmpty() ? "; nothing new in the inventory." : "; got " + got + " instead."));
                return;
            }
        }
        mineSkill = null;
        target = null;
        currentRadius = 0;
        state = State.SEARCHING;
    }

    private void conclude(Minecraft client) {
        int collected = tracker.getCollectedCount();
        long seconds = (System.currentTimeMillis() - startedAt) / 1000;
        String skipped = (unreachable.isEmpty() ? "" : "; skipped " + unreachable.size() + " out of reach")
                + (spared.isEmpty() ? "" : "; left " + spared.size() + " alone that are part of someone's build");
        String code;
        String what;
        if (collected >= targetCount) {
            code = "SUCCESS";
            what = "collected " + collected + "/" + targetCount + " " + query + " in " + seconds + " s";
        } else if (collected > 0) {
            code = "FAILURE_NOT_ENOUGH";
            what = "collected " + collected + "/" + targetCount + " " + query + " in " + seconds
                    + " s; there is no more within " + maxRadius + " blocks that she can get to";
        } else if (candidates > 0) {
            code = "FAILURE_NONE_REACHABLE";
            what = "found " + query + " but could not get any of it in " + seconds + " s";
        } else {
            code = "FAILURE_NONE_FOUND";
            what = "there is no " + query + " within " + maxRadius + " blocks";
        }
        finish(code, what + skipped + ".");
    }

    private List<BlockPos> scanShell(Minecraft client, BlockPos center, int r) {
        List<BlockPos> hits = new ArrayList<>();
        if (r == 0) {
            check(client, center, hits);
            return hits;
        }
        for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
                check(client, center.offset(x, r, z), hits);
                check(client, center.offset(x, -r, z), hits);
            }
        }
        for (int x = -r; x <= r; x++) {
            for (int y = -r + 1; y <= r - 1; y++) {
                check(client, center.offset(x, y, r), hits);
                check(client, center.offset(x, y, -r), hits);
            }
        }
        for (int y = -r + 1; y <= r - 1; y++) {
            for (int z = -r + 1; z <= r - 1; z++) {
                check(client, center.offset(r, y, z), hits);
                check(client, center.offset(-r, y, z), hits);
            }
        }
        return hits;
    }

    private void check(Minecraft client, BlockPos pos, List<BlockPos> hits) {
        if (pos.getY() < client.level.getMinBuildHeight() || pos.getY() > (client.level.getMaxBuildHeight() - 1)) {
            return;
        }
        BlockState s = client.level.getBlockState(pos);
        if (!s.isAir() && wanted.test(s)) {
            hits.add(pos);
        }
    }

    private static int shellVolume(int r) {
        return r == 0 ? 1 : (int) (24L * r * r + 2);
    }

    private void finish(String code, String why) {
        result = code;
        message = why;
        state = State.FINISHED;
        LOGGER.info("find_block: " + why);
    }

    @Override
    public void stop(Minecraft client) {
        if (mineSkill != null) {
            mineSkill.stop(client);
            mineSkill = null;
        }
        if (state != State.FINISHED) {
            int collected = tracker != null ? tracker.getCollectedCount() : 0;
            message = "stopped with " + collected + "/" + targetCount + " " + query + " collected.";
        }
        state = State.FINISHED;
    }

    @Override
    public boolean holdsHead() {
        return mineSkill != null && mineSkill.holdsHead();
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
        int collected = tracker != null ? tracker.getCollectedCount() : 0;
        String doing = mineSkill != null ? mineSkill.describeProgress() : "searching within " + currentRadius + " blocks";
        return "collected " + collected + "/" + targetCount + " " + query + "; " + doing;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("query", query);
        json.addProperty("total_collected", tracker != null ? tracker.getCollectedCount() : 0);
        json.addProperty("blocks_mined", blocksMined);
        json.addProperty("skipped_unreachable", unreachable.size());
        json.addProperty("left_to_owners", spared.size());
        json.addProperty("message", message);
        return json;
    }
}
