package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Adapt movement checks and keep editing input empty through vanilla movement consumption. */
@Patch("net.minecraft.client.player.ClientInput")
public class ClientInputPatch {
    @Inject(method = "makeJump", desc = "()V",
            callback = "prop-this:flowing.callback.clickgui.makeJump", returnValue = "")
    public static void blockEditingJumpHook() {}

    @Inject(method = "getMoveVector", desc = "()Lnet/minecraft/world/phys/Vec2;",
            field = "net/minecraft/client/player/ClientInput.moveVector:Lnet/minecraft/world/phys/Vec2;",
            callback = "prop-field:flowing.callback.clickgui.movementVector", returnValue = "")
    public static void blockEditingMovementHook() {}

    @Inject(method = "hasForwardImpulse", desc = "()Z",
            field = "net/minecraft/world/phys/Vec2.y:F",
            callback = "prop-value:flowing.callback.sprint.forwardImpulse", returnValue = "")
    public static void omnidirectionalSprintHook() {}
}
