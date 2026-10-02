package com.xybakaqaq.flowing.patch;

import java.util.function.Function;
import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;

/** Observes motion after vanilla's thread check and application; never consumes the packet. */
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

    @Inject(method = "handleSetEntityMotion",
            desc = "(Lnet/minecraft/network/protocol/game/ClientboundSetEntityMotionPacket;)V",
            at = Inject.At.RETURN,
            callback = ".observeMotion(Lnet/minecraft/network/protocol/game/ClientboundSetEntityMotionPacket;)Z",
            callbackArg = 0, returnValue = "")
    public static void motionHook() {}
}
