package com.example.beacraft.skills;

import com.example.beacraft.utils.Gaze;

import com.google.gson.JsonObject;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.registries.BuiltInRegistries;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PillarSkill implements Skill {

    // Close enough to the block centre: ~0.1 blocks. The player hitbox is 0.6
    // wide inside a 1.0 block, so this leaves plenty of clearance and needs no
    // teleport to finish the job.
    private static final double ALIGN_TOLERANCE = 0.01;

    // How hard to pull towards the centre each tick. Gentle on purpose: a sharp
    // correction is exactly the kind of movement that does not look human.
    private static final double ALIGN_PULL = 0.2;

    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-pillar");

    private enum State {
        ALIGN,
        CHECK_OVERHEAD,
        CLEARING,
        BUILDING,
        FINISHED
    }

    private State state = State.ALIGN;
    private String result = "SUCCESS";
    private int targetHeight;
    private int builtHeight = 0;
    private String blockName;
    private MineSkill mineSkill;
    private int waitTicks = 0;
    private int startYInt = -1;
    // jumping and clicking without rising this long: nothing to place on, or something overhead
    private static final int STALL_TICKS = 60;
    private int stalled = 0;
    private int selectTries = 0;
    private int lookTicks;
    // the longest the turn to look down may take
    private static final int MAX_LOOK_TICKS = 30;
    private String message = "";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (params.has("height")) {
            targetHeight = params.get("height").getAsInt();
        } else {
            targetHeight = 1;
        }

        if (params.has("block")) {
            blockName = params.get("block").getAsString();
        }

        state = State.ALIGN;
        builtHeight = 0;
        waitTicks = 0;
        startYInt = -1;
        LOGGER.info("Starting PillarSkill height: " + targetHeight);
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null || client.level == null) {
            finished();
            return;
        }

        if (startYInt == -1)
            startYInt = client.player.blockPosition().getY();
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }

        switch (state) {
            case ALIGN:
                // Center player (Crucial for stacking)
                Vec3 pos = client.player.position();
                double targetX = Math.floor(pos.x) + 0.5;
                double targetZ = Math.floor(pos.z) + 0.5;
                double dx = targetX - pos.x;
                double dz = targetZ - pos.z;

                // Centered by velocity alone. There used to be a setPosition
                // snap here for the last ~0.07 blocks: harmless in vanilla, but
                // it is a sub-block teleport, the only thing in the whole mod
                // that does not go through normal input — and the first thing an
                // anticheat flags. The remaining offset is well inside the block.
                if (dx * dx + dz * dz < ALIGN_TOLERANCE) {
                    client.player.setDeltaMovement(0, client.player.getDeltaMovement().y, 0);

                    // Moving to next step
                    if (builtHeight >= targetHeight) {
                        finished();
                    } else {
                        state = State.CHECK_OVERHEAD;
                    }
                } else {
                    client.player.setDeltaMovement(dx * ALIGN_PULL, client.player.getDeltaMovement().y,
                            dz * ALIGN_PULL);
                }
                break;

            case CHECK_OVERHEAD:
                boolean hasBlocks = selectBlock(client);
                if (!hasBlocks) {
                    LOGGER.warn("No building blocks found!");
                    result = "FAILURE_NO_BLOCKS";
                    message = "nothing to stand on: no building blocks after " + builtHeight + " of " + targetHeight;
                    stop(client);
                    return;
                }
                if (!isValidBuildingBlock(client.player.getMainHandItem())) {
                    if (++selectTries > 5) {
                        result = "FAILURE_NO_BLOCKS";
                        message = "could not get a block to stand on into her hand";
                        stop(client);
                        return;
                    }
                    waitTicks = 2; // swapped in from the main inventory: a tick or two to land in the hand
                    return;
                }
                selectTries = 0;
                // the head turns down like a hand on a mouse, once; after that it stays down
                if (!Gaze.turn(client, client.player.getYRot(), 90) && ++lookTicks < MAX_LOOK_TICKS) {
                    return;
                }
                client.player.setXRot(90); // Look Down

                BlockPos headPos = client.player.blockPosition().above(2);
                BlockState headState = client.level.getBlockState(headPos);

                if (!headState.isAir()) {
                    LOGGER.info("Obstacle overhead at " + headPos + ". Clearing...");
                    state = State.CLEARING;

                    // Setup MineSkill
                    JsonObject mineParams = new JsonObject();
                    mineParams.addProperty("x", headPos.getX());
                    mineParams.addProperty("y", headPos.getY());
                    mineParams.addProperty("z", headPos.getZ());
                    // only the block in the way: no tree felled, no drops chased
                    mineParams.addProperty("vein", false);
                    mineParams.addProperty("pickup", false);

                    mineSkill = new MineSkill();
                    mineSkill.start(mineParams, client);
                } else {
                    state = State.BUILDING;
                }
                break;

            case CLEARING:
                if (mineSkill != null) {
                    mineSkill.tick(client);
                    if (mineSkill.isFinished()) {
                        mineSkill.stop(client);
                        mineSkill = null;
                        state = State.ALIGN; // Re-align just in case
                        waitTicks = 2;
                        client.player.setXRot(90);
                    }
                }
                break;

            case BUILDING:
                // Continuous Jump & Place Strategy
                if (++stalled > STALL_TICKS) {
                    result = "FAILURE_STUCK";
                    message = "stopped rising after " + builtHeight + " of " + targetHeight + " blocks";
                    stop(client);
                    return;
                }

                // 1. Jump
                client.options.keyJump.setDown(true);

                // 2. Look Down
                client.player.setXRot(90);

                // 3. Spam Place
                if (client.hitResult != null && client.hitResult.getType() == HitResult.Type.BLOCK) {
                    BlockHitResult hit = (BlockHitResult) client.hitResult;
                    // Ensure we are hitting the TOP of the block below
                    if (hit.getDirection() == Direction.UP) {
                        client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
                        client.player.swing(InteractionHand.MAIN_HAND);
                    }
                }

                // 4. Check Success
                // If current Y int > expected, we moved up!
                int currentY = client.player.blockPosition().getY();
                int expectedY = startYInt + builtHeight; // Current base level

                if (currentY > expectedY) {
                    // We moved up one block!
                    builtHeight++;
                    stalled = 0;
                    client.options.keyJump.setDown(false);
                    state = State.ALIGN; // Stabilize on new block
                    // waitTicks = 5; // Let physics settle
                }
                break;
        }
    }

    /** A block to stand on in her hand, taken from anywhere in her inventory: the one asked for first. */
    private boolean selectBlock(Minecraft client) {
        if (client.player == null)
            return false;
        var inv = client.player.getInventory();
        int found = -1;
        if (blockName != null && !blockName.isEmpty()) {
            for (int i = 0; i < com.example.beacraft.utils.Hands.SLOTS && found < 0; i++) {
                ItemStack stack = inv.getItem(i);
                if (isValidBuildingBlock(stack) && com.example.beacraft.utils.ItemQuery.matches(
                        BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), blockName)) {
                    found = i;
                }
            }
        }
        for (int i = 0; i < com.example.beacraft.utils.Hands.SLOTS && found < 0; i++) {
            if (isValidBuildingBlock(inv.getItem(i))) {
                found = i;
            }
        }
        if (found < 0) {
            return false;
        }
        com.example.beacraft.utils.Hands.hold(client, found);
        return true;
    }

    private boolean isValidBuildingBlock(ItemStack stack) {
        // a full block that stays put: a slab or a pane is no floor, sand or gravel falls away
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem bi)
                || !bi.getBlock().defaultBlockState().canOcclude()
                || bi.getBlock() instanceof net.minecraft.world.level.block.FallingBlock) {
            return false;
        }
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().toLowerCase();

        // Blacklist
        if (id.contains("crafting_table") ||
                id.contains("furnace") ||
                id.contains("chest") ||
                id.contains("barrel") ||
                id.contains("shulker") ||
                id.contains("tnt") ||
                id.contains("spawner") ||
                id.contains("bed") ||
                id.contains("door") ||
                id.contains("torch") ||
                id.contains("anvil") ||
                id.contains("enchanting_table") ||
                id.contains("lectern") ||
                id.contains("brewing_stand") ||
                id.contains("beacon") ||
                id.contains("sapling") ||
                id.contains("flower") ||
                id.contains("command_block")) {
            return false;
        }

        return true;
    }

    private void finished() {
        if (message.isEmpty()) {
            message = "rose " + builtHeight + " of " + targetHeight + " blocks";
        }
        state = State.FINISHED;
        LOGGER.info("Pillar action finished: " + message);
    }

    @Override
    public void stop(Minecraft client) {
        if (state == State.CLEARING && mineSkill != null) {
            mineSkill.stop(client);
        }
        client.options.keyJump.setDown(false);
        finished();
    }

    @Override
    public boolean holdsHead() {
        // the placing goes by what the crosshair is on: nothing else may move it
        return state != State.FINISHED;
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
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("target_height", targetHeight);
        json.addProperty("built_height", builtHeight);
        json.addProperty("message", message);
        return json;
    }
}
