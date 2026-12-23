package com.xybakaqaq.flowing.utils.rotations;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

/**
 * Stores the target and prepared silent rotation used by RuntimeRotationHooks.
 * Its callbacks read this state for movement, packet rotation and interaction raycasts,
 * while preserving the player's camera view.
 */
public final class RotationManager {

    private static Rotation target;          // set by a module, expires after one tick
    private static float hSpeed = 90.0f;
    private static float vSpeed = 90.0f;
    private static int priority = Integer.MIN_VALUE;
    private static MovementFix targetMovementFix = MovementFix.STRICT;
    private static MovementFix activeMovementFix = MovementFix.OFF;
    private static boolean linearTarget;
    private static boolean advancedForPlacement;
    private static RotationSmoothing targetSmoothing;
    private static RotationSmoothing activeSmoothing;
    private static String activeMode;
    private static Entity targetEntity;

    private static Rotation sentRotation;    // prepared angle used by movement and aiming
    private static Rotation prevSentRotation;
    private static Rotation lastSent;        // last rotation actually emitted in a packet

    private RotationManager() {
    }

    /**
     * Sets (or refreshes) the silent rotation target for this tick. When
     * several modules compete, the higher {@code modulePriority} wins; ties go
     * to the later caller.
     */
    public static void setTarget(Rotation rotation, float horizontalSpeed, float verticalSpeed,
                                 int modulePriority) {
        setTarget(rotation, horizontalSpeed, verticalSpeed, modulePriority, MovementFix.STRICT);
    }

    public static void setTarget(Rotation rotation, float horizontalSpeed, float verticalSpeed,
                                 int modulePriority, MovementFix movementFix) {
        if (modulePriority < priority && (target != null || advancedForPlacement)) {
            return;
        }
        target = rotation;
        hSpeed = horizontalSpeed;
        vSpeed = verticalSpeed;
        priority = modulePriority;
        targetMovementFix = movementFix;
        linearTarget = false;
        targetSmoothing = null;
        targetEntity = null;
    }

    public static void setLinearTarget(Rotation rotation, float horizontalSpeed, float verticalSpeed,
                                       int modulePriority, MovementFix movementFix) {
        if ((target != null || advancedForPlacement) && modulePriority < priority) return;
        setTarget(rotation, horizontalSpeed, verticalSpeed, modulePriority, movementFix);
        linearTarget = true;
    }

    public static void setTarget(Rotation rotation, float horizontalSpeed, float verticalSpeed,
                                 int modulePriority, MovementFix movementFix, RotationSmoothing smoothing,
                                 Entity entity) {
        if ((target != null || advancedForPlacement) && modulePriority < priority) return;
        setTarget(rotation, horizontalSpeed, verticalSpeed, modulePriority, movementFix);
        targetSmoothing = smoothing;
        targetEntity = entity;
    }

    /** Convenience overload with default priority 0 and instant speed. */
    public static void setTarget(Rotation rotation) {
        setTarget(rotation, 90.0f, 90.0f, 0);
    }

    /** @return whether a module is steering rotations right now. */
    public static boolean isRotating() {
        return sentRotation != null;
    }

    /** @return the prepared silent angle; packet delivery is tracked by getLastSentRotation(). */
    public static Rotation getSentRotation() {
        return sentRotation;
    }

    /** Records a rotation that just reached the server (via the interceptor). */
    public static void markSent(Rotation rotation) {
        lastSent = rotation;
    }

    /** Last intercepted rotation delivered to the connection, for placement ray checks. */
    public static Rotation getLastSentRotation() {
        return lastSent;
    }

    /** Release only the requesting module's prepared angle while preserving actual packet history. */
    public static void release(RotationSmoothing owner) {
        if (target != null && targetSmoothing != owner) return;
        if (activeSmoothing != owner && targetSmoothing != owner) return;
        Rotation delivered = lastSent;
        reset();
        lastSent = delivered;
    }

    /** Start a low-priority correction reset only when no module owns this tick's rotation. */
    public static boolean startFromServerCorrection(Rotation rotation) {
        if (target != null || advancedForPlacement) return false;
        sentRotation = prevSentRotation = rotation;
        activeSmoothing = null;
        activeMode = null;
        return true;
    }

    /** Advances the silent rotation read by RuntimeRotationHooks. Called after module ticks. */
    public static void tick() {
        boolean alreadyAdvanced = advancedForPlacement;
        advancedForPlacement = false;
        if (alreadyAdvanced && target == null) {
            priority = Integer.MIN_VALUE;
            return;
        }
        advance();
    }

    /** Prepare this tick's placement rotation before input/interaction instead of one frame later. */
    public static Rotation advanceForPlacement() {
        return advanceForInteraction();
    }

    /** Prepare this tick's attack ray without advancing the same target again on the post-tick. */
    public static Rotation advanceForAttack() {
        return advanceForInteraction();
    }

    private static Rotation advanceForInteraction() {
        if (target == null) return sentRotation;
        int acceptedPriority = priority;
        advance();
        if (sentRotation != null) {
            advancedForPlacement = true;
            // Keep this tick's priority even though the target has been consumed.
            priority = acceptedPriority;
        }
        return sentRotation;
    }

    private static void advance() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) {
            reset();
            return;
        }
        if (target == null) {
            reset();
            return;
        }
        if (sentRotation == null) {
            sentRotation = Rotation.player(); // start from the camera rotation
        }
        // A different module or smoothing mode starts with zero angular velocity.
        Rotation previous = activeSmoothing == targetSmoothing && targetSmoothing != null
                && targetSmoothing.mode().equals(activeMode) && prevSentRotation != null ? prevSentRotation : sentRotation;
        prevSentRotation = sentRotation;
        sentRotation = targetSmoothing != null
                ? targetSmoothing.process(sentRotation, previous, target, hSpeed, vSpeed,
                        mc.options.sensitivity().get().floatValue(), targetEntity)
                : linearTarget
                ? sentRotation.linearTo(target, hSpeed, vSpeed, mc.options.sensitivity().get().floatValue())
                : sentRotation.smoothTo(target, hSpeed, vSpeed);
        activeSmoothing = targetSmoothing;
        activeMode = targetSmoothing == null ? null : targetSmoothing.mode();
        activeMovementFix = targetMovementFix;
        target = null;
        priority = Integer.MIN_VALUE;
    }

    /** Clearing the prepared rotation deactivates RuntimeRotationHooks on its next callback. */
    private static void reset() {
        target = null;
        advancedForPlacement = false;
        linearTarget = false;
        targetSmoothing = activeSmoothing = null;
        activeMode = null;
        targetEntity = null;
        sentRotation = null;
        prevSentRotation = null;
        lastSent = null;
        activeMovementFix = MovementFix.OFF;
        priority = Integer.MIN_VALUE;
    }

    public static MovementFix getActiveMovementFix() {
        return activeMovementFix;
    }

    /** The yaw movement should use while correction is enabled. */
    public static Float getMovementYaw() {
        return sentRotation != null && activeMovementFix != MovementFix.OFF ? sentRotation.yaw() : null;
    }

    /** The rotation pick/attack raycasts should use. */
    public static Rotation getRayTraceRotation() {
        return sentRotation;
    }

    /** Rotation for the local player model, independent of the camera. */
    public static Rotation getAnimationRotation() {
        return sentRotation;
    }

    /** Previous tick's model rotation, for partial-tick interpolation. */
    public static Rotation getPrevAnimationRotation() {
        return prevSentRotation;
    }
}
