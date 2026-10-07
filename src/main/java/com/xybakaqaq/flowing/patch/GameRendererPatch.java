package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

@Patch("net.minecraft.client.renderer.GameRenderer")
public class GameRendererPatch {

    /**
     * NoHurtCam: skip the hurt camera tilt entirely. Gated on the
     * flowing.camera.nohurtcam system property.
     */
    @Inject(method = "bobHurt", desc = "(Lcom/mojang/blaze3d/vertex/PoseStack;F)V",
            module = "prop:flowing.camera.nohurtcam", returnValue = "")
    public static void noHurtCam() {
    }

    /**
     * NoNausea: zero the nausea blend factor used for the world-warp in
     * renderLevel (the first getEffectBlendFactor call there — the portal
     * intensity lerp above it is untouched). Gated on the
     * flowing.camera.nonausea system property.
     */
    @Inject(method = "renderLevel", desc = "(Lnet/minecraft/client/DeltaTracker;)V",
            invoke = "net/minecraft/client/player/LocalPlayer.getEffectBlendFactor(Lnet/minecraft/core/Holder;F)F",
            invokeOrdinal = 0, module = "prop:flowing.camera.nonausea", returnValue = "0.0")
    public static void noNausea() {
    }

    // ---- silent rotation raytrace (bridge-free, synthetic members) ----

    public static boolean flowing$pickActive;
    public static float flowing$pickYaw;
    public static float flowing$pickPitch;
    public static float flowing$pickYawO;
    public static float flowing$pickPitchO;
    private static boolean flowing$pickSwapped;
    private static Entity flowing$pickEntity;
    private static float flowing$savedYaw;
    private static float flowing$savedPitch;
    private static float flowing$savedYawO;
    private static float flowing$savedPitchO;

    /** Synthetic member: point the camera entity's rotation at the silent rotation. */
    public boolean prePick() {
        if (!flowing$pickActive) {
            return false;
        }
        Entity camera = Minecraft.getInstance().getCameraEntity();
        if (camera == null || camera != Minecraft.getInstance().player) {
            return false;
        }
        flowing$pickEntity = camera;
        flowing$savedYaw = camera.getYRot();
        flowing$savedPitch = camera.getXRot();
        flowing$savedYawO = camera.yRotO;
        flowing$savedPitchO = camera.xRotO;
        camera.setYRot(flowing$pickYaw);
        camera.setXRot(flowing$pickPitch);
        camera.yRotO = flowing$pickYawO;
        camera.xRotO = flowing$pickPitchO;
        flowing$pickSwapped = true;
        return false;
    }

    /** Synthetic member: restore the camera entity's rotation. */
    public boolean postPick() {
        if (!flowing$pickSwapped) {
            return false;
        }
        Entity camera = flowing$pickEntity;
        if (camera != null) {
            camera.setYRot(flowing$savedYaw);
            camera.setXRot(flowing$savedPitch);
            camera.yRotO = flowing$savedYawO;
            camera.xRotO = flowing$savedPitchO;
        }
        flowing$pickSwapped = false;
        flowing$pickEntity = null;
        return false;
    }

    @Inject(method = "pick", desc = "(F)V",
            callback = ".prePick()Z", returnValue = "")
    public static void prePickHook() {
    }

    @Inject(method = "pick", desc = "(F)V", at = Inject.At.RETURN,
            callback = ".postPick()Z", returnValue = "")
    public static void postPickHook() {
    }
}
