package com.example.beacraft.skills;

import net.minecraft.core.registries.BuiltInRegistries;
import com.example.beacraft.utils.PathNode;
import com.example.beacraft.utils.PathOptions;
import com.example.beacraft.utils.LookController;
import com.example.beacraft.utils.PathFollower;
import com.example.beacraft.utils.PathPlanner;
import com.example.beacraft.utils.PathResult;
import com.example.beacraft.utils.ProgressWatch;
import com.example.beacraft.utils.Planners;
import com.example.beacraft.utils.RotationUtils;
import com.google.gson.JsonObject;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

public class MoveSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-move");

    private enum State {
        CALCULATING,
        FOLLOWING,
        /** Baritone is doing the walking; we keep our hands off the keys. */
        HANDED_OVER,
        /** Stepping aside to get unstuck, then planning again. */
        NUDGING,
        /** There: waiting for the server to say the doors she shut are shut. */
        SHUTTING,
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
    private boolean allowMining = true;
    // how close counts as there; up to the arrival tolerance it only forgives, beyond it the plan aims there
    private double range;
    private boolean mayNudge = true;
    // this plan still has its first try, the one that breaks nothing
    private boolean gentleFirst = true;
    private final java.util.Set<BlockPos> doorsOpened = new java.util.HashSet<>();
    // opened by her and still open: shut once she is through, or mobs walk into someone's house at night
    private final java.util.Set<BlockPos> doorsToShut = new java.util.LinkedHashSet<>();
    private final java.util.Set<BlockPos> doorsShut = new java.util.HashSet<>();
    // shut at the end of the walk, each with the clicks it has had: the server's answer decides
    private final java.util.Map<BlockPos, Integer> shutting = new java.util.LinkedHashMap<>();
    private int shutWait = 0;
    // ticks the server gets to answer a click on a door, and clicks before a door is left as it is
    private static final int SHUT_ANSWER_TICKS = 40;
    private static final int SHUT_CLICKS = 2;
    private int doorWait = 0;
    private boolean nudged = false;
    private BlockPos nudgedAt;
    private final List<String> log = new java.util.ArrayList<>();
    private MoveAwaySkill nudger;

    /** Close enough: the target block itself is often occupied or unstandable. */
    private static final double ARRIVAL_TOLERANCE = 1.5;
    private static final int MAX_REPLANS = 3;
    private static final int STUCK_TICKS = 40;
    // a fresh plan that still gains no ground this many times over: walled in, not unlucky
    private static final int MAX_STALLS = 4;
    /** A tick has to gain this much ground before it counts as progress. */
    private static final double MIN_PROGRESS = 0.25;
    /** Degrees per tick the head may turn. Matches the walk we drive ourselves. */
    private static final float LOOK_SPEED = 12.0f;
    // the path that breaks nothing only has to be found nearby: a wall with a door, a gap round a fence
    private static final int GENTLE_NODES = 5_000;
    // ticks after a click on a door before it may be clicked again: a second click shuts it
    private static final int DOOR_CLICK_TICKS = 10;
    private static final double MAX_RANGE = 32.0;

    /** A walk that is itself the step aside: it must not step aside again. */
    public MoveSkill withoutNudge() {
        mayNudge = false;
        return this;
    }

    private boolean partialPath = false;
    private int replans = 0;
    private int stalls = 0;
    // stalls per step, across plans: a fresh plan that gets one step further and stops at the same
    // one again used to reset the count, and the walk went round that loop until the watchdog ended it
    private final java.util.Map<BlockPos, Integer> stallsAt = new java.util.HashMap<>();
    private boolean stuck = false;
    private double closestApproach = Double.MAX_VALUE;
    private PathResult.Status lastStatus = PathResult.Status.FAILED;
    private PathPlanner planner;
    private boolean planRequested = false;
    private long planStarted;

    private String result = "SUCCESS";
    private boolean stoppedEarly = false;
    private double lastDistance = -1;

    @Override
    public void start(JsonObject params, Minecraft client) {
        this.result = "SUCCESS"; // Reset
        this.stoppedEarly = false;
        this.lastDistance = -1;
        this.partialPath = false;
        this.replans = 0;
        this.stalls = 0;
        this.stuck = false;
        this.closestApproach = Double.MAX_VALUE;
        this.lastStatus = PathResult.Status.FAILED;
        this.planRequested = false;
        if (params.has("x") && params.has("y") && params.has("z")) {
            double x = params.get("x").getAsDouble();
            double y = params.get("y").getAsDouble();
            double z = params.get("z").getAsDouble();
            this.targetPos = new BlockPos((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
            this.range = params.has("range") ? Math.max(0.0, Math.min(MAX_RANGE, params.get("range").getAsDouble()))
                    : 0.0;

            boolean userAllowedPillaring = params.has("allowPillaring") ? params.get("allowPillaring").getAsBoolean()
                    : true;
            boolean userAllowedBridging = params.has("allowBridging") ? params.get("allowBridging").getAsBoolean()
                    : true;
            // the placer walks without digging: a path through the build would take it apart
            this.allowMining = !params.has("allowMining") || params.get("allowMining").getAsBoolean();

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

    private boolean hasBuildingBlocks(Minecraft client) {
        if (client.player == null)
            return false;
        for (int i = 0; i < client.player.getInventory().getContainerSize(); i++) {
            net.minecraft.world.item.ItemStack stack = client.player.getInventory().getItem(i);
            if (isValidBuildingBlock(stack))
                return true;
        }
        return false;
    }

    private boolean isValidBuildingBlock(net.minecraft.world.item.ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.BlockItem)) {
            return false;
        }

        net.minecraft.world.item.BlockItem blockItem = (net.minecraft.world.item.BlockItem) stack.getItem();
        net.minecraft.world.level.block.Block block = blockItem.getBlock();
        String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().toLowerCase();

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
        if (block instanceof net.minecraft.world.level.block.FallingBlock) {
            return false;
        }

        // 3. Check for Solidity/Full Cube status
        // We use the default state.
        // Note: We don't have a world position here, so we check generic properties.
        net.minecraft.world.level.block.state.BlockState state = block.defaultBlockState();

        // isOpaque is a decent proxy for "Full Block" in many versions, or check
        // isSolid()
        // In 1.21 Fabric mappings, isSolidBlock(View, Pos) exists.
        // We can try to rely on the fact that non-solid blocks usually fail
        // isOpaqueFullCube or similar.
        // However, a simple heuristic:
        if (!state.canOcclude()) { // If it's transparent (glass, leaves, etc), avoid it to be safe?
            // Leaves are opaque in Fast graphics, transparent in Fancy.
            // Actually, we want to allow Dirt, Stone, Wood.
            // Dirt is opaque. Stone is opaque.
            // Be careful: Glass is not opaque.
            // But we already filtered glass.
            // Let's rely on the specific list of safe materials if we want to be 100% sure,
            // or just check for collision.

            // If a block has no collision, we definitely can't use it.
            // But checking collision requires Level context usually.

            // Let's assume the Blacklist + FallingBlock check is 95% enough.
            // But seeds? Wheat seeds place WheatBlock. WheatBlock is NOT opaque.
            // So !state.canOcclude() filters crops nicely.
            return false;
        }

        return true;
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null)
            return;

        switch (state) {
            case CALCULATING:
                boolean gentle = allowMining && gentleFirst;
                if (!planRequested) {
                    PathOptions options = new PathOptions(allowMining, allowPillaring, allowBridging,
                            PathOptions.DEFAULT_MAX_FALL, PathOptions.DEFAULT_MAX_NODES);
                    if (gentle) {
                        // a way round that breaks nothing first; digging only when there is none nearby
                        options = options.withMining(false).withMaxNodes(GENTLE_NODES);
                    }
                    planner = Planners.forClient(client);
                    planStarted = System.nanoTime();
                    // a small range only forgives the arrival: aiming at "next to it" left her in the doorway
                    planner.request(client.player.blockPosition(), targetPos, range > ARRIVAL_TOLERANCE ? range : 0.0,
                            options);
                    planRequested = true;
                }

                PathResult plan = planner.poll();
                if (plan == null) {
                    return; // still being worked out; Baritone takes a few ticks
                }
                planRequested = false;
                LOGGER.info("Path to " + targetPos + " via " + planner.name() + (gentle ? " (breaking nothing)" : "")
                        + ": " + plan.status() + ", " + plan.nodes().size() + " steps, " + plan.nodesEvaluated()
                        + " nodes considered, " + com.example.beacraft.utils.Fmt.num((System.nanoTime() - planStarted)
                        / 1e6) + " ms");
                if (gentle) {
                    gentleFirst = false;
                    if (plan.status() != PathResult.Status.COMPLETE) {
                        return; // next tick asks again, allowed to dig
                    }
                }
                this.lastStatus = plan.status();

                if (!plan.isUsable()) {
                    this.result = "FAILURE";
                    finished();
                    return;
                }

                this.partialPath = plan.status() == PathResult.Status.PARTIAL;
                this.currentPath = plan.nodes();
                this.pathIndex = 0;
                this.state = planner.walksByItself() ? State.HANDED_OVER : State.FOLLOWING;
                if (state == State.HANDED_OVER) {
                    // Baritone opens doors itself; these are the ones to report if they end up open
                    for (PathNode n : currentPath) {
                        BlockPos door = n.action == PathNode.ActionType.OPEN ? closedDoor(n.pos, client) : null;
                        if (door != null) {
                            doorsShut.add(door);
                        }
                    }
                }
                this.progress.reset();
                break;

            case FOLLOWING:
                lastDistance = Math.sqrt(client.player.blockPosition().distSqr(targetPos));
                stepForwardIfArrived(client);
                if (pathIndex >= currentPath.size()) {
                    reachedEndOfPath(client);
                    return;
                }

                PathNode targetNode = currentPath.get(pathIndex);
                if (doorWait > 0) {
                    doorWait--;
                } else {
                    shutDoorsBehind(client, false);
                }
                if (progress.tick(distanceTo(client, targetNode))) {
                    stopSubSkill(client);
                    if (openDoorNearby(client)) {
                        // a door she walked into: open it and try the same step again
                        progress.reset();
                        return;
                    }
                    stalls++;
                    stalls = Math.max(stalls, stallsAt.merge(targetNode.pos, 1, Integer::sum));
                    if (stalls >= MAX_STALLS && nudge(client)) {
                        // once, before giving up: a few steps aside and a fresh plan
                        LOGGER.warn("No ground gained towards " + targetNode.pos + " after " + stalls
                                + " fresh plans; stepping aside first");
                        stalls = 0;
                        stallsAt.clear();
                        return;
                    }
                    if (stalls >= MAX_STALLS) {
                        LOGGER.warn("No ground gained towards " + targetNode.pos + " after " + stalls
                                + " fresh plans; giving up");
                        stuck = true;
                        this.result = "FAILURE";
                        finished();
                        return;
                    }
                    LOGGER.warn("No ground gained towards " + targetNode.pos + " for "
                            + STUCK_TICKS + " ticks, replanning (" + stalls + "/" + MAX_STALLS + ")");
                    progress.reset();
                    replan();
                    return;
                }

                executeNode(targetNode, client);
                break;

            case HANDED_OVER:
                if (planner.stillWalking()) {
                    faceDirectionOfTravel(client);
                    return;
                }
                for (BlockPos door : doorsShut) {
                    if (closedDoor(door, client) == null && doorsOpened.add(door)) {
                        doorsToShut.add(door);
                        log.add("opened the " + com.example.beacraft.utils.Hands.id(client.level.getBlockState(door))
                                + " at " + com.example.beacraft.utils.Fmt.pos(door));
                    }
                }
                doorsShut.clear();
                reachedEndOfPath(client);
                break;

            case NUDGING:
                nudger.tick(client);
                if (nudger.isFinished()) {
                    nudger = null;
                    progress.reset();
                    replan();
                }
                break;

            case SHUTTING:
                checkShut(client);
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
    private void reachedEndOfPath(Minecraft client) {
        stopSubSkill(client);
        shutDoorsBehind(client, true);
        double distance = Math.sqrt(client.player.blockPosition().distSqr(targetPos));
        lastDistance = distance;
        LOGGER.info("Path ended at " + client.player.position() + " (" + pathIndex + "/"
                + (currentPath != null ? currentPath.size() : 0) + " steps"
                + (currentPath != null && !currentPath.isEmpty() ? ", last " + currentPath.get(currentPath.size() - 1).pos
                        + " " + currentPath.get(currentPath.size() - 1).action : "") + "), "
                + com.example.beacraft.utils.Fmt.num(distance) + " from " + targetPos);

        if (distance <= Math.max(range, ARRIVAL_TOLERANCE)) {
            this.result = "SUCCESS";
            finishAfterDoors();
            return;
        }

        progress.reset();
        boolean closerThanBefore = distance < closestApproach - 1.0;
        if (partialPath && replans < MAX_REPLANS && closerThanBefore) {
            closestApproach = distance;
            replans++;
            LOGGER.info("Partial path ended " + com.example.beacraft.utils.Fmt.num(distance)
                    + " blocks out, replanning (" + replans + "/" + MAX_REPLANS + ")");
            replan();
            return;
        }

        // a route that was there all along but could not be walked: worth one step aside
        if (lastStatus == PathResult.Status.COMPLETE && nudge(client)) {
            LOGGER.warn("Stopped " + com.example.beacraft.utils.Fmt.num(distance) + " blocks short of " + targetPos
                    + "; stepping aside first");
            return;
        }
        LOGGER.warn("Stopped " + com.example.beacraft.utils.Fmt.num(distance) + " blocks short of " + targetPos);
        this.result = "FAILURE";
        finishAfterDoors();
    }

    /**
     * Baritone moves with {@code freeLook} on and never turns the head, so
     * without this Bea walks backwards down the path with her face pointing the
     * wrong way. The body is Baritone's; the head stays ours.
     */
    private void faceDirectionOfTravel(Minecraft client) {
        Vec3 motion = client.player.getDeltaMovement();
        float steered = LookController.steerYaw(client.player.getYRot(), motion.x, motion.z, LOOK_SPEED);
        if (steered == client.player.getYRot()) {
            return; // not travelling: whoever is mining or placing owns the rotation
        }
        client.player.setYRot(steered);

        long time = System.currentTimeMillis();
        float breathing = (float) Math.sin(time / 1500.0) * 3.5f + (float) Math.cos(time / 400.0) * 2.0f;
        client.player.setXRot(RotationUtils.smoothAngle(client.player.getXRot(), breathing, LOOK_SPEED));
    }

    /**
     * Tick off every step the body has actually got to, and keep the keys held
     * down when the next step is more of the same.
     */
    private void stepForwardIfArrived(Minecraft client) {
        int next = PathFollower.advance(currentPath, pathIndex, client.player.position(), client.player.onGround());
        if (next == pathIndex) {
            return;
        }

        PathNode done = currentPath.get(Math.min(next, currentPath.size()) - 1);
        pathIndex = next;
        stalls = 0;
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

    private static double distanceTo(Minecraft client, PathNode node) {
        return client.player.position().distanceTo(
                new Vec3(node.pos.getX() + 0.5, node.pos.getY(), node.pos.getZ() + 0.5));
    }

    private void executeNode(PathNode node, Minecraft client) {
        BlockPos currentPos = client.player.blockPosition();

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

            case OPEN:
                openDoor(node.pos, client);
                simpleMoveTo(node.pos, client);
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
                    if (isSolid(node.pos.above(), client)) {
                        LOGGER.info("Mining head block: " + node.pos.above());
                        startMine(node.pos.above(), client);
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

    private void replan() {
        state = State.CALCULATING;
        planRequested = false;
        gentleFirst = true;
    }

    /**
     * Take a few steps aside and plan again: what the stuck watchdog asks for
     * once before it gives up on the walk.
     *
     * @return false when it already did, or there is no walk to get back to
     */
    public boolean nudge(Minecraft client) {
        if (nudged || !mayNudge || state == State.FINISHED) {
            return false;
        }
        nudged = true;
        stopSubSkill(client);
        if (planner != null) {
            planner.cancel();
        }
        planRequested = false;
        nudgedAt = client.player.blockPosition();
        nudger = new MoveAwaySkill();
        JsonObject p = new JsonObject();
        p.addProperty("distance", 3);
        // away from the step she could not take, not onwards into it
        BlockPos blocked = currentPath != null && pathIndex < currentPath.size() ? currentPath.get(pathIndex).pos
                : targetPos;
        p.addProperty("from_x", blocked.getX() + 0.5);
        p.addProperty("from_z", blocked.getZ() + 0.5);
        log.add("stuck at " + com.example.beacraft.utils.Fmt.pos(nudgedAt) + " short of "
                + com.example.beacraft.utils.Fmt.pos(blocked) + ": stepped aside and planned again");
        nudger.start(p, client);
        state = State.NUDGING;
        return true;
    }

    // --- doors --------------------------------------------------------------------

    /** The door or gate in this cell (or the one above it), if it is shut and a hand opens it. */
    private static BlockPos closedDoor(BlockPos feet, Minecraft client) {
        for (BlockPos p : new BlockPos[] { feet, feet.above() }) {
            BlockState s = client.level.getBlockState(p);
            if (s.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door && door.type().canOpenByHand()
                    && !s.getValue(net.minecraft.world.level.block.DoorBlock.OPEN)) {
                return p;
            }
            if (s.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock
                    && !s.getValue(net.minecraft.world.level.block.FenceGateBlock.OPEN)) {
                return p;
            }
        }
        return null;
    }

    private boolean openDoor(BlockPos feet, Minecraft client) {
        BlockPos door = closedDoor(feet, client);
        if (door == null || doorWait > 0 || !client.player.isWithinBlockInteractionRange(door, 0.0)) {
            return false;
        }
        click(door, client);
        if (doorsOpened.add(door)) {
            log.add("opened the " + com.example.beacraft.utils.Hands.id(client.level.getBlockState(door)) + " at "
                    + com.example.beacraft.utils.Fmt.pos(door));
        }
        doorsToShut.add(door);
        doorWait = DOOR_CLICK_TICKS;
        LOGGER.info("Opened the door at " + door);
        return true;
    }

    /**
     * Shut the doors she opened once she is through: two blocks past one, with
     * the rest of the path not going back through it. At the end of the walk
     * every one still in reach is shut; one out of reach is said to be left open.
     */
    private void shutDoorsBehind(Minecraft client, boolean walkOver) {
        java.util.Iterator<BlockPos> it = doorsToShut.iterator();
        while (it.hasNext()) {
            BlockPos door = it.next();
            if (!isOpenDoor(door, client)) {
                it.remove(); // someone else shut it, or it is gone
                continue;
            }
            if (inBody(door, client) || !walkOver && (stillOnPath(door) || client.player.position()
                    .distanceTo(Vec3.atBottomCenterOf(door)) < 2.0)) {
                continue;
            }
            if (!client.player.isWithinBlockInteractionRange(door, 0.0)) {
                if (walkOver) {
                    it.remove();
                    log.add("left the " + com.example.beacraft.utils.Hands.id(client.level.getBlockState(door)) + " at "
                            + com.example.beacraft.utils.Fmt.pos(door) + " open: out of reach");
                }
                continue;
            }
            click(door, client);
            it.remove();
            if (walkOver) {
                shutting.put(door, 1);
            }
            log.add("shut the " + com.example.beacraft.utils.Hands.id(client.level.getBlockState(door)) + " at "
                    + com.example.beacraft.utils.Fmt.pos(door) + " behind her");
            doorWait = DOOR_CLICK_TICKS;
            if (!walkOver) {
                return; // one door a tick while walking: the head turns to it
            }
        }
    }

    /** Done walking; the doors she shut at the end still have to be seen shut by the server. */
    private void finishAfterDoors() {
        if (shutting.isEmpty()) {
            finished();
            return;
        }
        if (planner != null) {
            planner.cancel();
        }
        shutWait = 0;
        state = State.SHUTTING;
    }

    /**
     * A click shuts a door on the client at once; the server's answer says
     * whether it is shut. One that is still open gets one more click; after
     * that it is said to be left open.
     */
    private void checkShut(Minecraft client) {
        java.util.Iterator<java.util.Map.Entry<BlockPos, Integer>> it = shutting.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<BlockPos, Integer> e = it.next();
            BlockPos door = e.getKey();
            if (!com.example.beacraft.utils.ServerTruth.settled(client.level, door) && ++shutWait < SHUT_ANSWER_TICKS) {
                return;
            }
            if (!isOpenDoor(door, client)) {
                it.remove();
                continue;
            }
            if (e.getValue() < SHUT_CLICKS && client.player.isWithinBlockInteractionRange(door, 0.0)
                    && !inBody(door, client)) {
                click(door, client);
                e.setValue(e.getValue() + 1);
                shutWait = 0;
                return;
            }
            it.remove();
            log.add("left the " + com.example.beacraft.utils.Hands.id(client.level.getBlockState(door)) + " at "
                    + com.example.beacraft.utils.Fmt.pos(door) + " open: it would not stay shut");
        }
        finished();
    }

    private static boolean isOpenDoor(BlockPos p, Minecraft client) {
        BlockState s = client.level.getBlockState(p);
        if (s.getBlock() instanceof net.minecraft.world.level.block.DoorBlock door && door.type().canOpenByHand()) {
            return s.getValue(net.minecraft.world.level.block.DoorBlock.OPEN);
        }
        return s.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock
                && s.getValue(net.minecraft.world.level.block.FenceGateBlock.OPEN);
    }

    // a door's two halves: standing in either one, shutting it would push her out
    private static boolean inBody(BlockPos door, Minecraft client) {
        net.minecraft.world.phys.AABB body = client.player.getBoundingBox();
        return body.intersects(new net.minecraft.world.phys.AABB(door))
                || body.intersects(new net.minecraft.world.phys.AABB(door.above()))
                || body.intersects(new net.minecraft.world.phys.AABB(door.below()));
    }

    private boolean stillOnPath(BlockPos door) {
        if (currentPath == null) {
            return false;
        }
        for (int i = pathIndex; i < currentPath.size(); i++) {
            BlockPos feet = currentPath.get(i).pos;
            if (feet.equals(door) || feet.above().equals(door)) {
                return true;
            }
        }
        return false;
    }

    private void click(BlockPos door, Minecraft client) {
        Vec3 eyes = client.player.getEyePosition();
        Vec3 centre = Vec3.atCenterOf(door);
        Direction face = Direction.getApproximateNearest(eyes.x - centre.x, eyes.y - centre.y, eyes.z - centre.z);
        client.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, centre);
        // crouched, the click would place what she holds instead of working the door
        client.options.keyShift.setDown(false);
        client.gameMode.useItemOn(client.player, net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.phys.BlockHitResult(centre, face, door, false));
        client.player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
    }

    /** Stuck against a shut door or gate she can reach: open the nearest one. */
    private boolean openDoorNearby(Minecraft client) {
        BlockPos feet = client.player.blockPosition();
        BlockPos best = null;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                BlockPos cell = feet.offset(dx, 0, dz);
                if (closedDoor(cell, client) != null && (best == null || cell.distSqr(feet) < best.distSqr(feet))) {
                    best = cell;
                }
            }
        }
        return best != null && openDoor(best, client);
    }

    public java.util.Set<BlockPos> doorsOpened() {
        return doorsOpened;
    }

    private void startMine(BlockPos pos, Minecraft client) {
        currentSubSkill = new MineSkill();
        JsonObject p = new JsonObject();
        p.addProperty("x", pos.getX());
        p.addProperty("y", pos.getY());
        p.addProperty("z", pos.getZ());
        // only the block in the path: a log in the way used to fell the whole tree
        p.addProperty("vein", false);
        p.addProperty("pickup", false);
        currentSubSkill.start(p, client);
    }

    private boolean isSolid(BlockPos pos, Minecraft client) {
        BlockState s = client.level.getBlockState(pos);
        return !s.getCollisionShape(client.level, pos).isEmpty();
    }

    /** Below this the direction to the target is numerically meaningless. */
    private static final double YAW_DEADZONE = 0.15;

    private void simpleMoveTo(BlockPos target, Minecraft client) {
        Vec3 targetVec = new Vec3(target.getX() + 0.5, target.getY(), target.getZ() + 0.5);
        Vec3 playerPos = client.player.position();

        // Calculate Yaw
        double distX = targetVec.x - playerPos.x;
        double distZ = targetVec.z - playerPos.z;

        // Standing on the spot the target is: the angle to it swings wildly from
        // one tick to the next, which used to flip the walk key on and off and
        // rock the body in place. Hold the heading and keep going.
        if (distX * distX + distZ * distZ < YAW_DEADZONE * YAW_DEADZONE) {
            client.options.keyUp.setDown(true);
            client.options.keySprint.setDown(false);
            return;
        }

        float targetYaw = (float) (Math.toDegrees(Math.atan2(distZ, distX)) - 90);

        // Smooth rotation for more natural movement
        float currentYaw = client.player.getYRot();
        // Slower smooth for natural feel (was 20.0f, now 12.0f)
        float newYaw = RotationUtils.smoothAngle(currentYaw, targetYaw, 12.0f);
        client.player.setYRot(newYaw);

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

        float currentPitch = client.player.getXRot();
        float newPitch = RotationUtils.smoothAngle(currentPitch, targetPitch, 12.0f);
        client.player.setXRot(newPitch);

        float diff = Math.abs(net.minecraft.util.Mth.wrapDegrees(targetYaw - currentYaw));

        // Fix: Reduce tolerance to 45 degrees. 90 degrees caused spiraling/orbiting.
        if (diff < 45.0f) {
            client.options.keyUp.setDown(true);

            // Sprint if path is straight and distance is decent (> 5 blocks)
            // This prevents "jittery" sprinting for short corrections
            if (distHorizontal > 5.0) {
                client.options.keySprint.setDown(true);
            } else {
                client.options.keySprint.setDown(false);
            }
        } else {
            // We are turning around, stop walking to pivot faster/safely
            client.options.keyUp.setDown(false);
            client.options.keySprint.setDown(false);
        }

        if (client.player.horizontalCollision && client.player.onGround()) {
            client.options.keyJump.setDown(true);
        } else {
            client.options.keyJump.setDown(false);
        }

        // SWIMMING LOGIC
        // If in water, we need to SWIM.
        if (client.player.isInWater()) {
            client.options.keySprint.setDown(true); // Sprint to swim fast

            // If target is above us or at same level, hold jump to Surface/Swim Up
            // Blocks are usually at integer coords.
            // targetVec.y is floor of the target block.
            // client.player.getY() is feet position.
            // If we are at Y=62 and target is Y=63 (surface), jump.
            // If we are at Y=62 and target is Y=60 (deep), don't jump.
            if (targetVec.y >= client.player.getY() - 0.5) {
                client.options.keyJump.setDown(true);
            } else {
                client.options.keyJump.setDown(false); // Dive
            }
        }
    }

    private void stopSubSkill(Minecraft client) {
        if (currentSubSkill != null) {
            currentSubSkill.stop(client);
            currentSubSkill = null;
        }
        client.options.keyUp.setDown(false);
        client.options.keyJump.setDown(false);
        // a sprint key left down makes the next step anyone takes a sprint
        client.options.keySprint.setDown(false);
    }

    private void finished() {
        if (state != State.FINISHED && planner != null) {
            // Baritone's goal outlives the walk unless it is let go of: it went on walking her
            // towards the last one in the middle of the next action (measured, mine_down)
            planner.cancel();
        }
        planner = null;
        state = State.FINISHED;
        LOGGER.info("Smart Move action finished. Result: " + result);
    }

    @Override
    public void stop(Minecraft client) {
        // already there and only watching a door shut: the walk itself is over, and says how it went
        if (state != State.FINISHED && state != State.SHUTTING) {
            stoppedEarly = true; // told to stop, not arrived: the answer must not say otherwise
            result = "INTERRUPTED";
        }
        if (planner != null) {
            planner.cancel();
        }
        planRequested = false;
        if (nudger != null) {
            nudger.stop(client);
            nudger = null;
        }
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
        json.addProperty("planner", Planners.activeName());
        json.addProperty("replans", replans);
        json.addProperty("message", describeOutcome());
        return json;
    }

    @Override
    public String describeProgress() {
        String left = lastDistance >= 0 ? ", " + com.example.beacraft.utils.Fmt.num(lastDistance) + " blocks to go" : "";
        return "walking to " + com.example.beacraft.utils.Fmt.pos(targetPos) + left
                + (replans > 0 ? " after " + replans + " replans" : "");
    }

    private String describeOutcome() {
        if (stoppedEarly) {
            return "Stopped on the way to " + com.example.beacraft.utils.Fmt.pos(targetPos)
                    + (lastDistance >= 0 ? ", " + com.example.beacraft.utils.Fmt.num(lastDistance) + " blocks short" : "")
                    + ".";
        }
        if ("SUCCESS".equals(result)) {
            String doors = doorsOpened.isEmpty() ? "" : ", opening " + doorsOpened.size()
                    + (doorsOpened.size() == 1 ? " door" : " doors") + " on the way";
            if (range > ARRIVAL_TOLERANCE && lastDistance > ARRIVAL_TOLERANCE) {
                return "Arrived within " + com.example.beacraft.utils.Fmt.num(lastDistance) + " blocks of "
                        + com.example.beacraft.utils.Fmt.pos(targetPos) + doors + ".";
            }
            return "Arrived at " + com.example.beacraft.utils.Fmt.pos(targetPos) + doors + ".";
        }
        if (stuck) {
            return "Stuck on the way to " + com.example.beacraft.utils.Fmt.pos(targetPos)
                    + (nudgedAt != null ? " (stepped aside at " + com.example.beacraft.utils.Fmt.pos(nudgedAt)
                            + " and tried again)" : "")
                    + (lastDistance >= 0 ? ", " + com.example.beacraft.utils.Fmt.num(lastDistance) + " blocks short" : "")
                    + ": the path is there but her body cannot follow it (walled in, or wedged).";
        }
        return switch (lastStatus) {
            case FAILED -> "No route at all towards " + com.example.beacraft.utils.Fmt.pos(targetPos) + ": walled in, or every way there is lethal.";
            case PARTIAL -> "Could not reach " + com.example.beacraft.utils.Fmt.pos(targetPos) + "; got as close as the terrain allows.";
            case COMPLETE -> "Had a route to " + com.example.beacraft.utils.Fmt.pos(targetPos) + " but could not walk it to the end.";
        };
    }

    @Override
    public String getResult() {
        return result;
    }

    @Override
    public List<String> log() {
        return log;
    }
}
