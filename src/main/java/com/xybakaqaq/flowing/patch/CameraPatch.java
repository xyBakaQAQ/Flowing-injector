package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.Camera")
public class CameraPatch {

    /**
     * CameraNoClip: skip the third-person camera collision zoom-out by
     * returning the requested distance unchanged. Gated on the
     * flowing.camera.noclip system property (pushed by the Camera module).
     */
    @Inject(method = "getMaxZoom", desc = "(F)F",
            module = "prop:flowing.camera.noclip", returnValue = "arg0")
    public static void noClip() {
    }
}
