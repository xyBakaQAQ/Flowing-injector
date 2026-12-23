package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Preserve the base skin, then apply local overrides after EC's skin replacement. */
@Patch("net.minecraft.client.multiplayer.PlayerInfo")
public final class PlayerInfoPatch {
    @Inject(method = "getSkin", desc = "()Lnet/minecraft/client/resources/PlayerSkin;",
            invoke = "java/util/function/Supplier.get()Ljava/lang/Object;",
            callback = "prop-value:flowing.callback.easecation.baseSkin", returnValue = "")
    public static void baseSkin() {}

    @Inject(method = "getSkin", desc = "()Lnet/minecraft/client/resources/PlayerSkin;",
            at = Inject.At.RETURN, callback = "prop-result:flowing.callback.player.skin", returnValue = "")
    public static void tabSkin() {}
}
