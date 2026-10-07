package com.xybakaqaq.flowing.patch;

import java.util.function.Function;
import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;

/** Observe incoming state and guard world transitions on the game thread. */
@Patch("net.minecraft.client.multiplayer.ClientPacketListener")
public class ClientPacketListenerPatch {
    public boolean observeMotion(ClientboundSetEntityMotionPacket packet) {
        Object handler = System.getProperties().get(
                "flowing.callback.net.minecraft.client.multiplayer.ClientPacketListener.observeMotion");
        if (handler instanceof Function<?, ?>) {
            @SuppressWarnings("unchecked")
            Function<Object, Object> callback = (Function<Object, Object>) handler;
            callback.apply(packet);
        }
        return false;
    }

    public boolean observeIncoming(Packet<?> packet) {
        Object handler = System.getProperties().get(
                "flowing.callback.net.minecraft.client.multiplayer.ClientPacketListener.observeIncoming");
        if (handler instanceof Function<?, ?>) {
            @SuppressWarnings("unchecked")
            Function<Object, Object> callback = (Function<Object, Object>) handler;
            callback.apply(packet);
        }
        return false;
    }

    public boolean beforeWorldChange() {
        Object handler = System.getProperties().get(
                "flowing.callback.net.minecraft.client.multiplayer.ClientPacketListener.beforeWorldChange");
        if (handler instanceof Function<?, ?>) {
            @SuppressWarnings("unchecked")
            Function<Object, Object> callback = (Function<Object, Object>) handler;
            callback.apply(this);
        }
        return false;
    }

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
            at = Inject.At.RETURN,
            callback = ".observeIncoming(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void positionHook() {}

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
