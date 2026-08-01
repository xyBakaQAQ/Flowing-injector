package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

@Patch("net.minecraft.network.Connection")
public class ConnectionPatch {

    /**
     * Packet-send interception: every outgoing packet passes through
     * PacketHooks.onSend (bootstrap bridge). When the handler consumes it
     * (returns true), the vanilla send is skipped. Ungated — the bridge
     * handler decides per packet and costs one static call otherwise.
     */
    @Inject(method = "send",
            desc = "(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V",
            callback = "com/xybakaqaq/flowing/bridge/PacketHooks.onSend(Ljava/lang/Object;)Z",
            callbackArg = 0, returnValue = "")
    public static void intercept() {
    }
}
