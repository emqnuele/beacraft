package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MineSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-mine");

    private enum State {
        IDLE,
        NAVIGATING,
        MINING,
        FINISHED
    }

    private State state = State.IDLE;
    private String result = "SUCCESS";
    private BlockPos currentTarget = null;
    private final java.util.Queue<BlockPos> miningQueue = new java.util.LinkedList<>();
    private final java.util.Set<BlockPos> visited = new java.util.HashSet<>();

    // Sub-skill for movement
    private MoveSkill moveSkill;

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        if (params.has("x") && params.has("y") && params.has("z")) {
            // Robust parsing: use getAsDouble() to handle ints, floats, and numeric strings
            // like "83.0"
            int x = (int) params.get("x").getAsDouble();
            int y = (int) params.get("y").getAsDouble();
            int z = (int) params.get("z").getAsDouble();
            BlockPos startPos = new BlockPos(x, y, z);

            // Clear previous state
            miningQueue.clear();
            visited.clear();
            currentTarget = null;
            state = State.IDLE;
            moveSkill = null;
            blocksMined = 0;

            client.execute(() -> {
                if (client.player == null || client.world == null) {
                    stop(client);
                    return;
                }

                BlockState startState = client.world.getBlockState(startPos);
                String blockName = net.minecraft.registry.Registries.BLOCK.getId(startState.getBlock()).getPath();

                // Determine if we should vein mine
                boolean isVeinType = blockName.endsWith("_ore") || blockName.endsWith("_log");

                if (isVeinType) {
                    LOGGER.info("Detected vein type: " + blockName + ". Starting BFS search.");
                    bfsVein(client, startPos, startState);
                } else {
                    miningQueue.add(startPos);
                }

                LOGGER.info("Queued " + miningQueue.size() + " blocks to mine.");
                nextTarget(client);
            });
        } else {
            LOGGER.error("MineSkill started without 'x', 'y', or 'z' parameters");
            result = "FAILURE_MISSING_ARGS";
            state = State.FINISHED;
        }
    }

    private void bfsVein(MinecraftClient client, BlockPos start, BlockState targetState) {
        java.util.Queue<BlockPos> searchQ = new java.util.LinkedList<>();
        searchQ.add(start);
        visited.add(start);

        // Add start to mining queue explicitly
        miningQueue.add(start);

        int maxBlocks = 200; // Increased limit for large trees/veins
        int count = 1;

        String targetId = net.minecraft.registry.Registries.BLOCK.getId(targetState.getBlock()).getPath();
        String targetBase = getBaseName(targetId);

        while (!searchQ.isEmpty() && count < maxBlocks) {
            BlockPos current = searchQ.poll();

            // Expanded search radius to 4 blocks as requested
            for (int dx = -4; dx <= 4; dx++) {
                for (int dy = -4; dy <= 4; dy++) {
                    for (int dz = -4; dz <= 4; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0)
                            continue;

                        BlockPos neighbor = current.add(dx, dy, dz);
                        if (!visited.contains(neighbor)) {
                            BlockState nState = client.world.getBlockState(neighbor);
                            String nId = net.minecraft.registry.Registries.BLOCK.getId(nState.getBlock()).getPath();

                            boolean match = false;

                            // Smart Matching Logic
                            if (targetId.endsWith("_log") && nId.endsWith("_log")) {
                                // Match wood type (e.g. "oak_log" matches "oak_log")
                                if (nId.contains(targetBase))
                                    match = true;
                            } else if (targetId.endsWith("_ore") && nId.endsWith("_ore")) {
                                // Match ore type (e.g. "iron_ore" matches "deepslate_iron_ore")
                                if (nId.contains(targetBase))
                                    match = true;
                            } else {
                                // Strict match fallback
                                if (nState.getBlock() == targetState.getBlock())
                                    match = true;
                            }

                            if (match) {
                                visited.add(neighbor);
                                miningQueue.add(neighbor);
                                searchQ.add(neighbor);
                                count++;
                                if (count >= maxBlocks)
                                    return;
                            }
                        }
                    }
                }
            }
        }
    }

    private String getBaseName(String id) {
        // "deepslate_diamond_ore" -> "diamond"
        // "oak_log" -> "oak"
        String s = id.replace("deepslate_", "");
        if (s.endsWith("_ore"))
            return s.substring(0, s.length() - 4);
        if (s.endsWith("_log"))
            return s.substring(0, s.length() - 4);
        return s;
    }

    private int blocksMined = 0;

    public int getBlocksMined() {
        return blocksMined;
    }

    private void nextTarget(MinecraftClient client) {
        if (miningQueue.isEmpty()) {
            stop(client);
            LOGGER.info("Mining sequence complete.");
            return;
        }

        currentTarget = miningQueue.poll();
        LOGGER.info("Mining next target: " + currentTarget);

        // Reset sub-skill
        if (moveSkill != null) {
            moveSkill.stop(client);
            moveSkill = null;
        }

        // Determine if we need to navigate or can mine directly
        // We will do this check in tick() to keep it dynamic, but initially set to
        // MINING or NAVIGATING logic
        state = State.MINING; // Tentative, tick checks distance

        // Auto-equip tool for new target
        client.execute(() -> {
            if (client.player == null || client.world == null)
                return;
            BlockState state = client.world.getBlockState(currentTarget);
            if (!state.isAir()) {
                int bestSlot = -1;
                float bestSpeed = 1.0f;
                for (int i = 0; i < 9; i++) {
                    ItemStack stack = client.player.getInventory().getStack(i);
                    float speed = stack.getMiningSpeedMultiplier(state);
                    if (speed > bestSpeed) {
                        bestSpeed = speed;
                        bestSlot = i;
                    }
                }
                if (bestSlot != -1) {
                    client.player.getInventory().selectedSlot = bestSlot;
                }
            }
        });
    }

    @Override
    public void stop(MinecraftClient client) {
        state = State.FINISHED;
        currentTarget = null;
        miningQueue.clear();
        visited.clear();
        if (moveSkill != null) {
            moveSkill.stop(client);
            moveSkill = null;
        }
        if (client.options != null) {
            client.options.attackKey.setPressed(false);
            client.options.forwardKey.setPressed(false);
            client.options.jumpKey.setPressed(false);
        }
    }

    @Override
    public void tick(MinecraftClient client) {
        if (state == State.FINISHED || currentTarget == null || client.player == null)
            return;

        // Verify target is still valid (not air already - maybe broken by someone else
        // or lag)
        if (client.world.getBlockState(currentTarget).isAir()) {
            // Stop attacking just in case
            client.options.attackKey.setPressed(false);

            // Increment count as we successfully cleared it (or it's gone)
            blocksMined++;
            LOGGER.info("[MineSkill] Block broken! Total mined this run: " + blocksMined);

            nextTarget(client);
            return;
        }

        double distanceSq = client.player.getPos().squaredDistanceTo(Vec3d.ofCenter(currentTarget));

        // Logical flow:
        // 1. If we are navigating, tick the move skill.
        // 2. If move skill finishes, check distance. If close, switch to MINING. If
        // fail, abort or skip?
        // 3. If we are MINING but target is far, switch to NAVIGATING.

        // Reach distance check (4.5 blocks is safe survival reach)
        boolean inReach = distanceSq <= (4.5 * 4.5);

        if (state == State.NAVIGATING) {
            if (moveSkill != null) {
                moveSkill.tick(client);
                if (moveSkill.isFinished()) {
                    LOGGER.info("Navigation finished. Switching to mining check.");
                    moveSkill = null;
                    state = State.MINING;
                    // Stop any residual movement keys
                    client.options.forwardKey.setPressed(false);
                    client.options.jumpKey.setPressed(false);
                }
            } else {
                // Should not happen, but recover
                state = State.MINING;
            }
            return;
        }

        if (!inReach) {
            LOGGER.info("Target too far (" + Math.sqrt(distanceSq) + "m). Calculating path...");

            BlockPos standPos = getBestStandingPosition(currentTarget, client);
            if (standPos == null) {
                LOGGER.warn("Could not find standing position for mining " + currentTarget + ". Skipping.");
                nextTarget(client);
                return;
            }

            LOGGER.info("Navigating to " + standPos);
            moveSkill = new MoveSkill();
            JsonObject p = new JsonObject();
            p.addProperty("x", standPos.getX());
            p.addProperty("y", standPos.getY());
            p.addProperty("z", standPos.getZ());
            // Enable pillaring/bridging for accessing hard ore
            p.addProperty("allowPillaring", false);
            p.addProperty("allowBridging", false);

            moveSkill.start(p, client);
            state = State.NAVIGATING;
            return;
        }

        // --- MINING BEHAVIOR (Close enough) ---
        state = State.MINING; // Ensure state

        // 1. Look at block
        // 1. Look at block with SMOOTHING
        // 1. Look at block with SMOOTHING & NOISE (Human-like)
        long time = System.currentTimeMillis();
        // Reduced noise (0.05)
        double noiseX = Math.sin(time / 800.0) * 0.05;
        double noiseY = Math.cos(time / 600.0) * 0.05;

        Vec3d pPos = client.player.getPos();
        Vec3d eyes = pPos.add(0, client.player.getEyeHeight(client.player.getPose()), 0);

        // Determine visible face center
        // Heuristic: Find center of face normal that opposes the look vector (roughly)
        // Or simply: Closest face center.
        double tx = currentTarget.getX() + 0.5;
        double ty = currentTarget.getY() + 0.5;
        double tz = currentTarget.getZ() + 0.5;

        double vecX = eyes.x - tx;
        double vecY = eyes.y - ty;
        double vecZ = eyes.z - tz;

        // Find dominant axis of the vector FROM block TO player
        double ax = Math.abs(vecX);
        double ay = Math.abs(vecY);
        double az = Math.abs(vecZ);

        // Determine face offset based on dominant axis
        // If Player is East of Block (vecX > 0), we see the East face (x=1 from
        // origin). Wait.
        // Block is at [X, X+1]. Center X+0.5. Player at X+5.
        // Vector Block->Player is (+, ...).
        // So we see the Face at X+1 (East).
        // If Player is West (vecX < 0), we see Face at X (West).

        // Refinement: Start at center, project to surface.
        // But we want "Center of Face".

        double faceX = tx;
        double faceY = ty;
        double faceZ = tz;

        if (ax > ay && ax > az) {
            // X dominant
            if (vecX > 0)
                faceX += 0.5; // East Face
            else
                faceX -= 0.5; // West Face
        } else if (ay > ax && ay > az) {
            // Y dominant
            if (vecY > 0)
                faceY += 0.5; // Top Face
            else
                faceY -= 0.5; // Bottom Face
        } else {
            // Z dominant
            if (vecZ > 0)
                faceZ += 0.5; // South Face
            else
                faceZ -= 0.5; // North Face
        }

        // Apply noise to this FACE CENTER
        double targetX = faceX + noiseX;
        double targetY = faceY + noiseY;
        double targetZ = faceZ + noiseX; // recycle noiseX for Z

        double dx = targetX - pPos.x;
        double dy = targetY - eyes.y;
        double dz = targetZ - pPos.z;

        double dist2d = Math.sqrt(dx * dx + dz * dz);

        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
        float targetPitch = (float) -Math.toDegrees(Math.atan2(dy, dist2d));

        float currentYaw = client.player.getYaw();
        // Slower smoothing for mining (Focusing) -> 8.0f
        client.player.setYaw(com.example.beacraft.utils.RotationUtils.smoothAngle(currentYaw, targetYaw, 8.0f));

        float currentPitch = client.player.getPitch();
        client.player.setPitch(com.example.beacraft.utils.RotationUtils.smoothAngle(currentPitch, targetPitch, 8.0f));

        client.options.attackKey.setPressed(true);

        // Note: We don't check for break completion here explicitly because the top
        // check handles it
    }

    private BlockPos getBestStandingPosition(BlockPos target, MinecraftClient client) {
        // Try simple neighbors first (NSWE)
        BlockPos[] neighbors = {
                target.north(), target.south(), target.east(), target.west(),
                target.north().up(), target.south().up(), target.east().up(), target.west().up(),
                target.north().down(), target.south().down(), target.east().down(), target.west().down()
        };

        BlockPos best = null;
        double minDst = Double.MAX_VALUE;
        Vec3d pPos = client.player.getPos();

        for (BlockPos p : neighbors) {
            // Check if p is passable (air) and p.up is passable
            if (isPassable(p, client) && isPassable(p.up(), client)) {
                // Ideally check if p.down is solid (so we don't fall), but MoveSkill handles
                // bridging/falling maybe?
                // Let's prefer solid ground.
                boolean hasGround = isSolid(p.down(), client);

                // Penalize non-ground spots slightly or rely on MoveSkill to bridge?
                // For simplicity, let's just pick closest valid air spot. MoveSkill will figure
                // out how to get there.

                // NOTE: If we pick a spot in mid-air, MoveSkill might try to bridge or fail.
                // It's safer to pick a spot supported by something.

                if (hasGround) {
                    double d = p.getSquaredDistance(pPos.x, pPos.y, pPos.z);
                    if (d < minDst) {
                        minDst = d;
                        best = p;
                    }
                }
            }
        }

        // Fallback: if no ground spot found, maybe we are just close enough to mine
        // from a slightly further or higher spot?
        // Or maybe just return a passable spot and hope for the best (bridging).
        if (best == null) {
            for (BlockPos p : neighbors) {
                if (isPassable(p, client) && isPassable(p.up(), client)) {
                    double d = p.getSquaredDistance(pPos.x, pPos.y, pPos.z);
                    if (d < minDst) {
                        minDst = d;
                        best = p;
                    }
                }
            }
        }

        return best;
    }

    private boolean isPassable(BlockPos pos, MinecraftClient client) {
        BlockState s = client.world.getBlockState(pos);
        return s.getCollisionShape(client.world, pos).isEmpty();
    }

    private boolean isSolid(BlockPos pos, MinecraftClient client) {
        BlockState s = client.world.getBlockState(pos);
        return !s.getCollisionShape(client.world, pos).isEmpty();
    }

    @Override
    public boolean isFinished() {
        return state == State.FINISHED;
    }

    public String getResult() {
        return result;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("blocks_mined", blocksMined);
        json.addProperty("message", "Mining sequence finished. Mined: " + blocksMined);
        return json;
    }
}
