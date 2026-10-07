package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/**
 * Connection-aware callbacks through JDK Function, shared by startup and hot attachment.
 * No fields or helper methods are added to Minecraft's Connection class.
 */
@Patch("net.minecraft.network.Connection")
public class ConnectionPatch {

    @Inject(method = "send",
            desc = "(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V",
            callback = "prop-this:flowing.callback.net.minecraft.network.Connection.intercept",
            returnValue = "")
    public static void interceptHook() {
    }

    /** Runs before vanilla dispatches an incoming packet or schedules its game-thread handler. */
    @Inject(method = "channelRead0",
            desc = "(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            callback = "prop:flowing.callback.net.minecraft.network.Connection.receive",
            returnValue = "")
    public static void receiveHook() {
    }
}
