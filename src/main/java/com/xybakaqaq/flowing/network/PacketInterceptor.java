package com.xybakaqaq.flowing.network;

import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;

import com.xybakaqaq.flowing.bridge.PacketHooks;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;

/**
 * Client-side dispatch for outgoing packets. Woven into
 * {@code net.minecraft.network.Connection#send} via ConnectionPatch, calls
 * reach here through the bootstrap bridge ({@link PacketHooks}).
 * Return true from a consumer = the packet is swallowed (vanilla send skipped).
 */
public final class PacketInterceptor {

    private PacketInterceptor() {
    }

    /** Registers the send handler on the bridge. Called once from AgentMain. */
    public static void init() {
        PacketHooks.sendHandler = PacketInterceptor::onSend;
    }

    private static boolean onSend(Object packet) {
        // InvMove StopOnAction: container clicks are buffered while moving
        if (packet instanceof ServerboundContainerClickPacket click && InvMove.shouldBufferClickSlotPacket()) {
            InvMove.bufferPacket(click);
            return true;
        }
        return false;
    }
}
