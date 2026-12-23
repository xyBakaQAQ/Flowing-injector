package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Adjust logical game time after the server tick-rate provider; UI real time remains separate. */
@Patch("net.minecraft.client.DeltaTracker$Timer")
public final class DeltaTrackerPatch {
    @Inject(method = "advanceGameTime", desc = "(J)I",
            invoke = "it/unimi/dsi/fastutil/floats/FloatUnaryOperator.apply(F)F",
            callback = "prop-value:flowing.callback.speed.tickLength", returnValue = "")
    public static void tickLength() {}
}
