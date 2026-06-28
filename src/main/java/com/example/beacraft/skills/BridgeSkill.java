package com.example.beacraft.skills;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.registry.Registries;

public class BridgeSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-bridge");

    private enum State {
        CENTER,
        ALIGN,
        FIND_EDGE,
        BRIDGING,
        FINISHED
    }

    private State state = State.CENTER;
    private String result = "SUCCESS";
    private Direction bridgeDir;
    private int blocksToBridge = 0;
    private int placedCount = 0;
    private BlockPos startPos;
    private boolean useDiagonal = true;

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        if (client.player == null) {
            result = "FAILURE_Internal";
            state = State.FINISHED; // Ensure it finishes
            return;
        }
        startPos = client.player.getBlockPos();

        if (params.has("x") && params.has("z")) {
            int x = params.get("x").getAsInt();
            int z = params.get("z").getAsInt();

            int dx = x - startPos.getX();
            int dz = z - startPos.getZ();

            if (Math.abs(dx) > Math.abs(dz)) {
                bridgeDir = (dx > 0) ? Direction.EAST : Direction.WEST;
                blocksToBridge = Math.abs(dx);
            } else {
                bridgeDir = (dz > 0) ? Direction.SOUTH : Direction.NORTH;
                blocksToBridge = Math.abs(dz);
            }
            LOGGER.info("Bridge to Coords: " + x + "," + z + " -> Dir: " + bridgeDir + " Dist: " + blocksToBridge);
        } else {
            if (params.has("direction")) {
                String dir = params.get("direction").getAsString().toLowerCase();
                switch (dir) {
                    case "north":
                        bridgeDir = Direction.NORTH;
                        break;
                    case "south":
                        bridgeDir = Direction.SOUTH;
                        break;
                    case "east":
                        bridgeDir = Direction.EAST;
                        break;
                    case "west":
                        bridgeDir = Direction.WEST;
                        break;
                    default:
                        bridgeDir = client.player.getHorizontalFacing();
                }
            } else {
                bridgeDir = client.player.getHorizontalFacing();
            }

            if (params.has("count")) {
                blocksToBridge = params.get("count").getAsInt();
            } else {
                blocksToBridge = 10;
            }
        }

        state = State.CENTER;
        placedCount = 0;
        LOGGER.info("Starting Diagonal BridgeSkill dir: " + bridgeDir + " count: " + blocksToBridge);
    }

    @Override
    public void tick(MinecraftClient client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null)
            return;

        switch (state) {
            case CENTER:
                // Move to center
                Vec3d pPos = client.player.getPos();
                double tx = startPos.getX() + 0.5;
                double tz = startPos.getZ() + 0.5;
                double dist = Math.sqrt(Math.pow(tx - pPos.x, 2) + Math.pow(tz - pPos.z, 2));

                if (dist > 0.1) {
                    double angle = Math.atan2(tz - pPos.z, tx - pPos.x) * 180 / Math.PI;
                    client.player.setYaw((float) (angle - 90));
                    client.options.forwardKey.setPressed(true);
                } else {
                    client.options.forwardKey.setPressed(false);
                    state = State.ALIGN;
                }
                break;

            case ALIGN:
                // Rotate to specialized angle for S+D bridging
                float targetYaw = 0;
                switch (bridgeDir) {
                    case NORTH:
                        targetYaw = 45;
                        break;
                    case SOUTH:
                        targetYaw = -135;
                        break;
                    case WEST:
                        targetYaw = -45;
                        break;
                    case EAST:
                        targetYaw = 135;
                        break;
                    default:
                        targetYaw = client.player.getYaw();
                        break;
                }

                client.player.setYaw(targetYaw);
                client.player.setPitch(76); // Adjusted to 76 based on user feedback (higher cursor)

                state = State.FIND_EDGE;
                break;

            case FIND_EDGE:
                client.options.sneakKey.setPressed(true);
                client.options.backKey.setPressed(true);
                client.options.rightKey.setPressed(true);
                // client.player.setPitch(76); // Enforce pitch

                if (client.crosshairTarget instanceof BlockHitResult) {
                    BlockHitResult hit = (BlockHitResult) client.crosshairTarget;
                    if (hit.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK) {
                        if (hit.getSide() == bridgeDir) {
                            LOGGER.info("Edge Found! Side: " + hit.getSide());
                            client.options.backKey.setPressed(false);
                            client.options.rightKey.setPressed(false);
                            state = State.BRIDGING;
                        }
                    }
                }
                break;

            case BRIDGING:
                if (placedCount >= blocksToBridge) {
                    stop(client);
                    return;
                }

                client.options.sneakKey.setPressed(true);
                client.options.backKey.setPressed(true);
                client.options.rightKey.setPressed(true);
                client.player.setPitch(76); // Maintain optimal pitch

                boolean hasBlocks = selectBlock(client);
                if (!hasBlocks) {
                    LOGGER.warn("No building blocks found!");
                    result = "FAILURE_NO_BLOCKS";
                    stop(client);
                    return;
                }

                if (client.crosshairTarget instanceof BlockHitResult) {
                    BlockHitResult hit = (BlockHitResult) client.crosshairTarget;
                    if (hit.getSide() != Direction.DOWN && hit.getSide() != Direction.UP) {
                        client.interactionManager.interactBlock(client.player, Hand.MAIN_HAND, hit);
                        client.player.swingHand(Hand.MAIN_HAND);
                    }
                }

                int distWalked = (int) Math.sqrt(client.player.squaredDistanceTo(startPos.toCenterPos()));
                if (distWalked > placedCount) {
                    placedCount = distWalked;
                    LOGGER.info("Bridge progress: " + placedCount);
                }
                break;

            case FINISHED:
                break;
        }
    }

    private boolean selectBlock(MinecraftClient client) {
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
        // Basic blacklist to avoid using valuable functional blocks (Filtered)
        String id = Registries.ITEM.getId(stack.getItem()).toString().toLowerCase();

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

    @Override
    public void stop(MinecraftClient client) {
        client.options.sneakKey.setPressed(false);
        client.options.backKey.setPressed(false);
        client.options.rightKey.setPressed(false);
        client.options.forwardKey.setPressed(false);
        state = State.FINISHED;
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
        json.addProperty("blocks_placed", placedCount);
        json.addProperty("direction", bridgeDir.toString());
        json.addProperty("message", "Bridge complete");
        return json;
    }
}
