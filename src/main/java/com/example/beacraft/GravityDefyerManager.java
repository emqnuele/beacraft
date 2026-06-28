package com.example.beacraft;

import com.google.gson.JsonObject;
import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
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

    public static void tick(MinecraftClient client) {
        if (client.player == null || client.world == null)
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
                if (client.player.isOnGround() || client.player.isInFluid()) {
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

    private static void checkFall(MinecraftClient client) {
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
                double distToGround = client.player.getPos().y - hit.getPos().y;

                // Trigger clutch if close to ground (< 4 blocks) but fast enough
                if (distToGround < 4.0) {
                    LOGGER.warn("GravityDefyer: Triggering MLG Clutch! (Fall: " + client.player.fallDistance
                            + ", DistToGround: " + distToGround + ")");

                    waterSlot = slot;
                    maxFallDist = client.player.fallDistance;
                    originalSlot = client.player.getInventory().selectedSlot;

                    performClutch(client);
                }
            }
        }
    }

    private static void performClutch(MinecraftClient client) {
        currentState = State.WAITING_FOR_LANDING;

        // 1. Interrupt EVERYTHING (Silently, we send our own alert)
        ActionManager.stop(true);

        // 2. Prepare Match
        // Force Pitch 90 (Look Down)
        client.player.setPitch(90.0f);

        // Swap slot
        if (client.player.getInventory().selectedSlot != waterSlot) {
            client.player.getInventory().selectedSlot = waterSlot;
            client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(waterSlot));
        }

        // 3. Place Water
        // We use interactItem.
        // Note: interactItem needs to know used hand. Main hand.
        client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
        client.player.swingHand(Hand.MAIN_HAND);

        // Send Notification
        notifyServer(client, true, false);
    }

    private static void pickupWater(MinecraftClient client) {
        // We are looking down (hopefully still, or we assume logic holds).
        // Actually, user might have moved mouse.
        // We should ensure we look down again?
        // Let's try to pick up.

        client.player.setPitch(90.0f);
        client.interactionManager.interactItem(client.player, Hand.MAIN_HAND);
        client.player.swingHand(Hand.MAIN_HAND);

        LOGGER.info("GravityDefyer: Water recovered.");

        // Restore slot? Or keep bucket?
        // Let's restore original slot for seamlessness?
        // User didn't explicitly ask, but it's polite.
        if (originalSlot != -1 && originalSlot != client.player.getInventory().selectedSlot) {
            client.player.getInventory().selectedSlot = originalSlot;
            client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(originalSlot));
        }

        notifyServer(client, true, true);
        currentState = State.IDLE;
    }

    private static int findWaterBucketInHotbar(MinecraftClient client) {
        for (int i = 0; i < 9; i++) {
            if (client.player.getInventory().getStack(i).getItem() == Items.WATER_BUCKET) {
                return i;
            }
        }
        return -1;
    }

    private static HitResult raycastDown(MinecraftClient client, double distance) {
        Vec3d start = client.player.getEyePos();
        Vec3d end = start.add(0, -distance, 0); // Straight down
        return client.world.raycast(new RaycastContext(
                start,
                end,
                RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE,
                client.player));
    }

    private static void notifyServer(MinecraftClient client, boolean success, boolean recovered) {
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
