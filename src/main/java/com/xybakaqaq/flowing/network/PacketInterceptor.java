package com.xybakaqaq.flowing.network;

import java.util.function.Function;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelFutureListener;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;

import com.xybakaqaq.flowing.Flowing;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.impl.combat.FakeLag;
import com.xybakaqaq.flowing.modules.impl.combat.Velocity;
import com.xybakaqaq.flowing.modules.impl.player.BlockIn;
import com.xybakaqaq.flowing.modules.impl.player.Blink;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;

/**
 * Client-side dispatch for outgoing packets. ConnectionPatch passes the sending
 * connection, packet and send options through a JDK callback in both loading paths.
 * Return true from a consumer = the packet is swallowed (vanilla send skipped).
 */
public final class PacketInterceptor {

    /** Guards against re-intercepting packets we send as replacements ourselves. */
    private static final ThreadLocal<Boolean> SENDING = ThreadLocal.withInitial(() -> false);

    private PacketInterceptor() {
    }

    /** Install connection callbacks shared by startup and hot attachment. */
    public static void init() {
        System.getProperties().put("flowing.callback.net.minecraft.network.Connection.receive",
                (Function<Object, Boolean>) value -> {
                    try {
                        Object[] args = (Object[]) value;
                        ChannelHandlerContext context = (ChannelHandlerContext) args[0];
                        return context.handler() instanceof Connection source
                                && Velocity.interceptIncoming(source, (Packet<?>) args[1]);
                    } catch (Throwable t) {
                        Flowing.LOGGER.warn("Incoming packet callback failed", t);
                        return false;
                    }
                });
        System.getProperties().put("flowing.callback.net.minecraft.network.Connection.intercept",
                (Function<Object, Boolean>) value -> {
                    try {
                        Object[] args = (Object[]) value;
                        return onSend((Connection) args[0], (Packet<?>) args[1],
                                (ChannelFutureListener) args[2], (Boolean) args[3]);
                    } catch (Throwable t) {
                        Flowing.LOGGER.warn("Packet callback failed", t);
                        return false;
                    }
                });
    }

    /** Sends a packet without passing through the interceptor again. */
    public static void sendSilently(Packet<?> packet) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null) return;
        sendSilently(connection.getConnection(), packet, null, true);
    }

    /** Drain pending movement/slot changes first, then send a time-sensitive block action. */
    public static void sendMiningAction(ServerboundPlayerActionPacket packet) {
        FakeLag.flushGameplay();
        Blink.flushGameplay();
        sendSilently(packet);
    }

    /** Replay on the original connection with its original completion listener and flush flag. */
    public static void sendSilently(Connection source, Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        boolean sending = SENDING.get();
        SENDING.set(true);
        try {
            source.send(packet, listener, flush);
            markSent(packet);
        } finally {
            SENDING.set(sending);
        }
    }

    private static boolean onSend(Connection source, Packet<?> outgoing, ChannelFutureListener listener, boolean flush) {
        if (SENDING.get() || source.getSending() != PacketFlow.SERVERBOUND
                || !(source.getPacketListener() instanceof ClientPacketListener)) {
            return false;
        }

        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            // An asynchronous barrier may be followed immediately by a protocol change.
            // Drain to the cached owner before sending it; never delay it onto another thread.
            return FakeLag.interceptAsync(source, outgoing, listener, flush);
        }
        ClientPacketListener connection = mc.getConnection();
        if (connection == null || source != connection.getConnection()) return false;

        if (InvMove.interceptContainerPacket(outgoing)) return true;
        // LocalPlayer's rotation hook covers both physics and sendPosition. Rewriting
        // yaw here would also affect unrelated movement/correction packets, and would
        // send silent yaw even if the physics hook failed to install.
        if (Blink.intercept(outgoing, listener, flush) || FakeLag.intercept(outgoing, listener, flush)) return true;
        markSent(outgoing);
        return false;
    }

    /** Queuing a rotation is not delivery; retain each packet's original angle during replay. */
    private static void markSent(Packet<?> packet) {
        if (packet instanceof ServerboundPlayerActionPacket action
                && action.getAction() == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK) {
            BlockIn.observeBroken(action.getPos());
        }
        if (packet instanceof ServerboundMovePlayerPacket movement && movement.hasRotation()) {
            RotationManager.markSent(new Rotation(movement.getYRot(0), movement.getXRot(0)));
        }
    }
}
