package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.client.gui.components.ChatComponent")
public class ChatComponentPatch {

    /** Head-injects {@code return} while the Chat module is enabled (hides the vanilla chat). */
    @Inject(method = "render", desc = "(Lnet/minecraft/client/gui/GuiGraphics;IIIZ)V",
            module = "Chat", returnValue = "")
    public static void render() {
    }
}
