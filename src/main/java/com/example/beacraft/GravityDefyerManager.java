package com.example.beacraft;

import com.example.beacraft.skills.ClutchSkill;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Notices a long fall with a water bucket in the hotbar and hands the body to
 * {@link ClutchSkill}. The clutch used to run here, beside the action manager:
 * a request could start mid-fall, the hand swap undid what that request had
 * selected, and a death in the air left it half done for the next life.
 */
public class GravityDefyerManager {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-gravity");

    private static final double TRIGGER_FALL = 3.0;
    private static final double TRIGGER_HEIGHT = 4.0;
    private static final double LOOK_DOWN = 5.0;

    public static void reset() {
        // nothing is kept between falls: the clutch itself is a skill
    }

    public static void tick(Minecraft client) {
        if (client.player == null || client.level == null) {
            return;
        }
        if (ActionManager.getCurrentSkill() instanceof ClutchSkill || client.player.fallDistance <= TRIGGER_FALL
                || client.player.isInWater() || client.player.getAbilities().flying) {
            return;
        }
        int slot = waterBucketSlot(client);
        if (slot < 0) {
            return;
        }
        Vec3 eyes = client.player.getEyePosition();
        HitResult hit = client.level.clip(new ClipContext(eyes, eyes.add(0, -LOOK_DOWN, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, client.player));
        if (hit.getType() != HitResult.Type.BLOCK) {
            return;
        }
        double toGround = client.player.position().y - hit.getLocation().y;
        if (toGround >= TRIGGER_HEIGHT) {
            return;
        }
        double fall = client.player.fallDistance;
        LOGGER.warn("GravityDefyer: clutching (fall " + fall + ", ground in " + toGround + ")");
        JsonObject params = new JsonObject();
        params.addProperty("slot", slot);
        params.addProperty("fall", fall);
        ActionManager.startCriticalReflex("clutch", new ClutchSkill(), params, "clutch: falling",
                "falling " + com.example.beacraft.utils.Fmt.num(fall) + " blocks: placing water to land in");
    }

    private static int waterBucketSlot(Minecraft client) {
        for (int i = 0; i < 9; i++) {
            if (client.player.getInventory().getItem(i).getItem() == Items.WATER_BUCKET) {
                return i;
            }
        }
        return -1;
    }
}
