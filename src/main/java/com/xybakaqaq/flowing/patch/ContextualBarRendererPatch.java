package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Keep experience, locator and mount-jump bars aligned with the active hotbar layout. */
@Patch("net.minecraft.client.gui.contextualbar.ContextualBarRenderer")
public class ContextualBarRendererPatch {
    @Inject(method = "top", desc = "(Lcom/mojang/blaze3d/platform/Window;)I",
            invoke = "com/mojang/blaze3d/platform/Window.getGuiScaledHeight()I",
            callback = "prop-value:flowing.callback.hud.statusHeight", returnValue = "")
    public static void barHeight() {}

    @Inject(method = "renderExperienceLevel", desc = "(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/gui/Font;I)V",
            invoke = "net/minecraft/client/gui/GuiGraphics.guiHeight()I",
            callback = "prop-value:flowing.callback.hud.statusHeight", returnValue = "")
    public static void levelHeight() {}
}
