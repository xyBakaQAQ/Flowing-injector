package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** Observe incoming state and guard world transitions on the game thread. */
@Patch("net.minecraft.client.multiplayer.ClientPacketListener")
public class ClientPacketListenerPatch {
    @Inject(method = "handleLogin",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundLoginPacket;)V",
            callback = ".beforeWorldChange()Z", returnValue = "")
    public static void beforeLoginHook() {}

    @Inject(method = "handleRespawn",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundRespawnPacket;)V",
            callback = ".beforeWorldChange()Z", returnValue = "")
    public static void beforeRespawnHook() {}

    @Inject(method = "handleLogin",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundLoginPacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeIncoming(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void loginHook() {}

    @Inject(method = "handleRespawn",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundRespawnPacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeIncoming(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void respawnHook() {}

    @Inject(method = "handleContainerContent",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundContainerSetContentPacket;)V",
            at = Inject.At.RETURN,
            callback = "prop-observe:flowing.callback.inventory.contents", returnValue = "")
    public static void containerContentsHook() {}

    @Inject(method = "handleSetEntityMotion",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundSetEntityMotionPacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeMotion(Lnet/minecraft/network/protocol/game/ClientboundSetEntityMotionPacket;)Z",
            callbackArg = 0, returnValue = "")
    public static void motionHook() {}

    @Inject(method = "handleMovePlayer",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundPlayerPositionPacket;)V",
            callback = "prop-observe:flowing.callback.rotation.positionBefore", returnValue = "")
    public static void beforePositionHook() {}

    @Inject(method = "handleMovePlayer",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundPlayerPositionPacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeIncoming(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void positionHook() {}

    @Inject(method = "handleRotatePlayer",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundPlayerRotationPacket;)V",
            callback = "prop-observe:flowing.callback.rotation.beforeCorrection", returnValue = "")
    public static void beforeRotationHook() {}

    @Inject(method = "handleRotatePlayer",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundPlayerRotationPacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeIncoming(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void rotationHook() {}

    @Inject(method = "handleSetHealth",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundSetHealthPacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeIncoming(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void healthHook() {}

    @Inject(method = "handleDamageEvent",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundDamageEventPacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeIncoming(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void damageHook() {}

    @Inject(method = "handleExplosion",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundExplodePacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeIncoming(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void explosionHook() {}
}
