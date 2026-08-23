package com.example.beacraft.skills;

import com.google.gson.JsonObject;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.util.math.Vec3d;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Go to a person, or stay with them.
 *
 * The difference from MoveSkill is that the target moves. Pathing once to where
 * someone was standing is not following them, and re-pathing every tick would
 * make her jitter and hammer the pathfinder — so she re-paths only when they
 * have actually walked away.
 *
 * Three modes, one skill:
 * - `once`: reach them and stop (goto)
 * - continuous: keep between MIN and MAX blocks of them (follow)
 * - `deliver`: reach them, and report so the caller can drop the items
 */
public class FollowSkill implements Skill {
    private static final Logger LOGGER = LoggerFactory.getLogger("beacraft-skill-follow");

    /** Close enough to be standing with someone. */
    private static final double ARRIVED_DISTANCE = 3.0;

    /** Past this she starts moving again — otherwise she would shuffle constantly. */
    private static final double FOLLOW_DISTANCE = 5.0;

    /** How far the target must move before the path is worth recomputing. */
    private static final double REPATH_DISTANCE = 3.0;

    /** Don't recompute more than this often, however much they run around. */
    private static final int REPATH_COOLDOWN_TICKS = 20;

    /** Give up after this long without seeing them — they logged out or ran off. */
    private static final int LOST_TIMEOUT_TICKS = 200;

    private String targetName;
    private String targetUuid;
    private boolean once;

    private MoveSkill move;
    private Vec3d lastPathTarget;
    private int repathCooldown = 0;
    private int lostTicks = 0;
    private boolean finished = false;
    private String result = "SUCCESS";
    private String message = "";

    @Override
    public void start(JsonObject params, MinecraftClient client) {
        this.finished = false;
        this.result = "SUCCESS";
        this.message = "";
        this.move = null;
        this.lastPathTarget = null;
        this.repathCooldown = 0;
        this.lostTicks = 0;

        this.targetName = params.has("name") ? params.get("name").getAsString() : null;
        this.targetUuid = params.has("uuid") ? params.get("uuid").getAsString() : null;
        this.once = params.has("once") && params.get("once").getAsBoolean();

        if (targetName == null && targetUuid == null) {
            fail("FAILURE_INVALID_ARGS", "No player name given.");
            return;
        }

        if (findTarget(client) == null) {
            fail("FAILURE_NOT_FOUND", "Can't see " + describeTarget() + " anywhere nearby.");
            return;
        }
        LOGGER.info("FollowSkill: " + (once ? "going to " : "following ") + describeTarget());
    }

    @Override
    public void tick(MinecraftClient client) {
        if (finished || client.player == null)
            return;

        AbstractClientPlayerEntity target = findTarget(client);
        if (target == null) {
            lostTicks++;
            if (lostTicks > LOST_TIMEOUT_TICKS) {
                stopMoving(client);
                fail("FAILURE_LOST", "Lost " + describeTarget() + ".");
            }
            return;
        }
        lostTicks = 0;

        double distance = client.player.distanceTo(target);
        if (repathCooldown > 0)
            repathCooldown--;

        // arrived
        if (distance <= ARRIVED_DISTANCE) {
            stopMoving(client);
            faceTarget(client, target);
            if (once) {
                message = "You're standing next to " + target.getName().getString() + ".";
                finished = true;
            }
            return;
        }

        // close enough to just stand there while following
        if (!once && distance <= FOLLOW_DISTANCE && move == null) {
            faceTarget(client, target);
            return;
        }

        if (needsNewPath(target)) {
            startMoveTo(client, target);
        }

        if (move != null) {
            move.tick(client);
            if (move.isFinished()) {
                move = null;
                // a failed path is not fatal while following: they may be behind a
                // wall, or mid-jump. Try again on the next cycle.
                if (once && client.player.distanceTo(target) > FOLLOW_DISTANCE) {
                    fail("FAILURE_UNREACHABLE", "Couldn't get to " + describeTarget() + ".");
                }
            }
        }
    }

    private boolean needsNewPath(AbstractClientPlayerEntity target) {
        if (move == null)
            return repathCooldown <= 0;
        if (lastPathTarget == null)
            return true;
        // only worth recomputing once they have actually walked away
        return repathCooldown <= 0 && target.getPos().distanceTo(lastPathTarget) > REPATH_DISTANCE;
    }

    private void startMoveTo(MinecraftClient client, AbstractClientPlayerEntity target) {
        if (move != null)
            move.stop(client);

        Vec3d pos = target.getPos();
        JsonObject params = new JsonObject();
        params.addProperty("x", pos.x);
        params.addProperty("y", pos.y);
        params.addProperty("z", pos.z);

        move = new MoveSkill();
        move.start(params, client);
        lastPathTarget = pos;
        repathCooldown = REPATH_COOLDOWN_TICKS;
    }

    /**
     * Looking at someone is communication, not decoration: it is how a person
     * shows they are paying attention to you.
     */
    private void faceTarget(MinecraftClient client, AbstractClientPlayerEntity target) {
        Vec3d eye = client.player.getEyePos();
        Vec3d to = target.getEyePos();
        double dx = to.x - eye.x;
        double dy = to.y - eye.y;
        double dz = to.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        client.player.setYaw(com.example.beacraft.utils.RotationUtils.smoothAngle(
                client.player.getYaw(), yaw, 12.0f));
        client.player.setPitch(com.example.beacraft.utils.RotationUtils.smoothAngle(
                client.player.getPitch(), pitch, 10.0f));
    }

    private AbstractClientPlayerEntity findTarget(MinecraftClient client) {
        if (client.world == null || client.player == null)
            return null;
        for (AbstractClientPlayerEntity other : client.world.getPlayers()) {
            if (other == client.player)
                continue;
            if (targetUuid != null && other.getUuid().toString().equalsIgnoreCase(targetUuid))
                return other;
            if (targetName != null && other.getName().getString().equalsIgnoreCase(targetName))
                return other;
        }
        return null;
    }

    private String describeTarget() {
        return targetName != null ? targetName : targetUuid;
    }

    private void stopMoving(MinecraftClient client) {
        if (move != null) {
            move.stop(client);
            move = null;
        }
    }

    private void fail(String code, String why) {
        result = code;
        message = why;
        finished = true;
        LOGGER.info("FollowSkill: " + why);
    }

    @Override
    public void stop(MinecraftClient client) {
        stopMoving(client);
        finished = true;
    }

    @Override
    public boolean isFinished() {
        return finished;
    }

    @Override
    public JsonObject getFeedback() {
        JsonObject json = new JsonObject();
        json.addProperty("message", message.isEmpty() ? "Following stopped." : message);
        return json;
    }

    @Override
    public String getResult() {
        return result;
    }
}
