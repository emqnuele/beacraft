package com.example.beacraft.skills;

import com.example.beacraft.utils.Gaze;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import net.minecraft.core.registries.BuiltInRegistries;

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
    // on flat ground there is no edge to find, and she used to walk backwards forever looking
    private static final int FIND_EDGE_TICKS = 60;
    private int edgeTicks = 0;
    private int alignTicks;
    // the longest the turn towards the bridging angle may take
    private static final int MAX_ALIGN_TICKS = 30;
    private String message = "";

    @Override
    public void start(JsonObject params, Minecraft client) {
        if (client.player == null) {
            result = "FAILURE_Internal";
            state = State.FINISHED; // Ensure it finishes
            return;
        }
        startPos = client.player.blockPosition();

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
                        bridgeDir = client.player.getDirection();
                }
            } else {
                bridgeDir = client.player.getDirection();
            }

            if (params.has("count")) {
                blocksToBridge = params.get("count").getAsInt();
            } else {
                blocksToBridge = 10;
            }
        }

        state = State.CENTER;
        placedCount = 0;
        edgeTicks = 0;
        message = "";
        LOGGER.info("Starting Diagonal BridgeSkill dir: " + bridgeDir + " count: " + blocksToBridge);
    }

    @Override
    public void tick(Minecraft client) {
        if (state == State.FINISHED)
            return;
        if (client.player == null)
            return;

        switch (state) {
            case CENTER:
                // Move to center
                Vec3 pPos = client.player.position();
                double tx = startPos.getX() + 0.5;
                double tz = startPos.getZ() + 0.5;
                double dist = Math.sqrt(Math.pow(tx - pPos.x, 2) + Math.pow(tz - pPos.z, 2));

                if (dist > 0.1) {
                    double angle = Math.atan2(tz - pPos.z, tx - pPos.x) * 180 / Math.PI;
                    client.player.setYRot((float) (angle - 90));
                    client.options.keyUp.setDown(true);
                } else {
                    client.options.keyUp.setDown(false);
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
                        targetYaw = client.player.getYRot();
                        break;
                }

                // the head turns there like a hand on a mouse; the last tenths of a degree are exact
                if (!Gaze.turn(client, targetYaw, 76) && ++alignTicks < MAX_ALIGN_TICKS) {
                    break;
                }
                client.player.setYRot(targetYaw);
                client.player.setXRot(76); // Adjusted to 76 based on user feedback (higher cursor)

                state = State.FIND_EDGE;
                break;

            case FIND_EDGE:
                if (++edgeTicks > FIND_EDGE_TICKS) {
                    result = "FAILURE_NO_EDGE";
                    message = "not standing at an edge facing " + bridgeDir.getName()
                            + ": bridging starts from the edge of a drop";
                    stop(client);
                    return;
                }
                client.options.keyShift.setDown(true);
                client.options.keyDown.setDown(true);
                client.options.keyRight.setDown(true);
                // client.player.setXRot(76); // Enforce pitch

                if (client.hitResult instanceof BlockHitResult) {
                    BlockHitResult hit = (BlockHitResult) client.hitResult;
                    if (hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
                        if (hit.getDirection() == bridgeDir) {
                            LOGGER.info("Edge Found! Side: " + hit.getDirection());
                            client.options.keyDown.setDown(false);
                            client.options.keyRight.setDown(false);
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

                client.options.keyShift.setDown(true);
                client.options.keyDown.setDown(true);
                client.options.keyRight.setDown(true);
                client.player.setXRot(76); // Maintain optimal pitch

                boolean hasBlocks = selectBlock(client);
                if (!hasBlocks) {
                    LOGGER.warn("No building blocks found!");
                    result = "FAILURE_NO_BLOCKS";
                    message = "ran out of blocks after " + placedCount + " of " + blocksToBridge;
                    stop(client);
                    return;
                }

                if (client.hitResult instanceof BlockHitResult) {
                    BlockHitResult hit = (BlockHitResult) client.hitResult;
                    if (hit.getDirection() != Direction.DOWN && hit.getDirection() != Direction.UP) {
                        client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
                        client.player.swing(InteractionHand.MAIN_HAND);
                    }
                }

                int distWalked = (int) Math.sqrt(client.player.distanceToSqr(Vec3.atCenterOf(startPos)));
                if (distWalked > placedCount) {
                    placedCount = distWalked;
                    LOGGER.info("Bridge progress: " + placedCount);
                }
                break;

            case FINISHED:
                break;
        }
    }

    private boolean selectBlock(Minecraft client) {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = client.player.getInventory().getItem(i);
            if (isValidBuildingBlock(stack)) {
                client.player.getInventory().setSelectedSlot(i);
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
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().toLowerCase();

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
    public void stop(Minecraft client) {
        client.options.keyShift.setDown(false);
        client.options.keyDown.setDown(false);
        client.options.keyRight.setDown(false);
        client.options.keyUp.setDown(false);
        state = State.FINISHED;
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
        json.addProperty("blocks_placed", placedCount);
        json.addProperty("direction", bridgeDir.toString());
        json.addProperty("message", !message.isEmpty() ? message
                : "bridged " + placedCount + " of " + blocksToBridge + " blocks " + bridgeDir.getName());
        return json;
    }
}
