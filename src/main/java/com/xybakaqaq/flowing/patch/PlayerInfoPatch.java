package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Keep the local player's tab-list portrait in sync with the displayed entity skin. */
@Patch("net.minecraft.client.multiplayer.PlayerInfo")
public final class PlayerInfoPatch {
    @Inject(method = "getSkin", desc = "()Lnet/minecraft/client/resources/PlayerSkin;",
            invoke = "java/util/function/Supplier.get()Ljava/lang/Object;",
            callback = "prop-value:flowing.callback.nickname.tabSkin", returnValue = "")
    public static void tabSkin() {}
}
