package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Measures and wraps the same protected text that Font renders. */
@Patch("net.minecraft.client.StringSplitter")
public final class StringSplitterPatch {
    @Inject(method = "stringWidth", desc = "(Ljava/lang/String;)F",
            callback = "prop-argument:flowing.callback.nickname.string", returnValue = "")
    public static void stringWidth() {}

    @Inject(method = "stringWidth", desc = "(Lnet/minecraft/network/chat/FormattedText;)F",
            callback = "prop-argument:flowing.callback.nickname.text", returnValue = "")
    public static void componentWidth() {}

    @Inject(method = "stringWidth", desc = "(Lnet/minecraft/util/FormattedCharSequence;)F",
            callback = "prop-argument:flowing.callback.nickname.sequence", returnValue = "")
    public static void sequenceWidth() {}

    @Inject(method = "splitLines",
            desc = "(Lnet/minecraft/network/chat/FormattedText;ILnet/minecraft/network/chat/Style;Ljava/util/function/BiConsumer;)V",
            callback = "prop-argument:flowing.callback.nickname.text", returnValue = "")
    public static void componentLines() {}

    @Inject(method = "splitLines",
            desc = "(Ljava/lang/String;ILnet/minecraft/network/chat/Style;)Ljava/util/List;",
            callback = "prop-argument:flowing.callback.nickname.string", returnValue = "")
    public static void stringLines() {}

    @Inject(method = "headByWidth",
            desc = "(Lnet/minecraft/network/chat/FormattedText;ILnet/minecraft/network/chat/Style;)Lnet/minecraft/network/chat/FormattedText;",
            callback = "prop-argument:flowing.callback.nickname.text", returnValue = "")
    public static void componentHead() {}

    @Inject(method = "componentStyleAtWidth", desc = "(Lnet/minecraft/network/chat/FormattedText;I)Lnet/minecraft/network/chat/Style;",
            callback = "prop-argument:flowing.callback.nickname.text", returnValue = "")
    public static void componentStyle() {}

    @Inject(method = "componentStyleAtWidth", desc = "(Lnet/minecraft/util/FormattedCharSequence;I)Lnet/minecraft/network/chat/Style;",
            callback = "prop-argument:flowing.callback.nickname.sequence", returnValue = "")
    public static void sequenceStyle() {}
}
