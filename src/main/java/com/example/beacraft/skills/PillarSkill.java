package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.registry.Registries;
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

    @Override
    public void start(JsonObject params, MinecraftClient client) {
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
    public void tick(MinecraftClient client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null || client.world == null) {
            finished();
            return;
        }

        if (startYInt == -1)
            startYInt = client.player.getBlockPos().getY();
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }

        switch (state) {
            case ALIGN:
                // Center player (Crucial for stacking)
                Vec3d pos = client.player.getPos();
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
                    client.player.setVelocity(0, client.player.getVelocity().y, 0);

                    // Moving to next step
                    if (builtHeight >= targetHeight) {
                        finished();
                    } else {
                        state = State.CHECK_OVERHEAD;
                    }
                } else {
                    client.player.setVelocity(dx * ALIGN_PULL, client.player.getVelocity().y,
                            dz * ALIGN_PULL);
                }
                break;

            case CHECK_OVERHEAD:
                boolean hasBlocks = selectBlock(client);
                if (!hasBlocks) {
                    LOGGER.warn("No building blocks found!");
                    result = "FAILURE_NO_BLOCKS";
                    stop(client);
                    return;
                }
                client.player.setPitch(90); // Look Down

                BlockPos headPos = client.player.getBlockPos().up(2);
                BlockState headState = client.world.getBlockState(headPos);

                if (!headState.isAir()) {
                    LOGGER.info("Obstacle overhead at " + headPos + ". Clearing...");
                    state = State.CLEARING;

                    // Setup MineSkill
                    JsonObject mineParams = new JsonObject();
                    mineParams.addProperty("x", headPos.getX());
                    mineParams.addProperty("y", headPos.getY());
                    mineParams.addProperty("z", headPos.getZ());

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
                        client.player.setPitch(90);
                    }
                }
                break;

            case BUILDING:
                // Continuous Jump & Place Strategy

                // 1. Jump
                client.options.jumpKey.setPressed(true);

                // 2. Look Down
                client.player.setPitch(90);

                // 3. Spam Place
                if (client.crosshairTarget != null && client.crosshairTarget.getType() == HitResult.Type.BLOCK) {
                    BlockHitResult hit = (BlockHitResult) client.crosshairTarget;
                    // Ensure we are hitting the TOP of the block below
                    if (hit.getSide() == Direction.UP) {
                        client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND, hit);
                        client.player.swingHand(Hand.MAIN_HAND);
                    }
                }

                // 4. Check Success
                // If current Y int > expected, we moved up!
                int currentY = client.player.getBlockPos().getY();
                int expectedY = startYInt + builtHeight; // Current base level

                if (currentY > expectedY) {
                    // We moved up one block!
                    builtHeight++;
                    client.options.jumpKey.setPressed(false);
                    state = State.ALIGN; // Stabilize on new block
                    // waitTicks = 5; // Let physics settle
                }
                break;
        }
    }

    private boolean selectBlock(MinecraftClient client) {
        if (client.player == null)
            return false;

        // Priority 1: User specified block
        if (blockName != null && !blockName.isEmpty()) {
            String query = blockName.toLowerCase().replace(" ", "_");
            for (int i = 0; i < 9; i++) {
                ItemStack stack = client.player.getInventory().getStack(i);
                if (isValidBuildingBlock(stack)) {
                    String id = Registries.ITEM.getId(stack.getItem()).toString().toLowerCase();
                    if (id.contains(query)) {
                        client.player.getInventory().selectedSlot = i;
                        return true;
                    }
                }
            }
        }

        // Fallback: First valid building block
        for (int i = 0; i < 9; i++) {
            ItemStack stack = client.player.getInventory().getStack(i);
            if (isValidBuildingBlock(stack)) {
                client.player.getInventory().selectedSlot = i;
                return true;
            }
        }
        return false;
    }

    private boolean isValidBuildingBlock(ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem)) {
            return false;
        }
        String id = Registries.ITEM.getId(stack.getItem()).toString().toLowerCase();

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
        state = State.FINISHED;
        LOGGER.info("Pillar action finished.");
    }

    @Override
    public void stop(MinecraftClient client) {
        if (state == State.CLEARING && mineSkill != null) {
            mineSkill.stop(client);
        }
        client.options.jumpKey.setPressed(false);
        finished();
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
        json.addProperty("message", "Pillar action finished");
        return json;
    }
}
