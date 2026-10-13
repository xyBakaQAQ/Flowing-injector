package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Replace only the local player's displayed skin, including the no-player-info fallback. */
@Patch("net.minecraft.client.player.AbstractClientPlayer")
public final class AbstractClientPlayerPatch {
    @Inject(method = "getSkin", desc = "()Lnet/minecraft/client/resources/PlayerSkin;",
            invoke = "net/minecraft/client/multiplayer/PlayerInfo.getSkin()Lnet/minecraft/client/resources/PlayerSkin;",
            callback = "prop-value:flowing.callback.nickname.playerSkin", returnValue = "")
    public static void playerSkin() {}

    @Inject(method = "getSkin", desc = "()Lnet/minecraft/client/resources/PlayerSkin;",
            invoke = "net/minecraft/client/resources/DefaultPlayerSkin.get(Ljava/util/UUID;)Lnet/minecraft/client/resources/PlayerSkin;",
            callback = "prop-value:flowing.callback.nickname.playerSkin", returnValue = "")
    public static void defaultSkin() {}
}
