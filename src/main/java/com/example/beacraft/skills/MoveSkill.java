package com.example.beacraft.skills;

import com.example.beacraft.utils.MinecraftWorldOracle;
import com.example.beacraft.utils.PathNode;
import com.example.beacraft.utils.PathOptions;
import com.example.beacraft.utils.PathFollower;
import com.example.beacraft.utils.PathResult;
import com.example.beacraft.utils.ProgressWatch;
import com.example.beacraft.utils.Pathfinder;
import com.example.beacraft.utils.RotationUtils;
import com.google.gson.JsonObject;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public class MoveSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-move");

    private enum State {
        CALCULATING,
        FOLLOWING,
        FINISHED
    }

    private State state = State.CALCULATING;
    private BlockPos targetPos;
    private List<PathNode> currentPath;
    private int pathIndex = 0;

    private Skill currentSubSkill;
    private final ProgressWatch progress = new ProgressWatch(STUCK_TICKS, MIN_PROGRESS);

    private boolean allowPillaring = true;
    private boolean allowBridging = true;

    /** Close enough: the target block itself is often occupied or unstandable. */
    private static final double ARRIVAL_TOLERANCE = 1.5;
    private static final int MAX_REPLANS = 3;
    private static final int STUCK_TICKS = 40;
    /** A tick has to gain this much ground before it counts as progress. */
    private static final double MIN_PROGRESS = 0.25;
    /** Below this the direction to the target is numerically meaningless. */
    private static final double YAW_DEADZONE = 0.15;

    private boolean partialPath = false;
    private int replans = 0;
    private double closestApproach = Double.MAX_VALUE;
    private PathResult.Status lastStatus = PathResult.Status.FAILED;

    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        this.result = "SUCCESS"; // Reset
        this.partialPath = false;
        this.replans = 0;
        this.closestApproach = Double.MAX_VALUE;
        this.lastStatus = PathResult.Status.FAILED;
        if (params.has("x") && params.has("y") && params.has("z")) {
            double x = params.get("x").getAsDouble();
            double y = params.get("y").getAsDouble();
            double z = params.get("z").getAsDouble();
            this.targetPos = new BlockPos((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));

            boolean userAllowedPillaring = params.has("allowPillaring") ? params.get("allowPillaring").getAsBoolean()
                    : true;
            boolean userAllowedBridging = params.has("allowBridging") ? params.get("allowBridging").getAsBoolean()
                    : true;

            // Check Inventory for blocks
            boolean hasBlocks = hasBuildingBlocks(client);
            if (!hasBlocks) {
                if (userAllowedPillaring || userAllowedBridging) {
                    LOGGER.info("Disabling Pillar/Bridge because no building blocks were found in inventory.");
                }
                this.allowPillaring = false;
                this.allowBridging = false;
            } else {
                this.allowPillaring = userAllowedPillaring;
                this.allowBridging = userAllowedBridging;
            }

            this.state = State.CALCULATING;
        } else {
            finished();
        }
    }

    private boolean hasBuildingBlocks(MinecraftClient client) {
        if (client.player == null)
            return false;
        for (int i = 0; i < client.player.getInventory().main.size(); i++) {
            net.minecraft.item.ItemStack stack = client.player.getInventory().main.get(i);
            if (isValidBuildingBlock(stack))
                return true;
        }
        return false;
    }

    private boolean isValidBuildingBlock(net.minecraft.item.ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.item.BlockItem)) {
            return false;
        }

        net.minecraft.item.BlockItem blockItem = (net.minecraft.item.BlockItem) stack.getItem();
        net.minecraft.block.Block block = blockItem.getBlock();
        String id = net.minecraft.registry.Registries.ITEM.getId(stack.getItem()).toString().toLowerCase();

        // 1. Exclude valuable, functional, or decorative blocks (The Blacklist)
        if (id.contains("crafting_table") || id.contains("furnace") || id.contains("chest") ||
                id.contains("barrel") || id.contains("shulker") ||
                id.contains("tnt") || id.contains("bed") || id.contains("torch") || id.contains("lantern") ||
                id.contains("sapling") || id.contains("flower") || id.contains("seed") || id.contains("plant") ||
                id.contains("rail") || id.contains("button") || id.contains("lever") || id.contains("pressure_plate") ||
                id.contains("door") || id.contains("trapdoor") || id.contains("fence_gate") ||
                id.contains("glass") || id.contains("ice") || // Glass/Ice can be tricky/transparent
                id.contains("ore") || id.contains("spawner") || id.contains("command_block") ||
                id.contains("anvil") || id.contains("enchanting_table") || id.contains("brewing_stand") ||
                id.contains("beacon") || id.contains("piston") || id.contains("observer") ||
                id.contains("dispenser") || id.contains("dropper") || id.contains("hopper") ||
                id.contains("carpet") || id.contains("slab") || id.contains("stair")) { // Slabs/Stairs are hard to
                                                                                        // pillar straight with
            return false;
        }

        // 2. Exclude Gravity Blocks (Sand, Gravel, Concrete Powder) - Unsafe for
        // bridging
        if (block instanceof net.minecraft.block.FallingBlock) {
            return false;
        }

        // 3. Check for Solidity/Full Cube status
        // We use the default state.
        // Note: We don't have a world position here, so we check generic properties.
        net.minecraft.block.BlockState state = block.getDefaultState();

        // isOpaque is a decent proxy for "Full Block" in many versions, or check
        // isSolid()
        // In 1.21 Fabric mappings, isSolidBlock(View, Pos) exists.
        // We can try to rely on the fact that non-solid blocks usually fail
        // isOpaqueFullCube or similar.
        // However, a simple heuristic:
        if (!state.isOpaque()) { // If it's transparent (glass, leaves, etc), avoid it to be safe?
            // Leaves are opaque in Fast graphics, transparent in Fancy.
            // Actually, we want to allow Dirt, Stone, Wood.
            // Dirt is opaque. Stone is opaque.
            // Be careful: Glass is not opaque.
            // But we already filtered glass.
            // Let's rely on the specific list of safe materials if we want to be 100% sure,
            // or just check for collision.

            // If a block has no collision, we definitely can't use it.
            // But checking collision requires World context usually.

            // Let's assume the Blacklist + FallingBlock check is 95% enough.
            // But seeds? Wheat seeds place WheatBlock. WheatBlock is NOT opaque.
            // So !state.isOpaque() filters crops nicely.
            return false;
        }

        return true;
    }

    @Override
    public void tick(MinecraftClient client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null)
            return;

        switch (state) {
            case CALCULATING:
                PathOptions options = new PathOptions(true, allowPillaring, allowBridging,
                        PathOptions.DEFAULT_MAX_FALL, PathOptions.DEFAULT_MAX_NODES);
                PathResult plan = Pathfinder.findPath(client.player.getBlockPos(), targetPos,
                        new MinecraftWorldOracle(client), options);
                this.lastStatus = plan.status();
                LOGGER.info("Path to " + targetPos + ": " + plan.status() + ", " + plan.nodes().size()
                        + " steps, " + plan.nodesEvaluated() + " nodes considered");

                if (!plan.isUsable()) {
                    this.result = "FAILURE";
                    finished();
                    return;
                }

                this.partialPath = plan.status() == PathResult.Status.PARTIAL;
                this.currentPath = plan.nodes();
                this.pathIndex = 0;
                this.state = State.FOLLOWING;
                this.progress.reset();
                break;

            case FOLLOWING:
                stepForwardIfArrived(client);
                if (pathIndex >= currentPath.size()) {
                    reachedEndOfPath(client);
                    return;
                }

                PathNode targetNode = currentPath.get(pathIndex);
                if (progress.tick(distanceTo(client, targetNode))) {
                    LOGGER.warn("No ground gained towards " + targetNode.pos + " for "
                            + STUCK_TICKS + " ticks, replanning");
                    stopSubSkill(client);
                    progress.reset();
                    state = State.CALCULATING;
                    return;
                }

                executeNode(targetNode, client);
                break;

            case FINISHED:
                break;
        }
    }

    // ... Keep helper methods ...
    // Implementing explicit fix by copying helper methods to ensure file
    // consistency.

    /**
     * The path ran out. Either we are there, or it was only ever a partial path
     * and the world looks different from here — worth one more look.
     */
    private void reachedEndOfPath(MinecraftClient client) {
        stopSubSkill(client);
        double distance = Math.sqrt(client.player.getBlockPos().getSquaredDistance(targetPos));

        if (distance <= ARRIVAL_TOLERANCE) {
            this.result = "SUCCESS";
            finished();
            return;
        }

        progress.reset();
        boolean closerThanBefore = distance < closestApproach - 1.0;
        if (partialPath && replans < MAX_REPLANS && closerThanBefore) {
            closestApproach = distance;
            replans++;
            LOGGER.info("Partial path ended " + String.format("%.1f", distance)
                    + " blocks out, replanning (" + replans + "/" + MAX_REPLANS + ")");
            state = State.CALCULATING;
            return;
        }

        LOGGER.warn("Stopped " + String.format("%.1f", distance) + " blocks short of " + targetPos);
        this.result = "FAILURE";
        finished();
    }

    /**
     * Tick off every step the body has actually got to, and keep the keys held
     * down when the next step is more of the same.
     */
    private void stepForwardIfArrived(MinecraftClient client) {
        int next = PathFollower.advance(currentPath, pathIndex, client.player.getPos());
        if (next == pathIndex) {
            return;
        }

        PathNode done = currentPath.get(Math.min(next, currentPath.size()) - 1);
        pathIndex = next;
        progress.reset();

        boolean shouldStop = true;
        if (pathIndex < currentPath.size()) {
            PathNode nextNode = currentPath.get(pathIndex);
            if (currentSubSkill instanceof BridgeSkill && nextNode.action == PathNode.ActionType.BRIDGE) {
                shouldStop = false;
            }
            if (isPlainMovement(done.action) && isPlainMovement(nextNode.action)) {
                shouldStop = false; // do not let go of the keys just to press them again
            }
        }
        if (shouldStop) {
            stopSubSkill(client);
        }
    }

    private static boolean isPlainMovement(PathNode.ActionType action) {
        return action == PathNode.ActionType.WALK
                || action == PathNode.ActionType.JUMP
                || action == PathNode.ActionType.FALL;
    }

    private static double distanceTo(MinecraftClient client, PathNode node) {
        return client.player.getPos().distanceTo(
                new Vec3d(node.pos.getX() + 0.5, node.pos.getY(), node.pos.getZ() + 0.5));
    }

    private void executeNode(PathNode node, MinecraftClient client) {
        BlockPos currentPos = client.player.getBlockPos();

        switch (node.action) {
            case WALK:
            case JUMP:
            case FALL:
                simpleMoveTo(node.pos, client);
                break;

            case BRIDGE:
            case PLACE:
                if (currentSubSkill == null) {
                    Direction dir = Direction.NORTH;
                    if (node.pos.getZ() > currentPos.getZ())
                        dir = Direction.SOUTH;
                    if (node.pos.getX() > currentPos.getX())
                        dir = Direction.EAST;
                    if (node.pos.getX() < currentPos.getX())
                        dir = Direction.WEST;

                    // Lookahead: How many blocks in this direction?
                    int count = 1;
                    for (int i = pathIndex + 1; i < currentPath.size(); i++) {
                        PathNode next = currentPath.get(i);
                        if (next.action == PathNode.ActionType.BRIDGE) {
                            // Verify direction matches
                            BlockPos prev = currentPath.get(i - 1).pos;
                            BlockPos curr = next.pos;
                            boolean sameDir = false;
                            if (dir == Direction.NORTH && curr.equals(prev.north()))
                                sameDir = true;
                            if (dir == Direction.SOUTH && curr.equals(prev.south()))
                                sameDir = true;
                            if (dir == Direction.EAST && curr.equals(prev.east()))
                                sameDir = true;
                            if (dir == Direction.WEST && curr.equals(prev.west()))
                                sameDir = true;

                            if (sameDir) {
                                count++;
                            } else {
                                break;
                            }
                        } else {
                            break;
                        }
                    }

                    LOGGER.info("Starting Continuous Bridge (" + dir + ") for " + count + " blocks");
                    currentSubSkill = new BridgeSkill();

                    JsonObject p = new JsonObject();
                    p.addProperty("direction", dir.name());
                    p.addProperty("count", count);
                    currentSubSkill.start(p, client);
                }
                currentSubSkill.tick(client);
                if (currentSubSkill.isFinished())
                    stopSubSkill(client);
                break;

            case MINE:
            case MINE_DOWN:
                if (currentSubSkill == null) {
                    // Check Feet
                    if (isSolid(node.pos, client)) {
                        LOGGER.info("Mining feet block: " + node.pos);
                        startMine(node.pos, client);
                        return;
                    }
                    // Check Head
                    if (isSolid(node.pos.up(), client)) {
                        LOGGER.info("Mining head block: " + node.pos.up());
                        startMine(node.pos.up(), client);
                        return;
                    }
                    // If both clear, WALK to it!
                    simpleMoveTo(node.pos, client);
                } else {
                    currentSubSkill.tick(client);
                    if (currentSubSkill.isFinished()) {
                        stopSubSkill(client); // Will loop back to check next block
                    }
                }
                break;

            case PILLAR:
                if (currentSubSkill == null) {
                    LOGGER.info("Starting Pillar...");
                    currentSubSkill = new PillarSkill();
                    JsonObject p = new JsonObject();
                    p.addProperty("height", 1);
                    currentSubSkill.start(p, client);
                }
                currentSubSkill.tick(client);
                break;
        }
    }

    private void startMine(BlockPos pos, MinecraftClient client) {
        currentSubSkill = new MineSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", pos.getX());
        p.addProperty("y", pos.getY());
        p.addProperty("z", pos.getZ());
        currentSubSkill.start(p, client);
    }

    private boolean isSolid(BlockPos pos, MinecraftClient client) {
        BlockState s = client.world.getBlockState(pos);
        return !s.getCollisionShape(client.world, pos).isEmpty();
    }

    private void simpleMoveTo(BlockPos target, MinecraftClient client) {
        Vec3d targetVec = new Vec3d(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        Vec3d playerPos = client.player.getPos();

        // Calculate Yaw
        double distX = targetVec.x - playerPos.x;
        double distZ = targetVec.z - playerPos.z;

        // Standing on the spot the target is: the angle to it swings wildly from
        // one tick to the next, which used to flip the walk key on and off and
        // rock the body in place. Hold the heading and keep going.
        if (distX * distX + distZ * distZ < YAW_DEADZONE * YAW_DEADZONE) {
            client.options.forwardKey.setPressed(true);
            client.options.sprintKey.setPressed(false);
            return;
        }

        float targetYaw = (float) (Math.toDegrees(Math.atan2(distZ, distX)) - 90);

        // Smooth rotation for more natural movement
        float currentYaw = client.player.getYaw();
        // Slower smooth for natural feel (was 20.0f, now 12.0f)
        float newYaw = RotationUtils.smoothAngle(currentYaw, targetYaw, 12.0f);
        client.player.setYaw(newYaw);

        // Calculate Pitch - Look parallel to the ground (eye level) for walking
        // targetVec.y is floor level. We want to look at eye level relative to that
        // floor.
        double targetEyeY = targetVec.y + client.player.getEyeHeight(client.player.getPose());
        double currentEyeY = playerPos.y + client.player.getEyeHeight(client.player.getPose());

        double distY = targetEyeY - currentEyeY;
        double distHorizontal = Math.sqrt(distX * distX + distZ * distZ);

        float targetPitch = (float) -Math.toDegrees(Math.atan2(distY, distHorizontal));

        // Refined Clamping:
        if (Math.abs(distY) < 1.2) {
            targetPitch = 0.0f; // Look straight horizon
        }

        // Add vertical noise to pitch to break "perfect horizontal line"
        // Slightly different frequency than Yaw noise
        long time = System.currentTimeMillis();
        // Base sway (Breathing)
        float noisePitch = (float) Math.sin(time / 1500.0) * 3.5f;
        // Faster ripple (Imperfection during turns)
        noisePitch += (float) Math.cos(time / 400.0) * 2.0f;

        targetPitch += noisePitch;

        float currentPitch = client.player.getPitch();
        float newPitch = RotationUtils.smoothAngle(currentPitch, targetPitch, 12.0f);
        client.player.setPitch(newPitch);

        float diff = Math.abs(net.minecraft.util.math.MathHelper.wrapDegrees(targetYaw - currentYaw));

        // Fix: Reduce tolerance to 45 degrees. 90 degrees caused spiraling/orbiting.
        if (diff < 45.0f) {
            client.options.forwardKey.setPressed(true);

            // Sprint if path is straight and distance is decent (> 5 blocks)
            // This prevents "jittery" sprinting for short corrections
            if (distHorizontal > 5.0) {
                client.options.sprintKey.setPressed(true);
            } else {
                client.options.sprintKey.setPressed(false);
            }
        } else {
            // We are turning around, stop walking to pivot faster/safely
            client.options.forwardKey.setPressed(false);
            client.options.sprintKey.setPressed(false);
        }

        if (client.player.horizontalCollision && client.player.isOnGround()) {
            client.options.jumpKey.setPressed(true);
        } else {
            client.options.jumpKey.setPressed(false);
        }

        // SWIMMING LOGIC
        // If in water, we need to SWIM.
        if (client.player.isTouchingWater()) {
            client.options.sprintKey.setPressed(true); // Sprint to swim fast

            // If target is above us or at same level, hold jump to Surface/Swim Up
            // Blocks are usually at integer coords.
            // targetVec.y is floor of the target block.
            // client.player.getY() is feet position.
            // If we are at Y=62 and target is Y=63 (surface), jump.
            // If we are at Y=62 and target is Y=60 (deep), don't jump.
            if (targetVec.y >= client.player.getY() - 0.5) {
                client.options.jumpKey.setPressed(true);
            } else {
                client.options.jumpKey.setPressed(false); // Dive
            }
        }
    }

    private void stopSubSkill(MinecraftClient client) {
        if (currentSubSkill != null) {
            currentSubSkill.stop(client);
            currentSubSkill = null;
        }
        client.options.forwardKey.setPressed(false);
        client.options.jumpKey.setPressed(false);
    }

    private void finished() {
        state = State.FINISHED;
        LOGGER.info("Smart Move action finished. Result: " + result);
    }

    @Override
    public void stop(MinecraftClient client) {
        stopSubSkill(client);
        finished();
    }

    @Override
    public boolean isFinished() {
        return state == State.FINISHED;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        if (targetPos != null) {
            json.addProperty("target_x", targetPos.getX());
            json.addProperty("target_y", targetPos.getY());
            json.addProperty("target_z", targetPos.getZ());
        }
        json.addProperty("path_length", (currentPath != null) ? currentPath.size() : 0);
        json.addProperty("path_status", lastStatus.name());
        json.addProperty("replans", replans);
        json.addProperty("message", describeOutcome());
        return json;
    }

    private String describeOutcome() {
        if ("SUCCESS".equals(result)) {
            return "Arrived at " + targetPos + ".";
        }
        return switch (lastStatus) {
            case FAILED -> "No route at all towards " + targetPos + ": walled in, or every way there is lethal.";
            case PARTIAL -> "Could not reach " + targetPos + "; got as close as the terrain allows.";
            case COMPLETE -> "Had a route to " + targetPos + " but could not walk it to the end.";
        };
    }

    @Override
    public String getResult() {
        return result;
    }
}
