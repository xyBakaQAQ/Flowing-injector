package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.gui.Gui")
public class GuiPatch {
    @Inject(method = "tick", desc = "()V",
            invoke = "net/minecraft/world/entity/player/Inventory.getSelectedItem()Lnet/minecraft/world/item/ItemStack;",
            callback = "prop-value:flowing.callback.hotbar.renderItem", returnValue = "")
    public static void visibleItemName() {}

    @Inject(method = "renderVignette",
            desc = "(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/world/entity/Entity;)V",
            module = "prop:flowing.camera.novignette", returnValue = "")
    public static void noVignette() {}
}
