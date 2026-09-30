package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

import net.minecraft.client.player.LocalPlayer;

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
        flowing$swapped = false;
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

    @Inject(method = "tick", desc = "()V",
            callback = ".preTick()Z", returnValue = "")
    public static void preTickHook() {
    }

    @Inject(method = "tick", desc = "()V", at = Inject.At.RETURN,
            callback = ".postTick()Z", returnValue = "")
    public static void postTickHook() {
    }
}
