package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.Minecraft")
public class MinecraftPatch {
    /** Keep native glow detection while allowing ESP to add render-only outlines. */
    @Inject(method = "shouldEntityAppearGlowing", desc = "(Lnet/minecraft/world/entity/Entity;)Z",
            invoke = "net/minecraft/world/entity/Entity.isCurrentlyGlowing()Z",
            callback = "prop-receiver:flowing.callback.esp.glow", returnValue = "false")
    public static void glow() {
    }
}
