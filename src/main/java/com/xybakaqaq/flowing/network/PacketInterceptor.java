package com.xybakaqaq.flowing.network;

import java.lang.reflect.Field;
import java.util.function.Function;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

import com.xybakaqaq.flowing.Flowing;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;

/**
 * Client-side dispatch for outgoing packets. ConnectionPatch weaves
 * {@code if (this.flowing$intercept(packet)) return;} into
 * {@code Connection#send} and reads the handler from a synthetic static field
 * on Connection, assigned here via reflection.
 * Return true from a consumer = the packet is swallowed (vanilla send skipped).
 */
public final class PacketInterceptor {

    /** Guards against re-intercepting packets we send as replacements ourselves. */
    private static final ThreadLocal<Boolean> SENDING = ThreadLocal.withInitial(() -> false);

    private PacketInterceptor() {
    }

    /** Assigns the send handler on Connection's synthetic field. Called once from AgentMain. */
    public static void init() {
        System.getProperties().put("flowing.callback.net.minecraft.network.Connection.intercept",
                (Function<Object, Boolean>) packet -> {
                    try {
                        return onSend(packet);
                    } catch (Throwable t) {
                        Flowing.LOGGER.warn("Packet callback failed", t);
                        return false;
                    }
                });
        if (System.getProperties().containsKey("flowing.instrumentation")) {
            return;
        }
        try {
            Field field = Class.forName("net.minecraft.network.Connection").getField("flowing$sendHandler");
            field.set(null, (Function<Object, Boolean>) PacketInterceptor::onSend);
        } catch (Throwable t) {
            Flowing.LOGGER.warn("flowing$sendHandler not found, packet interception disabled", t);
        }
    }

    /** Sends a packet without passing through the interceptor again. */
    public static void sendSilently(Packet<?> packet) {
        SENDING.set(true);
        try {
            Minecraft.getInstance().getConnection().send(packet);
        } finally {
            SENDING.set(false);
        }
    }

    private static boolean onSend(Object packet) {
        if (SENDING.get()) {
            return false;
        }

        // Silent rotations: movement packets carry the server-side rotation instead of the camera's
        if (RotationManager.isRotating()) {
            Rotation silent = RotationManager.getSentRotation();
            if (silent != null) {
                if (packet instanceof ServerboundMovePlayerPacket.Rot rot) {
                    RotationManager.markSent(silent);
                    sendSilently(new ServerboundMovePlayerPacket.Rot(
                            silent.yaw(), silent.pitch(), rot.isOnGround(), rot.horizontalCollision()));
                    return true;
                }
                if (packet instanceof ServerboundMovePlayerPacket.PosRot posRot) {
                    RotationManager.markSent(silent);
                    sendSilently(new ServerboundMovePlayerPacket.PosRot(
                            posRot.getX(0), posRot.getY(0), posRot.getZ(0),
                            silent.yaw(), silent.pitch(), posRot.isOnGround(), posRot.horizontalCollision()));
                    return true;
                }
            }
        }

        return packet instanceof Packet<?> outgoing && InvMove.interceptContainerPacket(outgoing);
    }
}
