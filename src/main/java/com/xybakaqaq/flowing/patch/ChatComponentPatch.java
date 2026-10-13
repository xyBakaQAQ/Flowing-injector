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

    @Inject(method = "addMessageToDisplayQueue", desc = "(Lnet/minecraft/client/GuiMessage;)V",
            field = "net/minecraft/client/Minecraft.font:Lnet/minecraft/client/gui/Font;",
            callback = "prop-value:flowing.callback.chat.font", returnValue = "")
    public static void wrappingFont() {}

    @Inject(method = "getClickedComponentStyleAt", desc = "(DD)Lnet/minecraft/network/chat/Style;",
            field = "net/minecraft/client/Minecraft.font:Lnet/minecraft/client/gui/Font;",
            callback = "prop-value:flowing.callback.chat.font", returnValue = "")
    public static void clickFont() {}

    @Inject(method = "getTagIconLeft", desc = "(Lnet/minecraft/client/GuiMessage$Line;)I",
            field = "net/minecraft/client/Minecraft.font:Lnet/minecraft/client/gui/Font;",
            callback = "prop-value:flowing.callback.chat.font", returnValue = "")
    public static void tagFont() {}

    @Inject(method = "addMessageToDisplayQueue", desc = "(Lnet/minecraft/client/GuiMessage;)V",
            invoke = "net/minecraft/client/gui/components/ChatComponent.getWidth()I",
            callback = "prop-value:flowing.callback.chat.width", returnValue = "")
    public static void wrappingWidth() {}

    @Inject(method = "addMessageToDisplayQueue", desc = "(Lnet/minecraft/client/GuiMessage;)V",
            invoke = "net/minecraft/client/gui/components/ComponentRenderUtils.wrapComponents(Lnet/minecraft/network/chat/FormattedText;ILnet/minecraft/client/gui/Font;)Ljava/util/List;",
            callback = "prop-value:flowing.callback.chat.lines", returnValue = "")
    public static void wrappedLines() {}

    @Inject(method = "screenToChatX", desc = "(D)D",
            callback = "prop-argument:flowing.callback.chat.x", returnValue = "")
    public static void mouseX() {}

    @Inject(method = "screenToChatY", desc = "(D)D",
            callback = "prop-argument:flowing.callback.chat.y", returnValue = "")
    public static void mouseY() {}

    @Inject(method = "getLinesPerPage", desc = "()I", module = "Chat", returnValue = "12")
    public static void visibleLines() {}
}
