package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

import net.minecraft.network.protocol.Packet;

/**
 * Packet-send interception, bridge-free: the handler field and the intercept
 * logic are copied into Connection itself as synthetic members, so the woven
 * call is a plain same-class invoke. The client assigns
 * {@code Connection.flowing$sendHandler} via reflection; when it returns true
 * the packet is swallowed.
 */
@Patch("net.minecraft.network.Connection")
public class ConnectionPatch {

    /** Object packet -> true = consume. Assigned by the client (PacketInterceptor). */
    public static java.util.function.Function<Object, Boolean> flowing$sendHandler;

    /** Synthetic instance member copied into Connection. */
    public boolean intercept(Packet<?> packet) {
        try {
            return flowing$sendHandler != null && Boolean.TRUE.equals(flowing$sendHandler.apply(packet));
        } catch (Throwable t) {
            return false; // never break the game's network pipeline
        }
    }

    @Inject(method = "send",
            desc = "(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V",
            callback = ".intercept(Lnet/minecraft/network/protocol/Packet;)Z",
            callbackArg = 0, returnValue = "")
    public static void interceptHook() {
    }
}
