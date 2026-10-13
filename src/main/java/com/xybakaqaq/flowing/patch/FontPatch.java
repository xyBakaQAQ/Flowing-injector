package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Central text rendering hooks, including GUI, tab list and world name labels. */
@Patch("net.minecraft.client.gui.Font")
public final class FontPatch {
    @Inject(method = "prepareText", desc = "(Ljava/lang/String;FFIZI)Lnet/minecraft/client/gui/Font$PreparedText;",
            callback = "prop-argument:flowing.callback.nickname.string", returnValue = "")
    public static void stringText() {}

    @Inject(method = "prepareText", desc = "(Lnet/minecraft/util/FormattedCharSequence;FFIZI)Lnet/minecraft/client/gui/Font$PreparedText;",
            callback = "prop-argument:flowing.callback.nickname.sequence", returnValue = "")
    public static void formattedText() {}

    @Inject(method = "drawInBatch8xOutline",
            desc = "(Lnet/minecraft/util/FormattedCharSequence;FFIILorg/joml/Matrix4f;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            callback = "prop-argument:flowing.callback.nickname.sequence", returnValue = "")
    public static void outlinedText() {}
}
