package com.example.beacraft.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * How her head turns when nobody is in a hurry.
 *
 * <p>A player's head does not sweep at a constant speed and stop dead: it
 * eases, fast through the middle of a turn and slow into the end of it, and a
 * hand on a mouse is never perfectly still. The skills that do things on
 * purpose (open a chest, place a block, break one) turn with {@link #turn} and
 * wait for {@link #onTarget} before they act; the reflexes (a fight, a fall)
 * keep snapping, because there a slow head is a dead body.
 *
 * <p>The sway is added once a tick by the action manager, and never while a
 * skill has asked for a {@link #steady} hand this tick: breaking and placing
 * aim at one exact spot and must not be nudged off it.
 */
public final class Gaze {

    // share of what is left of a turn done each tick: the ease into the end of it
    static final float EASE = 0.3f;
    // degrees a tick, fastest and slowest: 90 degrees takes 15 ticks
    static final float MAX_STEP = 9.0f;
    static final float MIN_STEP = 0.8f;
    // closer than this is looking at it
    public static final float ON_TARGET = 1.5f;

    private static long steadyTick = Long.MIN_VALUE;
    private static float offsetYaw;
    private static float offsetPitch;

    private Gaze() {
    }

    /** One tick of an eased turn from {@code current} towards {@code target}, the short way round. */
    public static float step(float current, float target) {
        float delta = Mth.wrapDegrees(target - current);
        float size = Math.abs(delta);
        if (size <= MIN_STEP) {
            return current + delta;
        }
        float move = Math.max(MIN_STEP, Math.min(MAX_STEP, size * EASE));
        return current + Math.signum(delta) * move;
    }

    /** Turns her head one tick towards a yaw and pitch; true once she is looking there. */
    public static boolean turn(Minecraft client, float yaw, float pitch) {
        client.player.setYRot(step(client.player.getYRot(), yaw));
        client.player.setXRot(Mth.clamp(step(client.player.getXRot(), pitch), -90.0f, 90.0f));
        return onTarget(client, yaw, pitch);
    }

    /** Turns her head one tick towards a point; true once she is looking at it. */
    public static boolean turnTo(Minecraft client, Vec3 point) {
        float[] angles = anglesTo(client.player.getEyePosition(), point);
        return turn(client, angles[0], angles[1]);
    }

    public static boolean onTarget(Minecraft client, float yaw, float pitch) {
        return Math.abs(Mth.wrapDegrees(yaw - client.player.getYRot())) <= ON_TARGET
                && Math.abs(pitch - client.player.getXRot()) <= ON_TARGET;
    }

    /** Yaw and pitch from {@code eyes} to {@code point}, as the game measures them. */
    public static float[] anglesTo(Vec3 eyes, Vec3 point) {
        double dx = point.x - eyes.x;
        double dy = point.y - eyes.y;
        double dz = point.z - eyes.z;
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        return new float[] {yaw, pitch};
    }

    /** No sway this tick: the aim has to stay exactly where the skill put it. */
    public static void steady(Minecraft client) {
        if (client.level != null) {
            steadyTick = client.level.getGameTime();
        }
    }

    /**
     * The aim that is never quite still: a slow drift of a degree or less,
     * seconds per swing, zero on average. Slow on purpose: a few hertz reads
     * as a shaking hand, not a person looking around.
     */
    static float[] sway(double seconds, float amplitude) {
        float yaw = (float) (Math.sin(seconds * 2.0 * Math.PI * 0.13) * 0.6
                + Math.sin(seconds * 2.0 * Math.PI * 0.31 + 1.7) * 0.4) * amplitude;
        float pitch = (float) (Math.sin(seconds * 2.0 * Math.PI * 0.17 + 2.9) * 0.6
                + Math.sin(seconds * 2.0 * Math.PI * 0.37 + 0.8) * 0.4) * amplitude;
        return new float[] {yaw, pitch};
    }

    /**
     * Once a tick, after the skills: moves the head by how much the sway
     * changed since last tick, so it never drifts; takes it back out while a
     * skill holds the aim steady or a screen covers the view.
     */
    public static void applySway(Minecraft client, float amplitude, boolean allowed) {
        if (client.player == null || client.level == null) {
            return;
        }
        boolean still = !allowed || amplitude <= 0.0f || client.level.getGameTime() == steadyTick
                || client.gui.screen() != null;
        float[] next = still ? new float[] {0.0f, 0.0f}
                : sway(client.level.getGameTime() / 20.0, amplitude);
        if (next[0] == offsetYaw && next[1] == offsetPitch) {
            return;
        }
        if (!still || client.level.getGameTime() != steadyTick) {
            // a steady skill has already set the exact aim this tick: taking the old offset out would move it
            client.player.setYRot(client.player.getYRot() + next[0] - offsetYaw);
            client.player.setXRot(Mth.clamp(client.player.getXRot() + next[1] - offsetPitch, -90.0f, 90.0f));
        }
        offsetYaw = next[0];
        offsetPitch = next[1];
    }
}
