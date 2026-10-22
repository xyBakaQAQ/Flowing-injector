package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.world.entity.player.Player")
public class PlayerPatch {
    @Inject(method = "maybeBackOffFromEdge",
            desc = "(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/entity/MoverType;)Lnet/minecraft/world/phys/Vec3;",
            invoke = "net/minecraft/world/entity/player/Player.isStayingOnGroundSurface()Z",
            callback = "prop-value:flowing.callback.safewalk.ground", returnValue = "")
    public static void safeWalkHook() {}

    @Inject(method = "getName", desc = "()Lnet/minecraft/network/chat/Component;",
            invoke = "com/mojang/authlib/GameProfile.getName()Ljava/lang/String;",
            callback = "prop-value:flowing.callback.ec.playerName", returnValue = "")
    public static void playerNameHook() {}

    @Inject(method = "getDisplayName", desc = "()Lnet/minecraft/network/chat/Component;",
            invoke = "net/minecraft/world/scores/PlayerTeam.formatNameForTeam(Lnet/minecraft/world/scores/Team;Lnet/minecraft/network/chat/Component;)Lnet/minecraft/network/chat/MutableComponent;",
            callback = "prop-value:flowing.callback.ec.playerDisplayName", returnValue = "")
    public static void playerDisplayNameHook() {}

    @Inject(method = "attack", desc = "(Lnet/minecraft/world/entity/Entity;)V",
            callback = "prop-observe:flowing.callback.keepsprint.beforeAttack", returnValue = "")
    public static void beforeAttackHook() {}

    @Inject(method = "attack", desc = "(Lnet/minecraft/world/entity/Entity;)V",
            invoke = "net/minecraft/world/entity/player/Player.isSprinting()Z",
            callback = "prop-value:flowing.callback.keepsprint.attackSprinting", returnValue = "")
    public static void attackSprintingHook() {}

    @Inject(method = "attack", desc = "(Lnet/minecraft/world/entity/Entity;)V",
            invoke = "net/minecraft/world/phys/Vec3.multiply(DDD)Lnet/minecraft/world/phys/Vec3;",
            callback = "prop-value:flowing.callback.keepsprint.attackMotion", returnValue = "")
    public static void attackMotionHook() {}

    @Inject(method = "attack", desc = "(Lnet/minecraft/world/entity/Entity;)V", at = Inject.At.RETURN,
            callback = "prop-observe:flowing.callback.keepsprint.afterAttack", returnValue = "")
    public static void afterAttackHook() {}
}
