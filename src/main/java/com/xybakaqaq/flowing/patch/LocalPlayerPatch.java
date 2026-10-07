package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.Minecraft;

/**
 * Silent rotation motion swap, bridge-free: tick() contains both travel()
 * (movement) and sendPosition() (movement packets), so swapping yaw/pitch
 * around it provides server-side silent rotation and movement yaw. Off
 * restores camera rotation during aiStep; Silent also remaps KeyboardInput.
 * The client drives it by writing the flowing$motion* fields via
 * reflection (RotationManager); all logic lives inside LocalPlayer itself.
 */
@Patch("net.minecraft.client.player.LocalPlayer")
public class LocalPlayerPatch {

    public static boolean flowing$motionActive;
    public static float flowing$motionYaw;
    public static float flowing$motionPitch;
    /** 0 = Off, 1 = Strict, 2 = Silent (MovementFix ordinal). */
    public static int flowing$motionFix;
    private static boolean flowing$swapped;
    private static float flowing$savedYaw;
    private static float flowing$savedPitch;

    /** Synthetic member: swap camera rotation -> silent rotation. */
    public boolean preTick() {
        if (!flowing$motionActive) {
            return false;
        }
        LocalPlayer self = (LocalPlayer) (Object) this;
        flowing$savedYaw = self.getYRot();
        flowing$savedPitch = self.getXRot();
        self.setYRot(flowing$motionYaw);
        self.setXRot(flowing$motionPitch);
        flowing$swapped = true;
        return false;
    }

    /** Synthetic member: restore camera rotation. */
    public boolean postTick() {
        if (!flowing$swapped) {
            return false;
        }
        LocalPlayer self = (LocalPlayer) (Object) this;
        self.setYRot(flowing$savedYaw);
        self.setXRot(flowing$savedPitch);
        // LivingEntity.baseTick copied the temporary silent angles into the
        // previous rotation. Keep camera interpolation on this tick's real view.
        self.yRotO = flowing$savedYaw;
        self.xRotO = flowing$savedPitch;
        flowing$swapped = false;
        return false;
    }

    /** Keep first-person hand sway on the camera while physics uses silent rotation. */
    public boolean postApplyInput() {
        if (flowing$swapped && flowing$motionFix != 0) {
            LocalPlayer self = (LocalPlayer) (Object) this;
            if (Minecraft.getInstance().getCameraEntity() == self) {
                self.xBob = self.xBobO + (flowing$savedPitch - self.xBobO) * 0.5F;
                self.yBob = self.yBobO + (flowing$savedYaw - self.yBobO) * 0.5F;
            }
        }
        return false;
    }

    /** Off keeps camera-relative travel/jumps while the outer tick still sends silent rotations. */
    public boolean preAiStep() {
        if (flowing$swapped && flowing$motionFix == 0) {
            LocalPlayer self = (LocalPlayer) (Object) this;
            self.setYRot(flowing$savedYaw);
            self.setXRot(flowing$savedPitch);
        }
        return false;
    }

    public boolean postAiStep() {
        if (flowing$swapped && flowing$motionFix == 0) {
            LocalPlayer self = (LocalPlayer) (Object) this;
            self.setYRot(flowing$motionYaw);
            self.setXRot(flowing$motionPitch);
        }
        return false;
    }

    @Inject(method = "aiStep", desc = "()V", callback = ".preAiStep()Z", returnValue = "")
    public static void preAiStepHook() {
    }

    @Inject(method = "aiStep", desc = "()V", at = Inject.At.RETURN,
            callback = ".postAiStep()Z", returnValue = "")
    public static void postAiStepHook() {
    }

    @Inject(method = "aiStep", desc = "()V",
            invoke = "net/minecraft/client/player/LocalPlayer.canStartSprinting()Z",
            callback = "prop-value:flowing.callback.superknockback.canStart", returnValue = "")
    public static void canStartSprintingHook() {
    }

    @Inject(method = "aiStep", desc = "()V",
            invoke = "net/minecraft/client/player/LocalPlayer.shouldStopRunSprinting()Z",
            callback = "prop-value:flowing.callback.superknockback.shouldStop", returnValue = "")
    public static void shouldStopSprintingHook() {
    }

    @Inject(method = "aiStep", desc = "()V",
            invoke = "net/minecraft/client/player/LocalPlayer.shouldStopSwimSprinting()Z",
            callback = "prop-value:flowing.callback.superknockback.shouldStop", returnValue = "")
    public static void shouldStopSwimSprintingHook() {
    }

    /** Keep vanilla's private sprint cache synchronized with explicit sprint packets. */
    @Inject(method = "sendIsSprintingIfNeeded", desc = "()V",
            field = "net/minecraft/client/player/LocalPlayer.wasSprinting:Z",
            callback = "prop-field:flowing.callback.superknockback.sprintState", returnValue = "")
    public static void sprintStateHook() {
    }

    @Inject(method = "applyInput", desc = "()V", at = Inject.At.RETURN,
            callback = ".postApplyInput()Z", returnValue = "")
    public static void postApplyInputHook() {
    }

    @Inject(method = "tick", desc = "()V",
            callback = ".preTick()Z", returnValue = "")
    public static void preTickHook() {
    }

    @Inject(method = "tick", desc = "()V", at = Inject.At.RETURN,
            callback = ".postTick()Z", returnValue = "")
    public static void postTickHook() {
    }
}
