package com.xybakaqaq.flowing.modules.impl.player;

import java.util.ArrayDeque;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.combat.FakeLag;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.network.PacketInterceptor;
import io.netty.channel.ChannelFutureListener;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;

/** Holds movement until release or until a gameplay action needs the current position. */
public final class Blink extends Module {
    private static final int MAX_PACKETS = 512;
    private final NumberSetting pulse = addSetting(new NumberSetting("PulseTicks", 0, 0, 200, 1));
    private final ArrayDeque<QueuedPacket> queue = new ArrayDeque<>();
    private ClientPacketListener listener;
    private LocalPlayer player;
    private ClientLevel level;
    private int queuedAt;
    private int correctionTick = Integer.MIN_VALUE;

    public Blink() {
        super("Blink", "Buffer movement until release, an interaction or a pulse", Category.PLAYER);
    }

    @Override
    protected void onEnable() {
        discard();
        FakeLag.flushGameplay();
    }

    @Override
    protected void onDisable() {
        if (synchronizeSession()) flush(false);
        discard();
    }

    @Override
    public boolean runsBeforeTick() { return true; }

    @Override
    public void onTick() {
        if (!synchronizeSession() || queue.isEmpty()) return;
        int interval = pulse.getValue().intValue();
        if (interval > 0 && player.tickCount - queuedAt >= interval) flush(false);
    }

    public static boolean takesMovement() {
        Blink module = ModuleManager.getInstance().getModule(Blink.class);
        return module != null && module.isEnabled() && mc.player != null && mc.level != null
                && mc.getConnection() != null && mc.player.isAlive() && !mc.player.isPassenger()
                && !mc.player.isSpectator();
    }

    public static boolean intercept(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        Blink module = ModuleManager.getInstance().getModule(Blink.class);
        if (module == null || !module.isEnabled() || !module.synchronizeSession()) return false;
        if (packet instanceof ServerboundKeepAlivePacket || packet instanceof ServerboundChunkBatchReceivedPacket) return false;
        if (packet instanceof ServerboundAcceptTeleportationPacket) {
            module.beforeCorrection();
            return false;
        }
        if (!takesMovement() || module.correctionTick == mc.player.tickCount || packet.isTerminal() || !isMovement(packet)) {
            module.flush(false);
            return false;
        }
        if (module.queue.size() >= MAX_PACKETS) module.flush(false);
        if (module.queue.isEmpty()) module.queuedAt = mc.player.tickCount;
        module.queue.addLast(new QueuedPacket(packet, listener, flush));
        return true;
    }

    private static boolean isMovement(Packet<?> packet) {
        if (packet instanceof ServerboundMovePlayerPacket || packet instanceof ServerboundClientTickEndPacket
                || packet instanceof ServerboundPlayerInputPacket) return true;
        return packet instanceof ServerboundPlayerCommandPacket command && switch (command.getAction()) {
            case START_SPRINTING, STOP_SPRINTING -> true;
            default -> false;
        };
    }

    public static void onCorrection() {
        Blink module = ModuleManager.getInstance().getModule(Blink.class);
        if (module != null && module.isEnabled() && module.synchronizeSession()) module.beforeCorrection();
    }

    public static void flushGameplay() {
        Blink module = ModuleManager.getInstance().getModule(Blink.class);
        if (module != null && module.isEnabled() && module.synchronizeSession()) module.flush(false);
    }

    private void beforeCorrection() {
        // Preserve input/sprint state already applied locally, never old positions or tick markers.
        flush(true);
        correctionTick = player.tickCount;
    }

    public static void beforeWorldChange() {
        Blink module = ModuleManager.getInstance().getModule(Blink.class);
        if (module != null && mc.isSameThread()) module.discard();
    }

    private boolean synchronizeSession() {
        if (listener != mc.getConnection() || player != mc.player || level != mc.level) {
            discard();
            listener = mc.getConnection();
            player = mc.player;
            level = mc.level;
        }
        if (listener != null && player != null && level != null && player.isAlive()
                && listener.getConnection().isConnected() && listener.getConnection().getPacketListener() == listener) return true;
        discard();
        return false;
    }

    private void flush(boolean correction) {
        if (queue.isEmpty()) return;
        Connection connection = listener.getConnection();
        try {
            while (!queue.isEmpty()) {
                QueuedPacket next = queue.removeFirst();
                if (correction && (next.packet instanceof ServerboundMovePlayerPacket
                        || next.packet instanceof ServerboundClientTickEndPacket)) continue;
                PacketInterceptor.sendSilently(connection, next.packet, next.listener, next.flush);
            }
            connection.flushChannel();
        } finally {
            queue.clear();
        }
    }

    private void discard() {
        queue.clear();
        listener = null;
        player = null;
        level = null;
        correctionTick = Integer.MIN_VALUE;
    }

    private record QueuedPacket(Packet<?> packet, ChannelFutureListener listener, boolean flush) {}
}
