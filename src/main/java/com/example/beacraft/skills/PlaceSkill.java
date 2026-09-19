package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class PlaceSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-place");
    private boolean finished = false;
    private String result = "SUCCESS";

    @Override
    public void start(JsonObject params, Minecraft client) {
        String blockName = params.has("block") ? params.get("block").getAsString() : null;

        if (params.has("x") && params.has("y") && params.has("z")) {
            finished = false; // Wait for execution
            result = "SUCCESS";
            int x = params.get("x").getAsInt();
            int y = params.get("y").getAsInt();
            int z = params.get("z").getAsInt();
            BlockPos pos = new BlockPos(x, y, z);

            client.execute(() -> {
                if (client.player == null) {
                    finished = true;
                    return;
                }

                // 1. Auto Select Block
                if (blockName != null && !blockName.isEmpty()) {
                    boolean found = selectItemInHotbar(client, blockName);
                    if (!found) {
                        LOGGER.warn("Requested block not found in hotbar: " + blockName);
                        result = "FAILURE_BLOCK_NOT_FOUND";
                        finished = true;
                        return;
                    }
                } else {
                    // Auto-Switch if holding a tool/air
                    ItemStack main = client.player.getMainHandItem();
                    if (main.isEmpty() || !(main.getItem() instanceof BlockItem)) {
                        boolean found = selectFirstBlockInHotbar(client);
                        if (!found && main.isEmpty()) {
                            // Only fail if hand empty AND no blocks found.
                            // If hand has item (non-block), maybe we shouldn't place?
                            // But let's assume if no blocks found, we cant place.
                            result = "FAILURE_NO_BLOCKS";
                            finished = true;
                            return;
                        }
                    }
                }

                // 2. Place
                // Look at center
                lookAt(client, pos.getX() + 0.5, pos.getZ() + 0.5);

                BlockHitResult hitResult = new BlockHitResult(
                        new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5),
                        Direction.UP,
                        pos,
                        false);

                if (client.gameMode != null) {
                    client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hitResult);
                    client.player.swing(InteractionHand.MAIN_HAND);
                }
                finished = true;
            });
        } else {
            LOGGER.error("PlaceSkill missing x/y/z params");
            result = "FAILURE_MISSING_ARGS";
            finished = true;
        }
    }

    // Helpers copied from ActionManager
    private boolean selectItemInHotbar(Minecraft client, String itemNamePart) {
        // Normalize: "Yellow Terracotta" -> "yellow_terracotta"
        String query = itemNamePart.toLowerCase().replace(" ", "_");

        for (int i = 0; i < 9; i++) {
            ItemStack stack = client.player.getInventory().getItem(i);
            String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().toLowerCase();
            if (id.contains(query)) {
                client.player.getInventory().getSelectedSlot() = i;
                LOGGER.info("Selected item " + id + " in slot " + i);
                return true;
            }
        }
        return false;
    }

    private boolean selectFirstBlockInHotbar(Minecraft client) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = client.player.getInventory().getItem(i);
            if (!stack.isEmpty() && stack.getItem() instanceof BlockItem) {
                client.player.getInventory().getSelectedSlot() = i;
                LOGGER.info("Selected first block found in slot " + i);
                return true;
            }
        }
        return false;
    }

    private void lookAt(Minecraft client, double x, double z) {
        if (client.player != null) {
            Vec3 pPos = client.player.position();
            double dx = x - pPos.x;
            double dz = z - pPos.z;
            float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            client.player.setYRot(targetYaw);
            client.player.setXRot(0);
        }
    }

    @Override
    public void stop(Minecraft client) {
        // Instant action
    }

    @Override
    public void tick(Minecraft client) {
        // Instant action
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
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", "Place action executed");
        return json;
    }
}
