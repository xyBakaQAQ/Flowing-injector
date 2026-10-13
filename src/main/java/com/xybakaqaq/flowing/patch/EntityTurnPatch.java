package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** LocalPlayer inherits this turn method; FreeLook consumes only the current player's mouse turn. */
@Patch("net.minecraft.world.entity.Entity")
public class EntityTurnPatch {
    @Inject(method = "turn", desc = "(DD)V",
            callback = "prop-this:flowing.callback.freelook.turn", returnValue = "")
    public static void freeLookTurnHook() {}
}
