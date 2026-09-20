package com.example.beacraft.skills;

import com.example.beacraft.ActionManager;
import com.example.beacraft.utils.SmartBlockMatcher;
import com.google.gson.JsonObject;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.List;
import java.util.Set;
import java.util.HashSet;

public class FindSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-find");

    private enum SearchState {
        SEARCHING,
        MOVING,
        MINING,
        FINISHED
    }

    private SearchState state = SearchState.SEARCHING;
    private MoveSkill moveSkill = null;
    private MineSkill mineSkill = null;
    private BlockPos targetBlockPos = null;

    // Search State params
    private String searchQuery;
    private int currentRadius = 0;
    private int maxRadius = 100;
    private boolean allowPillaring = false;
    private boolean allowBridging = false;
    private static final int BLOCKS_PER_TICK = 40000;

    // Tracker
    private com.example.beacraft.utils.InventoryTracker tracker;

    // Quota params
    private int targetCount = 7; // Default "satisfaction quota"

    // Locking state
    private boolean isLocked = false;
    private BlockPos lastMinedPos = null;
    private static final int LOCKED_RADIUS = 8;
    private boolean foundAny = false;

    // Robustness: Ignore blocks we tried and failed to reach
    private final Set<BlockPos> unreachableBlocks = new HashSet<>();

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        if (!params.has("block")) {
            LOGGER.warn("Find action missing 'block' parameter");
            state = SearchState.FINISHED;
            return;
        }

        this.searchQuery = params.get("block").getAsString();
        this.maxRadius = params.has("radius") ? params.get("radius").getAsInt() : 100;
        this.allowPillaring = params.has("allowPillaring") ? params.get("allowPillaring").getAsBoolean() : false;
        this.allowBridging = params.has("allowBridging") ? params.get("allowBridging").getAsBoolean() : false;

        // Count / Quota
        if (params.has("count")) {
            this.targetCount = params.get("count").getAsInt();
        } else {
            this.targetCount = 7; // Default Smart Quota
        }

        this.currentRadius = 0;
        this.targetBlockPos = null;
        this.moveSkill = null;
        this.mineSkill = null;
        this.isLocked = false;
        this.lastMinedPos = null;
        this.foundAny = false;
        this.unreachableBlocks.clear();
        this.state = SearchState.SEARCHING;

        // Initialize Passive Tracker
        this.tracker = new com.example.beacraft.utils.InventoryTracker(client, searchQuery, targetCount);

        ActionManager.updateCurrentAction("find_block");
        LOGGER.info("Started searching for: " + searchQuery + " (Radius: " + maxRadius + ", MaxCount: " + targetCount
                + ")");
        LOGGER.info("Initial Inventory Count for '" + searchQuery + "': " + tracker.getInitialCount());
    }

    @Override
    public void tick(MinecraftClient client) {
        if (state == SearchState.FINISHED)
            return;
        if (client.player == null || client.world == null)
            return;

        // Always check tracker regardless of state
        if (tracker != null) {
            tracker.tick(client);
            if (tracker.isFinished()) {
                LOGGER.info("Target quota reached via Tracker. Stopping immediately.");
                if (moveSkill != null)
                    moveSkill.stop(client);
                if (mineSkill != null)
                    mineSkill.stop(client);
                foundAny = true;
                stop(client);
                return;
            }
        }

        switch (state) {
            case SEARCHING:
                ActionManager.updateCurrentAction("find_block");
                performSearchStep(client);
                break;

            case MOVING:
                if (moveSkill != null) {
                    moveSkill.tick(client);
                    if (moveSkill.isFinished()) {
                        // Check result
                        // whether we arrived is a matter of distance, not of what the
                        // mover thinks: the target is the block itself, and nobody can
                        // stand inside a tree trunk, so the walk always ends "short"
                        String res = moveSkill.getResult();
                        if (checkArrival(client)) {
                            startMining(client);
                        } else {
                            // MOVEMENT FAILED
                            LOGGER.warn("Could not get within reach of " + targetBlockPos
                                    + " (" + res + "), skipping it");
                            if (targetBlockPos != null) {
                                unreachableBlocks.add(targetBlockPos);
                            }

                            // Resume Searching
                            targetBlockPos = null;
                            moveSkill = null;
                            // Do NOT reset radius completely, that would be inefficient.
                            // But we might have skipped other candidates in inner shells.
                            // Ideally, we should continue scanning current shell.
                            // But for simplicity, let's just resume state (currentRadius is preserved).
                            state = SearchState.SEARCHING;
                        }
                    }
                }
                break;

            case MINING:
                if (mineSkill != null) {
                    mineSkill.tick(client);

                    if (mineSkill.isFinished()) {
                        LOGGER.info("Mining complete. Rescanning area...");

                        isLocked = true;
                        lastMinedPos = targetBlockPos;
                        foundAny = true;

                        // Reset for next search cycle
                        mineSkill = null;
                        moveSkill = null;
                        targetBlockPos = null;
                        currentRadius = 0; // Reset radius for local search
                        state = SearchState.SEARCHING;
                    }
                }
                break;

            case FINISHED:
                break;
        }
    }

    private boolean checkArrival(MinecraftClient client) {
        if (targetBlockPos == null)
            return false;
        double distSq = client.player.getPos().squaredDistanceTo(targetBlockPos.toCenterPos());
        return distSq < 36.0;
    }

    private void startMining(MinecraftClient client) {
        // Verify block still exists
        BlockState s = client.world.getBlockState(targetBlockPos);
        if (!SmartBlockMatcher.matches(s, searchQuery)) {
            LOGGER.warn("Target block changed or vanished before mining: " + targetBlockPos);
            targetBlockPos = null;
            moveSkill = null;
            state = SearchState.SEARCHING; // Just loop back
            return;
        }

        LOGGER.info("Starting vein mine on target: " + targetBlockPos);
        ActionManager.updateCurrentAction("mine_block"); // Update status for Watchdog!

        mineSkill = new MineSkill();
        JsonObject mineParams = new JsonObject();
        mineParams.addProperty("x", targetBlockPos.getX());
        mineParams.addProperty("y", targetBlockPos.getY());
        mineParams.addProperty("z", targetBlockPos.getZ());
        mineSkill.start(mineParams, client);
        state = SearchState.MINING;
    }

    private void performSearchStep(MinecraftClient client) {
        BlockPos searchCenter = (isLocked && lastMinedPos != null) ? lastMinedPos : client.player.getBlockPos();
        int searchLimit = isLocked ? LOCKED_RADIUS : maxRadius;

        int blocksChecked = 0;

        while (currentRadius <= searchLimit && blocksChecked < BLOCKS_PER_TICK) {
            List<BlockPos> matches = scanShell(client, searchCenter, currentRadius);

            // Filter Matches
            matches.removeIf(unreachableBlocks::contains);

            blocksChecked += getShellVolume(currentRadius);

            if (!matches.isEmpty()) {
                // Sort by distance
                // while finishing a vein, nearest means nearest to the rest of the
                // vein: the log above your head is further from you than the foot
                // of the next tree, and that is how Bea used to end up wandering
                Vec3d reference = (isLocked && lastMinedPos != null)
                        ? Vec3d.ofCenter(lastMinedPos)
                        : client.player.getPos();
                matches.sort((b1, b2) -> Double.compare(
                        Vec3d.ofCenter(b1).squaredDistanceTo(reference),
                        Vec3d.ofCenter(b2).squaredDistanceTo(reference)));

                BlockPos bestPos = matches.get(0);
                LOGGER.info("Found " + searchQuery + " at " + bestPos + " (dist: "
                        + Math.sqrt(bestPos.getSquaredDistance(client.player.getPos())) + ")");

                startMovement(client, bestPos);
                return;
            }

            currentRadius++;
        }

        if (currentRadius > searchLimit) {
            String msg = isLocked
                    ? "Feature exhausted (Locked Search)."
                    : "No more valid " + searchQuery + " found within radius " + maxRadius + ".";

            if (isLocked) {
                LOGGER.info(msg + " Unlocking to find more...");
                isLocked = false;
                lastMinedPos = null;
                currentRadius = 0;
                // Don't stop, just continue next tick
                return;
            } else {
                LOGGER.info(msg + " Finished.");
                stop(client);
            }
        }
    }

    private List<BlockPos> scanShell(MinecraftClient client, BlockPos center, int r) {
        List<BlockPos> hits = new java.util.ArrayList<>();
        if (r == 0) {
            if (check(client, center, hits))
                return hits;
            return hits;
        }

        // Optimized Shell Scanner
        int yMin = -r;
        int yMax = r;
        int xMin = -r;
        int xMax = r;
        int zMin = -r;
        int zMax = r;

        // Iterate faces
        // Top/Bottom (XY plane at zMin/zMax? No. XZ plane at yMin/yMax)
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                check(client, center.add(x, yMax, z), hits);
                check(client, center.add(x, yMin, z), hits);
            }
        }

        // Front/Back (XY plane at zMin/zMax)
        // Avoid corners already checked by Top/Bottom (yMin/yMax)
        for (int x = xMin; x <= xMax; x++) {
            for (int y = yMin + 1; y <= yMax - 1; y++) {
                check(client, center.add(x, y, zMax), hits);
                check(client, center.add(x, y, zMin), hits);
            }
        }

        // Left/Right (YZ plane at xMin/xMax)
        // Avoid edges already checked
        for (int y = yMin + 1; y <= yMax - 1; y++) {
            for (int z = zMin + 1; z <= zMax - 1; z++) {
                check(client, center.add(xMax, y, z), hits);
                check(client, center.add(xMin, y, z), hits);
            }
        }

        return hits;
    }

    private boolean check(MinecraftClient client, BlockPos pos, List<BlockPos> hits) {
        // Optimization: Don't getBlockState if outside world height
        if (pos.getY() < client.world.getBottomY() || pos.getY() > client.world.getTopY())
            return false;

        BlockState state = client.world.getBlockState(pos);
        if (state.isAir())
            return false; // Fast fail

        if (SmartBlockMatcher.matches(state, searchQuery)) {
            hits.add(pos);
            return true;
        }
        return false;
    }

    private int getShellVolume(int r) {
        if (r == 0)
            return 1;
        return (int) (24L * r * r + 2);
    }

    private void startMovement(MinecraftClient client, BlockPos target) {
        this.targetBlockPos = target;
        JsonObject moveParams = new JsonObject();
        moveParams.addProperty("x", target.getX() + 0.5);
        moveParams.addProperty("y", target.getY());
        moveParams.addProperty("z", target.getZ() + 0.5);
        moveParams.addProperty("allowPillaring", this.allowPillaring);
        moveParams.addProperty("allowBridging", this.allowBridging);

        ActionManager.updateCurrentAction("move_to"); // Update status!

        moveSkill = new MoveSkill();
        moveSkill.start(moveParams, client);
        state = SearchState.MOVING;
    }

    @Override
    public void stop(MinecraftClient client) {
        if (moveSkill != null)
            moveSkill.stop(client);
        if (mineSkill != null)
            mineSkill.stop(client);

        // Just to be safe, if we stop prematurely, reset action
        // But ActionManager.stop() handles resetting to "idle".

        state = SearchState.FINISHED;
    }

    @Override
    public boolean isFinished() {
        return state == SearchState.FINISHED;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("query", searchQuery);
        json.addProperty("radius_checked", currentRadius);
        json.addProperty("items_found", foundAny);

        int collected = (tracker != null) ? tracker.getCollectedCount() : 0;
        json.addProperty("total_collected", collected);
        json.addProperty("failed_paths", unreachableBlocks.size());
        json.addProperty("message",
                foundAny ? "Collected " + collected + " " + searchQuery : "No reachable resources found");
        return json;
    }

    @Override
    public String getResult() {
        return foundAny ? "SUCCESS" : "FAILURE";
    }
}
