package com.xybakaqaq.flowing.utils.rotations;

import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Yaw/pitch pair with OpenZen's rotation math (utils/rotation/Rotation.java):
 * GCD sensitivity snapping so a smoothed rotation lands exactly on steps the
 * real mouse path could produce, plus randomized moveTowards.
 */
public record Rotation(float yaw, float pitch) {

    /** Rotation aiming from {@code from} at {@code to}. */
    public Rotation(Vec3 from, Vec3 to) {
        this(yawBetween(from, to), pitchBetween(from, to));
    }

    private static float yawBetween(Vec3 from, Vec3 to) {
        Vec3 delta = to.subtract(from);
        return Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0f);
    }

    private static float pitchBetween(Vec3 from, Vec3 to) {
        Vec3 delta = to.subtract(from);
        return Mth.wrapDegrees((float) -Math.toDegrees(
                Math.atan2(delta.y, Math.sqrt(delta.x * delta.x + delta.z * delta.z))));
    }

    /** The player's current camera rotation. */
    public static Rotation player() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            return new Rotation(mc.player.getYRot(), mc.player.getXRot());
        }
        return null;
    }

    public static float wrapDegrees(float value) {
        return Mth.wrapDegrees(value);
    }

    /** OpenZen's moveTowards: wrapped step clamped to maxStep. */
    public static float moveTowards(float current, float target, float maxStep) {
        float diff = Mth.wrapDegrees(target - current);
        return current + Mth.clamp(diff, -maxStep, maxStep);
    }

    /** Euclidean length of the wrapped yaw/pitch delta. */
    public double distanceTo(Rotation other) {
        float yawDiff = Mth.wrapDegrees(Mth.wrapDegrees(yaw) - Mth.wrapDegrees(other.yaw));
        float pitchDiff = Mth.wrapDegrees(Mth.wrapDegrees(pitch) - Mth.wrapDegrees(other.pitch));
        return Math.sqrt(yawDiff * yawDiff + pitchDiff * pitchDiff);
    }

    /**
     * OpenZen's smoothYaw/smoothPitch: randomized moveTowards followed by a GCD
     * snap onto the mouse-sensitivity grid, so the resulting rotation is one a
     * real mouse could have produced. Speeds are degrees per step.
     */
    public Rotation smoothTo(Rotation target, float horizontalSpeed, float verticalSpeed) {
        float sensitivity = Minecraft.getInstance().options.sensitivity().get().floatValue();
        if (sensitivity == 0.5f) {
            sensitivity = 0.47887325f; // OpenZen: avoid the exact 0.5 grid
        }
        float scaled = sensitivity * 0.6f + 0.2f;
        float gcd = scaled * scaled * scaled * 8.0f;

        float steppedYaw = moveTowards(yaw, target.yaw,
                horizontalSpeed + random(0.0f, 15.0f));
        int yawSteps = (int) ((6.667 * steppedYaw - 6.667 * yaw) / gcd);
        float newYaw = yaw + yawSteps * gcd * 0.15f;

        float steppedPitch = moveTowards(pitch, target.pitch,
                verticalSpeed + random(0.0f, 15.0f));
        int pitchSteps = (int) ((6.667 * steppedPitch - 6.667 * pitch) / gcd) * -1;
        float newPitch = Mth.clamp(pitch - pitchSteps * gcd * 0.15f, -90.0f, 90.0f);

        return new Rotation(newYaw, newPitch);
    }

    /** Snaps this rotation onto the mouse-sensitivity grid (OpenZen snapToSensitivity). */
    public Rotation snapToSensitivity() {
        float sensitivity = Minecraft.getInstance().options.sensitivity().get().floatValue();
        float scaled = sensitivity * 0.6f + 0.2f;
        float step = scaled * scaled * scaled * 1.2f;
        return new Rotation(yaw - yaw % step, pitch - pitch % step);
    }

    /** Deterministic, sensitivity-snapped stepping with strict degrees-per-tick limits. */
    public Rotation linearTo(Rotation target, float horizontalSpeed, float verticalSpeed, float sensitivity) {
        float scaled = sensitivity * 0.6f + 0.2f;
        float step = scaled * scaled * scaled * 1.2f;
        float yawDelta = Mth.clamp(Mth.wrapDegrees(target.yaw - yaw), -horizontalSpeed, horizontalSpeed);
        float pitchDelta = Mth.clamp(target.pitch - pitch, -verticalSpeed, verticalSpeed);
        yawDelta = (int) (yawDelta / step) * step;
        pitchDelta = (int) (pitchDelta / step) * step;
        return new Rotation(yaw + yawDelta, Mth.clamp(pitch + pitchDelta, -90.0f, 90.0f));
    }

    private static float random(float min, float max) {
        return min + ThreadLocalRandom.current().nextFloat() * (max - min);
    }
}
