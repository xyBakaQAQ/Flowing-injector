package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Apply display overrides after every skin provider, including the no-player-info fallback. */
@Patch("net.minecraft.client.player.AbstractClientPlayer")
public final class AbstractClientPlayerPatch {
    @Inject(method = "getSkin", desc = "()Lnet/minecraft/client/resources/PlayerSkin;",
            at = Inject.At.RETURN, callback = "prop-result:flowing.callback.player.skin", returnValue = "")
    public static void playerSkin() {}
}
