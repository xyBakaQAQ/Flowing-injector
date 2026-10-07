package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Keep the visible held item and equip animation tied to the visible hotbar selection. */
@Patch("net.minecraft.client.renderer.ItemInHandRenderer")
public class ItemInHandRendererPatch {
    @Inject(method = "tick", desc = "()V",
            invoke = "net/minecraft/client/player/LocalPlayer.getMainHandItem()Lnet/minecraft/world/item/ItemStack;",
            callback = "prop-value:flowing.callback.hotbar.renderItem", returnValue = "")
    public static void renderItemHook() {}

    @Inject(method = "tick", desc = "()V",
            invoke = "net/minecraft/client/player/LocalPlayer.getAttackStrengthScale(F)F",
            callback = "prop-value:flowing.callback.hotbar.renderCooldown", returnValue = "")
    public static void renderCooldownHook() {}
}
