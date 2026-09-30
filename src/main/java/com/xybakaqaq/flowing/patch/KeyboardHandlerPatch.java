package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Consume ClickGUI's bind before screens, vanilla key mappings and key input events. */
@Patch("net.minecraft.client.KeyboardHandler")
public class KeyboardHandlerPatch {
    @Inject(method = "keyPress", desc = "(JIIII)V",
            callback = "prop:flowing.callback.keyPress", returnValue = "")
    public static void keyPressHook() {}
}
