package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Adapt client health values and the direction of sprint-jump acceleration. */
@Patch("net.minecraft.world.entity.LivingEntity")
public final class LivingEntityPatch {
    @Inject(method = "jumpFromGround", desc = "()V",
            invoke = "net/minecraft/world/entity/LivingEntity.getJumpPower()F",
            callback = "prop-value:flowing.callback.speed.jumpPower", returnValue = "")
    public static void speedJumpHook() {}

    @Inject(method = "getHealth", desc = "()F", invoke = "java/lang/Float.floatValue()F",
            callback = "prop-value:flowing.callback.ec.health", returnValue = "")
    public static void healthHook() {}

    @Inject(method = "getMaxHealth", desc = "()F",
            invoke = "net/minecraft/world/entity/LivingEntity.getAttributeValue(Lnet/minecraft/core/Holder;)D",
            callback = "prop-value:flowing.callback.ec.maxHealth", returnValue = "")
    public static void maxHealthHook() {}

    @Inject(method = "jumpFromGround", desc = "()V",
            invoke = "net/minecraft/world/entity/LivingEntity.getYRot()F",
            callback = "prop-value:flowing.callback.sprint.jumpYaw", returnValue = "")
    public static void sprintJumpYawHook() {}
}
