package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.renderer.LevelRenderer")
public class LevelRendererPatch {
    /** Override only the color used by the native entity outline buffer. */
    @Inject(method = "renderEntities",
            desc = "(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource$BufferSource;Lnet/minecraft/client/Camera;Lnet/minecraft/client/DeltaTracker;Ljava/util/List;)V",
            invoke = "net/minecraft/world/entity/Entity.getTeamColor()I",
            callback = "prop-receiver:flowing.callback.esp.color", returnValue = "0")
    public static void outlineColor() {
    }
}
