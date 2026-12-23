package com.xybakaqaq.flowing.patch.EaseCation;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Resolve both stages after ViaBedrock's renderer selection, including its early returns. */
@Patch("net.minecraft.client.renderer.entity.EntityRenderDispatcher")
public final class EntityRenderDispatcherPatch {
    @Inject(method = "getRenderer",
            desc = "(Lnet/minecraft/world/entity/Entity;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = Inject.At.RETURN, callback = "prop-result:flowing.callback.easecation.renderer", returnValue = "")
    public static void entityRenderer() {}

    @Inject(method = "getRenderer",
            desc = "(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;)Lnet/minecraft/client/renderer/entity/EntityRenderer;",
            at = Inject.At.RETURN, callback = "prop-result:flowing.callback.easecation.renderer", returnValue = "")
    public static void stateRenderer() {}
}
