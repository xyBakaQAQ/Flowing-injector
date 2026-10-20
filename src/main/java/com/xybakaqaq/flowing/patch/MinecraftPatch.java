package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.Minecraft")
public class MinecraftPatch {
    /** A module-owned break must not be aborted by vanilla's unheld attack key. */
    @Inject(method = "continueAttack", desc = "(Z)V",
            callback = "prop:flowing.callback.fucker.continueAttack", returnValue = "")
    public static void continueAttackHook() {}

    /** Keep native glow detection while allowing ESP to add render-only outlines. */
    @Inject(method = "shouldEntityAppearGlowing", desc = "(Lnet/minecraft/world/entity/Entity;)Z",
            invoke = "net/minecraft/world/entity/Entity.isCurrentlyGlowing()Z",
            callback = "prop-receiver:flowing.callback.esp.glow", returnValue = "false")
    public static void glow() {
    }
}
