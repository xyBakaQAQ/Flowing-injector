package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Use the effective hotbar slot for held-item behavior without changing visible selection. */
@Patch("net.minecraft.world.entity.player.Inventory")
public class InventoryPatch {
    @Inject(method = "getSelectedItem", desc = "()Lnet/minecraft/world/item/ItemStack;",
            field = "net/minecraft/world/entity/player/Inventory.selected:I",
            callback = "prop-value:flowing.callback.inventory.serverSlot", returnValue = "")
    public static void selectedItemHook() {}

    @Inject(method = "setSelectedItem", desc = "(Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;",
            field = "net/minecraft/world/entity/player/Inventory.selected:I",
            callback = "prop-value:flowing.callback.inventory.serverSlot", returnValue = "")
    public static void setSelectedItemHook() {}

    @Inject(method = "removeFromSelected", desc = "(Z)Lnet/minecraft/world/item/ItemStack;",
            field = "net/minecraft/world/entity/player/Inventory.selected:I",
            callback = "prop-value:flowing.callback.inventory.serverSlot", returnValue = "")
    public static void removeSelectedHook() {}

    @Inject(method = "tick", desc = "()V",
            field = "net/minecraft/world/entity/player/Inventory.selected:I",
            callback = "prop-value:flowing.callback.inventory.serverSlot", returnValue = "")
    public static void heldItemTickHook() {}
}
