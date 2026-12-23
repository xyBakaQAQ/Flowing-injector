package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.Minecraft")
public class MinecraftPatch {
    @Inject(method = "tick", desc = "()V",
            field = "net/minecraft/client/Minecraft.rightClickDelay:I",
            callback = "prop-value:flowing.callback.fastplace.delay", returnValue = "")
    public static void fastPlaceDelayHook() {}

    /** A module-owned break must not be aborted by vanilla's unheld attack key. */
    @Inject(method = "continueAttack", desc = "(Z)V",
            callback = "prop:flowing.callback.fucker.continueAttack", returnValue = "")
    public static void continueAttackHook() {}

    @Inject(method = "startUseItem", desc = "()V",
            field = "net/minecraft/client/Minecraft.hitResult:Lnet/minecraft/world/phys/HitResult;",
            callback = "prop-value:flowing.callback.ghosthand.useHit", returnValue = "")
    public static void ghostHandUseHit() {}

    /** Keep native glow detection while allowing ESP to add render-only outlines. */
    @Inject(method = "shouldEntityAppearGlowing", desc = "(Lnet/minecraft/world/entity/Entity;)Z",
            invoke = "net/minecraft/world/entity/Entity.isCurrentlyGlowing()Z",
            callback = "prop-receiver:flowing.callback.esp.glow", returnValue = "false")
    public static void glow() {
    }
}
