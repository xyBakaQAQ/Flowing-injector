package com.xybakaqaq.flowing.utils.rotations;

import java.lang.reflect.Field;

import com.xybakaqaq.flowing.Flowing;
import net.minecraft.client.Minecraft;

/**
 * Silent rotation core, ported from OpenZen's RotationHandler: modules set a
 * target every tick, and the prepared silent rotation (sentRotation) converges on
 * it with GCD-snapped smoothing. The camera is never touched.
 *
 * <p>Delivery is bridge-free: synthetic members woven into LocalPlayer (tick
 * swap = movement yaw + silent movement packets), KeyboardInput (Silent input
 * correction) and GameRenderer (silent raytrace) read the flowing$ fields pushed
 * here via reflection. Movement packets retain the angle used by local physics.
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
    }

    public static void setLinearTarget(Rotation rotation, float horizontalSpeed, float verticalSpeed,
                                       int modulePriority, MovementFix movementFix) {
        if ((target != null || advancedForPlacement) && modulePriority < priority) return;
        setTarget(rotation, horizontalSpeed, verticalSpeed, modulePriority, movementFix);
        linearTarget = true;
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

    /** Advances the silent rotation and pushes it to the woven swap members. Called after module ticks. */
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
        prevSentRotation = sentRotation;
        sentRotation = linearTarget
                ? sentRotation.linearTo(target, hSpeed, vSpeed, mc.options.sensitivity().get().floatValue())
                : sentRotation.smoothTo(target, hSpeed, vSpeed);
        activeMovementFix = targetMovementFix;
        target = null;
        priority = Integer.MIN_VALUE;
        pushFields();
    }

    private static void reset() {
        target = null;
        advancedForPlacement = false;
        linearTarget = false;
        sentRotation = null;
        prevSentRotation = null;
        lastSent = null;
        activeMovementFix = MovementFix.OFF;
        priority = Integer.MIN_VALUE;
        pushFields(); // deactivate the swaps
    }

    // ---- driving the woven synthetic members (LocalPlayerPatch / GameRendererPatch) ----

    private static Field motionActive;
    private static Field motionYaw;
    private static Field motionPitch;
    private static Field motionFix;
    private static Field inputActive;
    private static Field inputCameraYaw;
    private static Field inputYaw;
    private static Field pickActive;
    private static Field pickYaw;
    private static Field pickPitch;
    private static Field pickYawO;
    private static Field pickPitchO;
    private static boolean motionFailureLogged;
    private static boolean pickFailureLogged;

    /** Mirrors sentRotation into the synthetic fields the woven swap members read. */
    private static void pushFields() {
        // Hot attachment uses JDK callbacks; no fields can be added to loaded classes.
        if (System.getProperties().containsKey("flowing.instrumentation")) {
            return;
        }
        pushMotionFields();
        pushPickFields();
    }

    private static void pushMotionFields() {
        try {
            if (motionActive == null) {
                Class<?> localPlayer = Class.forName("net.minecraft.client.player.LocalPlayer");
                Class<?> keyboardInput = Class.forName("net.minecraft.client.player.KeyboardInput");
                // Resolve the whole movement/input group before caching any fields.
                Field resolvedMotionActive = localPlayer.getField("flowing$motionActive");
                Field resolvedMotionYaw = localPlayer.getField("flowing$motionYaw");
                Field resolvedMotionPitch = localPlayer.getField("flowing$motionPitch");
                Field resolvedMotionFix = localPlayer.getField("flowing$motionFix");
                Field resolvedInputActive = keyboardInput.getField("flowing$inputActive");
                Field resolvedInputCameraYaw = keyboardInput.getField("flowing$inputCameraYaw");
                Field resolvedInputYaw = keyboardInput.getField("flowing$inputYaw");
                motionYaw = resolvedMotionYaw;
                motionPitch = resolvedMotionPitch;
                motionFix = resolvedMotionFix;
                inputActive = resolvedInputActive;
                inputCameraYaw = resolvedInputCameraYaw;
                inputYaw = resolvedInputYaw;
                motionActive = resolvedMotionActive;
            }
            boolean active = sentRotation != null && Minecraft.getInstance().player != null;
            motionActive.setBoolean(null, false);
            inputActive.setBoolean(null, false);
            motionFix.setInt(null, activeMovementFix.ordinal());
            if (active) {
                motionYaw.setFloat(null, sentRotation.yaw());
                motionPitch.setFloat(null, sentRotation.pitch());
                inputYaw.setFloat(null, sentRotation.yaw());
                inputCameraYaw.setFloat(null, Minecraft.getInstance().player.getYRot());
                inputActive.setBoolean(null, activeMovementFix == MovementFix.SILENT);
                motionActive.setBoolean(null, true);
            }
            motionFailureLogged = false;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError t) {
            deactivate(motionActive);
            deactivate(inputActive);
            if (!motionFailureLogged) {
                Flowing.LOGGER.warn("Rotation movement/input hooks unavailable; will retry", t);
                motionFailureLogged = true;
            }
        }
    }

    private static void pushPickFields() {
        try {
            if (pickActive == null) {
                Class<?> gameRenderer = Class.forName("net.minecraft.client.renderer.GameRenderer");
                Field resolvedPickActive = gameRenderer.getField("flowing$pickActive");
                Field resolvedPickYaw = gameRenderer.getField("flowing$pickYaw");
                Field resolvedPickPitch = gameRenderer.getField("flowing$pickPitch");
                Field resolvedPickYawO = gameRenderer.getField("flowing$pickYawO");
                Field resolvedPickPitchO = gameRenderer.getField("flowing$pickPitchO");
                pickYaw = resolvedPickYaw;
                pickPitch = resolvedPickPitch;
                pickYawO = resolvedPickYawO;
                pickPitchO = resolvedPickPitchO;
                pickActive = resolvedPickActive;
            }
            boolean active = sentRotation != null && Minecraft.getInstance().player != null;
            pickActive.setBoolean(null, false);
            if (active) {
                Rotation prev = prevSentRotation != null ? prevSentRotation : sentRotation;
                pickYaw.setFloat(null, sentRotation.yaw());
                pickPitch.setFloat(null, sentRotation.pitch());
                pickYawO.setFloat(null, prev.yaw());
                pickPitchO.setFloat(null, prev.pitch());
                pickActive.setBoolean(null, true);
            }
            pickFailureLogged = false;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError t) {
            deactivate(pickActive);
            if (!pickFailureLogged) {
                Flowing.LOGGER.warn("Rotation raytrace hook unavailable; will retry", t);
                pickFailureLogged = true;
            }
        }
    }

    private static void deactivate(Field field) {
        if (field == null) return;
        try {
            field.setBoolean(null, false);
        } catch (IllegalAccessException | RuntimeException | LinkageError ignored) {
            // Keep the original hook initialization failure as the useful diagnostic.
        }
    }

    /** Refresh the camera yaw after mouse input, before LocalPlayer's rotation swap. */
    public static void prepareMovementInput() {
        pushFields();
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
