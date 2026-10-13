package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.Camera")
public class CameraPatch {

    /**
     * CameraNoClip: skip the third-person camera collision zoom-out by
     * returning the requested distance unchanged. Gated on the
     * flowing.camera.noclip system property (pushed by the Camera module).
     */
    @Inject(method = "getMaxZoom", desc = "(F)F",
            module = "prop:flowing.camera.noclip", returnValue = "arg0")
    public static void noClip() {
    }

    /** Keep third-person positioning correct even if vanilla perspective is cycled mid-session. */
    @Inject(method = "setup", desc = "(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
            callback = "prop-argument:flowing.callback.freelook.detached", callbackArg = 2, returnValue = "")
    public static void freeLookDetachedHook() {}

    @Inject(method = "setup", desc = "(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
            callback = "prop-argument:flowing.callback.freelook.mirrored", callbackArg = 3, returnValue = "")
    public static void freeLookMirroredHook() {}

    /** The interpolated minecart branch does not fire ComputeCameraAngles in Minecraft 1.21.8. */
    @Inject(method = "setup", desc = "(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
            invoke = "net/minecraft/world/entity/Entity.getViewYRot(F)F",
            callback = "prop-value:flowing.callback.freelook.yaw", returnValue = "")
    public static void freeLookMinecartYawHook() {}

    @Inject(method = "setup", desc = "(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/world/entity/Entity;ZZF)V",
            invoke = "net/minecraft/world/entity/Entity.getViewXRot(F)F",
            callback = "prop-value:flowing.callback.freelook.pitch", returnValue = "")
    public static void freeLookMinecartPitchHook() {}
}
