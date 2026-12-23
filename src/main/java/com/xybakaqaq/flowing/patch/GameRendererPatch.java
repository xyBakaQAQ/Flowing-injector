package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Camera and picking hook metadata; rotation snapshots live in RuntimeRotationHooks. */
@Patch("net.minecraft.client.renderer.GameRenderer")
public class GameRendererPatch {
    @Inject(method = "pick", desc = "(Lnet/minecraft/world/entity/Entity;DDF)Lnet/minecraft/world/phys/HitResult;",
            at = Inject.At.RETURN, callback = "prop-result:flowing.callback.ghosthand.pick", returnValue = "")
    public static void ghostHandPick() {}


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

    @Inject(method = "pick", desc = "(F)V",
            callback = ".prePick()Z", returnValue = "")
    public static void prePickHook() {
    }

    @Inject(method = "pick", desc = "(F)V", at = Inject.At.RETURN,
            callback = ".postPick()Z", returnValue = "")
    public static void postPickHook() {
    }
}
