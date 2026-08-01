package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.renderer.LightTexture")
public class LightTexturePatch {

    /**
     * Zeroday-style fullbright, adapted to 1.21.8: replaces the gamma read in
     * updateLightTexture (the second Double.floatValue call — the first is
     * darknessEffectScale) with 15.0 while FullBright is enabled.
     */
    @Inject(method = "updateLightTexture", desc = "(F)V",
            invoke = "java/lang/Double.floatValue()F", invokeOrdinal = 1,
            module = "FullBright", returnValue = "15.0")
    public static void gamma() {
    }
}
