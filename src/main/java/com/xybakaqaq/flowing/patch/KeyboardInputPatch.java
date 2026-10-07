package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Hook metadata for the input correction callback in RuntimeRotationHooks. */
@Patch("net.minecraft.client.player.KeyboardInput")
public class KeyboardInputPatch {

    @Inject(method = "tick", desc = "()V", at = Inject.At.RETURN,
            callback = ".correctMovementInput()Z", returnValue = "")
    public static void correctMovementInputHook() {
    }
}
