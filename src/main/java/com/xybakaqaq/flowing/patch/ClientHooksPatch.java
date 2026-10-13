package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Runs after every movement-input event listener, before LocalPlayer consumes the updated input. */
@Patch("net.neoforged.neoforge.client.ClientHooks")
public class ClientHooksPatch {
    @Inject(method = "onMovementInputUpdate",
            desc = "(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/client/player/ClientInput;)V",
            at = Inject.At.RETURN,
            callback = "prop-observe:flowing.callback.clickgui.afterInputEvent", returnValue = "")
    public static void finishEditingInputHook() {}
}
