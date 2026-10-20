package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Adapt EC's health-tag values at the normal client getters. Synced metadata stays intact. */
@Patch("net.minecraft.world.entity.LivingEntity")
public final class LivingEntityPatch {
    @Inject(method = "getHealth", desc = "()F", invoke = "java/lang/Float.floatValue()F",
            callback = "prop-value:flowing.callback.ec.health", returnValue = "")
    public static void healthHook() {}

    @Inject(method = "getMaxHealth", desc = "()F",
            invoke = "net/minecraft/world/entity/LivingEntity.getAttributeValue(Lnet/minecraft/core/Holder;)D",
            callback = "prop-value:flowing.callback.ec.maxHealth", returnValue = "")
    public static void maxHealthHook() {}
}
