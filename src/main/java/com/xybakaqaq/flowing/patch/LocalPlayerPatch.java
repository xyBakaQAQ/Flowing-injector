package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Hook metadata; movement and camera state live in RuntimeRotationHooks. */
@Patch("net.minecraft.client.player.LocalPlayer")
public class LocalPlayerPatch {

    @Inject(method = "move", desc = "(Lnet/minecraft/world/entity/MoverType;Lnet/minecraft/world/phys/Vec3;)V",
            callback = "prop-argument-all:flowing.callback.targetstrafe.move", callbackArg = 1, returnValue = "")
    public static void targetStrafeMoveHook() {}

    @Inject(method = "sendPosition", desc = "()V",
            field = "net/minecraft/client/player/LocalPlayer.yRotLast:F",
            callback = "prop-field:flowing.callback.rotation.sentYaw", returnValue = "")
    public static void sentYawHook() {}

    @Inject(method = "sendPosition", desc = "()V",
            field = "net/minecraft/client/player/LocalPlayer.xRotLast:F",
            callback = "prop-field:flowing.callback.rotation.sentPitch", returnValue = "")
    public static void sentPitchHook() {}

    @Inject(method = "aiStep", desc = "()V", callback = ".preAiStep()Z", returnValue = "")
    public static void preAiStepHook() {
    }

    @Inject(method = "aiStep", desc = "()V", at = Inject.At.RETURN,
            callback = ".postAiStep()Z", returnValue = "")
    public static void postAiStepHook() {
    }

    @Inject(method = "aiStep", desc = "()V",
            invoke = "net/minecraft/client/player/LocalPlayer.canStartSprinting()Z",
            callback = "prop-value:flowing.callback.sprint.canStart", returnValue = "")
    public static void canStartSprintingHook() {
    }

    @Inject(method = "aiStep", desc = "()V",
            invoke = "net/minecraft/client/player/LocalPlayer.shouldStopRunSprinting()Z",
            callback = "prop-value:flowing.callback.sprint.shouldStop", returnValue = "")
    public static void shouldStopSprintingHook() {
    }

    @Inject(method = "aiStep", desc = "()V",
            invoke = "net/minecraft/client/player/LocalPlayer.shouldStopSwimSprinting()Z",
            callback = "prop-value:flowing.callback.sprint.shouldStop", returnValue = "")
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
