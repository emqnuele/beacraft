package com.example.beacraft;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Items;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.ClipContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class GravityDefyerManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-gravity");

    private enum State {
        IDLE,
        ENGAGING,
        WAITING_FOR_LANDING,
        RECOVERY
    }

    private static State currentState = State.IDLE;
    private static int recoveryTimer = 0;
    private static double maxFallDist = 0;
    private static int waterSlot = -1;
    private static int originalSlot = -1;

    public static void reset() {
        currentState = State.IDLE;
        recoveryTimer = 0;
        maxFallDist = 0;
        waterSlot = -1;
        originalSlot = -1;
    }

    public static void tick(Minecraft client) {
        if (client.player == null || client.level == null)
            return;

        switch (currentState) {
            case IDLE:
                checkFall(client);
                break;

            case ENGAGING:
                // Just transitioned, logic handled in checkFall's transition or instant
                // execution.
                // To be safe, we execute immediately in checkFall or here.
                // But checkFall happens every tick.
                // Let's keep logic atomic.
                break;

            case WAITING_FOR_LANDING:
                if (client.player.onGround() || client.player.isInFluid()) {
                    LOGGER.info("GravityDefyer: Landed! Waiting to recover water...");
                    recoveryTimer = 5; // Wait a bit to ensure server registered the placed water and landing
                    currentState = State.RECOVERY;
                }
                break;

            case RECOVERY:
                if (recoveryTimer > 0) {
                    recoveryTimer--;
                } else {
                    pickupWater(client);
                }
                break;
        }
    }

    private static void checkFall(Minecraft client) {
        // 1. Fall Condition
        if (client.player.fallDistance > 3.0) {

            // 2. Resource Condition (Water Bucket in Hotbar)
            int slot = findWaterBucketInHotbar(client);
            if (slot == -1)
                return;

            // 3. Proximity Condition (Ground detection)
            // We cast a ray downwards to see if we are about to hit the ground.
            HitResult hit = raycastDown(client, 5.0); // Check 5 blocks down

            if (hit.getType() == HitResult.Type.BLOCK) {
                double distToGround = client.player.position().y - hit.getLocation().y;

                // Trigger clutch if close to ground (< 4 blocks) but fast enough
                if (distToGround < 4.0) {
                    LOGGER.warn("GravityDefyer: Triggering MLG Clutch! (Fall: " + client.player.fallDistance
                            + ", DistToGround: " + distToGround + ")");

                    waterSlot = slot;
                    maxFallDist = client.player.fallDistance;
                    originalSlot = client.player.getInventory().getSelectedSlot();

                    performClutch(client);
                }
            }
        }
    }

    private static void performClutch(Minecraft client) {
        currentState = State.WAITING_FOR_LANDING;

        // 1. Interrupt EVERYTHING (Silently, we send our own alert)
        ActionManager.stop(true);

        // 2. Prepare Match
        // Force Pitch 90 (Look Down)
        client.player.setXRot(90.0f);

        // Swap slot
        if (client.player.getInventory().getSelectedSlot() != waterSlot) {
            client.player.getInventory().getSelectedSlot() = waterSlot;
            client.getConnection().send(new ServerboundSetCarriedItemPacket(waterSlot));
        }

        // 3. Place Water
        // We use interactItem.
        // Note: interactItem needs to know used hand. Main hand.
        client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
        client.player.swing(InteractionHand.MAIN_HAND);

        // Send Notification
        notifyServer(client, true, false);
    }

    private static void pickupWater(Minecraft client) {
        // We are looking down (hopefully still, or we assume logic holds).
        // Actually, user might have moved mouse.
        // We should ensure we look down again?
        // Let's try to pick up.

        client.player.setXRot(90.0f);
        client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
        client.player.swing(InteractionHand.MAIN_HAND);

        LOGGER.info("GravityDefyer: Water recovered.");

        // Restore slot? Or keep bucket?
        // Let's restore original slot for seamlessness?
        // User didn't explicitly ask, but it's polite.
        if (originalSlot != -1 && originalSlot != client.player.getInventory().getSelectedSlot()) {
            client.player.getInventory().getSelectedSlot() = originalSlot;
            client.getConnection().send(new ServerboundSetCarriedItemPacket(originalSlot));
        }

        notifyServer(client, true, true);
        currentState = State.IDLE;
    }

    private static int findWaterBucketInHotbar(Minecraft client) {
        for (int i = 0; i < 9; i++) {
            if (client.player.getInventory().getItem(i).getItem() == Items.WATER_BUCKET) {
                return i;
            }
        }
        return -1;
    }

    private static HitResult raycastDown(Minecraft client, double distance) {
        Vec3 start = client.player.getEyePosition();
        Vec3 end = start.add(0, -distance, 0); // Straight down
        return client.level.clip(new ClipContext(
                start,
                end,
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,
                client.player));
    }

    private static void notifyServer(Minecraft client, boolean success, boolean recovered) {
        JsonObject alert = new JsonObject();
        alert.addProperty("status", "INTERRUPTED");
        alert.addProperty("reason", "Gravity Clutch Performed");

        JsonObject event = new JsonObject();
        event.addProperty("type", "water_bucket_clutch_performed");
        event.addProperty("fall_distance", maxFallDist);
        event.addProperty("success", success);
        event.addProperty("water_recovered", recovered);

        alert.add("event", event);

        ActionManager.broadcast(alert.toString());
    }
}
