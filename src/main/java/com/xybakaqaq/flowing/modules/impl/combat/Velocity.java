package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.ArrayDeque;
import java.util.concurrent.ThreadLocalRandom;
import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.combat.JumpResetState;
import net.minecraft.ReportedException;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchStartPacket;
import net.minecraft.network.protocol.game.ClientboundDebugSamplePacket;
import net.minecraft.network.protocol.game.ClientboundDeleteChatPacket;
import net.minecraft.network.protocol.game.ClientboundDisguisedChatPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerChatPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Input;

/**
 * JumpReset requests a vanilla sprint jump; Lag defers incoming gameplay and Ping after local knockback.
 * Hooks stay installed, so toggling never retransforms packet classes.
 */
public final class Velocity extends Module {
    private static final int MAX_QUEUED_PACKETS = 512;
    private static final ThreadLocal<Boolean> REPLAYING = ThreadLocal.withInitial(() -> false);

    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "JumpReset", "JumpReset", "Lag"));
    private final NumberSetting chance = addSetting(new NumberSetting("Chance", 100, 0, 100, 1));
    private final BooleanSetting byHits = addSetting(new BooleanSetting("JumpByReceivedHits", false));
    private final NumberSetting minHits = addSetting(new NumberSetting("MinHitsUntilJump", 2, 0, 10, 1));
    private final NumberSetting maxHits = addSetting(new NumberSetting("MaxHitsUntilJump", 2, 0, 10, 1));
    private final BooleanSetting byDelay = addSetting(new BooleanSetting("JumpByDelay", true));
    private final NumberSetting minTicks = addSetting(new NumberSetting("MinUntilJump", 2, 0, 20, 1));
    private final NumberSetting maxTicks = addSetting(new NumberSetting("MaxUntilJump", 2, 0, 20, 1));
    private final NumberSetting lagTimeMin = addSetting(new NumberSetting("LagTimeMin", 5, 1, 20, 1));
    private final NumberSetting lagTimeMax = addSetting(new NumberSetting("LagTimeMax", 5, 1, 20, 1));
    private final BooleanSetting lagJumpReset = addSetting(new BooleanSetting("LagJumpReset", false));
    private final BooleanSetting considerExplosion = addSetting(new BooleanSetting("ConsiderExplosion", true));
    private final JumpResetState state = new JumpResetState();
    private LocalPlayer session;
    private int hitsUntilJump, ticksUntilJump;
    private int lastInputTick = Integer.MIN_VALUE;
    private String lastMode = "JumpReset";

    // All incoming-thread state is published by the client under this lock. Packet handlers
    // never inspect player/world state on Netty; even the local entity id is a cached value.
    private final Object queueLock = new Object();
    private final ArrayDeque<Packet<?>> packets = new ArrayDeque<>();
    private ClientPacketListener ownerListener;
    private Connection ownerConnection;
    private LocalPlayer ownerPlayer;
    private ClientLevel ownerLevel;
    private int localPlayerId = Integer.MIN_VALUE;
    private boolean lagActive;
    private boolean explosionsActive;
    private int minLagTicks = 5, maxLagTicks = 5;
    private boolean shouldLag;
    private int lagTicks;
    private int jumpWindowTicks;
    private boolean passUntilTick;
    private boolean drainScheduled;
    private long drainSerial;

    public Velocity() {
        super("Velocity", "Reduces knockback using sprint jump resets or delayed incoming packets", Category.COMBAT);
        for (var setting : getSettings()) {
            if (setting == mode) continue;
            boolean lagSetting = setting == lagTimeMin || setting == lagTimeMax
                    || setting == lagJumpReset || setting == considerExplosion;
            setting.inGroup(lagSetting ? "Lag" : "JumpReset")
                    .visibleWhen(() -> mode.is(lagSetting ? "Lag" : "JumpReset"));
        }
        minHits.visibleWhen(() -> mode.is("JumpReset") && byHits.isEnabled());
        maxHits.visibleWhen(() -> mode.is("JumpReset") && byHits.isEnabled());
        minTicks.visibleWhen(() -> mode.is("JumpReset") && byDelay.isEnabled() && !byHits.isEnabled());
        maxTicks.visibleWhen(() -> mode.is("JumpReset") && byDelay.isEnabled() && !byHits.isEnabled());
    }

    @Override
    protected void onEnable() {
        reset();
        lastMode = mode.getValue();
        synchronized (queueLock) {
            clearLag();
            synchronizeSession();
            publishLagSettings();
        }
    }

    @Override
    protected void onDisable() {
        synchronized (queueLock) {
            lagActive = false;
            synchronizeSession();
            flushQueue(false);
        }
        reset();
    }

    private void reset() {
        session = mc.player;
        state.reset();
        lastInputTick = Integer.MIN_VALUE;
        randomizeCooldown();
    }

    private void randomizeCooldown() {
        hitsUntilJump = sample(minHits, maxHits);
        ticksUntilJump = sample(minTicks, maxTicks);
    }

    private static int sample(NumberSetting min, NumberSetting max) {
        int a = min.getValue().intValue(), b = max.getValue().intValue();
        return ThreadLocalRandom.current().nextInt(Math.min(a, b), Math.max(a, b) + 1);
    }

    /** Called after vanilla handles the motion packet, on the client thread. */
    public static void observeMotion(ClientboundSetEntityMotionPacket packet) {
        Velocity module = ModuleManager.getInstance().getModule(Velocity.class);
        if (module == null || !module.isEnabled() || !module.mode.is("JumpReset")
                || mc.player == null || packet.getId() != mc.player.getId()) return;
        if (module.session != mc.player) module.reset();
        module.state.observeMotion(packet.getXa(), packet.getYa(), packet.getZa());
    }

    /** Runs after KeyboardInput.tick, before vanilla processes jumping. No key bindings are held. */
    public static void correctInput(ClientInput input) {
        Velocity module = ModuleManager.getInstance().getModule(Velocity.class);
        if (module == null || !module.isEnabled()) return;
        if (module.mode.is("Lag")) {
            module.correctLagInput(input);
            return;
        }
        if (!module.mode.is("JumpReset")) return;
        if (module.session != mc.player) module.reset();
        if (mc.player == null || mc.level == null || input != mc.player.input) return;
        if (mc.screen != null || InvMove.shouldDisableSprint() || !mc.player.isAlive() || mc.player.isSpectator() || mc.player.isPassenger()
                || mc.player.getAbilities().flying || mc.player.isInWater() || mc.player.isInLava()
                || mc.player.isFallFlying()) {
            module.state.reset();
            return;
        }
        if (module.lastInputTick == mc.player.tickCount) return;
        module.lastInputTick = mc.player.tickCount;
        boolean jump = module.state.update(mc.player.hurtTime, mc.player.onGround(), mc.player.isSprinting(),
                module.byHits.isEnabled(), module.hitsUntilJump, module.byDelay.isEnabled(), module.ticksUntilJump,
                ThreadLocalRandom.current().nextDouble(100) < module.chance.getValue());
        if (jump) {
            Input keys = input.keyPresses;
            input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                    true, keys.shift(), keys.sprint());
            module.randomizeCooldown();
        }
    }

    /** Connection HEAD hook: true means this packet must not enter vanilla dispatch yet. */
    public static boolean interceptIncoming(Connection source, Packet<?> packet) {
        if (REPLAYING.get()) return false;
        Velocity module = ModuleManager.getInstance().getModule(Velocity.class);
        return module != null && module.interceptPacket(source, packet);
    }

    private boolean interceptPacket(Connection source, Packet<?> packet) {
        synchronized (queueLock) {
            if (source != ownerConnection || ownerListener == null
                    || source.getPacketListener() != ownerListener) return false;
            if (mustDrop(packet)) {
                // Disconnect is handled directly on Netty, so waiting for a client drain would
                // replay stale gameplay after disconnection. Unknown terminal flow also passes.
                clearLag();
                lagActive = false;
                passUntilTick = true;
                return false;
            }
            if (mustFlush(packet)) {
                endLagAndScheduleDrain();
                return false;
            }
            if (!lagActive || passUntilTick || !isOrderedTraffic(packet) || isIndependentTraffic(packet)) return false;
            if (hasKnockback(packet)) {
                shouldLag = true;
                lagTicks = ThreadLocalRandom.current().nextInt(minLagTicks, maxLagTicks + 1);
            }
            if (!shouldLag) return false;
            if (packets.size() >= MAX_QUEUED_PACKETS) {
                endLagAndScheduleDrain();
                return false;
            }
            packets.addLast(packet);
            return true;
        }
    }

    /** Runs first in ClientTick.Pre, including while disabled, before modules and movement input. */
    public static void tickLag() {
        Velocity module = ModuleManager.getInstance().getModule(Velocity.class);
        if (module == null) return;
        synchronized (module.queueLock) {
            if (!module.synchronizeSession()) return;
            if (!module.lastMode.equals(module.mode.getValue())) {
                module.reset();
                module.lastMode = module.mode.getValue();
            }
            module.publishLagSettings();
            if (!module.lagActive) {
                module.flushQueue(false);
                return;
            }
            // The scheduled drain must stay ahead of vanilla's scheduled correction packet.
            if (module.drainScheduled) return;
            module.passUntilTick = false;
            if (module.jumpWindowTicks > 0) module.jumpWindowTicks--;
            if (module.shouldLag && --module.lagTicks <= 0) module.flushQueue(true);
        }
    }

    /** Existing incoming RETURN hooks run on the client after vanilla/replayed state changes. */
    public static void afterIncoming(Packet<?> packet) {
        Velocity module = ModuleManager.getInstance().getModule(Velocity.class);
        if (module == null || !mc.isSameThread()) return;
        synchronized (module.queueLock) {
            if (!module.synchronizeSession()) return;
            module.publishLagSettings();
            if (!module.lagActive && !REPLAYING.get()) module.flushQueue(false);
        }
    }

    private void correctLagInput(ClientInput input) {
        synchronized (queueLock) {
            if (!synchronizeSession() || input != mc.player.input || jumpWindowTicks == 0
                    || !lagJumpReset.isEnabled() || InvMove.shouldDisableSprint()
                    || !mc.player.isAlive() || !mc.player.onGround() || !mc.player.isSprinting()) return;
            Input keys = input.keyPresses;
            input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                    true, keys.shift(), keys.sprint());
            jumpWindowTicks = 0;
        }
    }

    private boolean hasKnockback(Packet<?> packet) {
        if (packet instanceof BundlePacket<?> bundle) {
            for (Packet<?> child : bundle.subPackets()) if (hasKnockback(child)) return true;
            return false;
        }
        return packet instanceof ClientboundSetEntityMotionPacket motion && motion.getId() == localPlayerId
                || explosionsActive && packet instanceof ClientboundExplodePacket explosion
                    && explosion.playerKnockback().isPresent();
    }

    private boolean mustDrop(Packet<?> packet) {
        if (packet instanceof BundlePacket<?> bundle) {
            for (Packet<?> child : bundle.subPackets()) if (mustDrop(child)) return true;
            return false;
        }
        return packet instanceof ClientboundDisconnectPacket
                || packet.isTerminal() && !(packet instanceof ClientboundStartConfigurationPacket);
    }

    private boolean mustFlush(Packet<?> packet) {
        if (packet instanceof BundlePacket<?> bundle) {
            // Bundles stay atomic. A chat/control child makes the whole bundle pass after
            // draining, instead of moving its children past each other or delaying a heartbeat.
            for (Packet<?> child : bundle.subPackets()) {
                if (mustFlush(child) || !isOrderedTraffic(child) || isIndependentTraffic(child)) return true;
            }
            return false;
        }
        return packet instanceof ClientboundPlayerPositionPacket || packet instanceof ClientboundRespawnPacket
                || packet instanceof ClientboundLoginPacket || packet instanceof ClientboundStartConfigurationPacket
                || packet instanceof ClientboundSetHealthPacket health && health.getHealth() <= 0
                || packet instanceof ClientboundPlayerCombatKillPacket kill && kill.playerId() == localPlayerId;
    }

    private static boolean isIndependentTraffic(Packet<?> packet) {
        // Loading acknowledgements and debug flow handlers run directly on Netty in vanilla.
        // Passing them immediately also prevents a queued drain from reordering these handlers.
        return packet instanceof ClientboundSystemChatPacket || packet instanceof ClientboundPlayerChatPacket
                || packet instanceof ClientboundDisguisedChatPacket || packet instanceof ClientboundDeleteChatPacket
                || packet instanceof ClientboundChunkBatchStartPacket || packet instanceof ClientboundChunkBatchFinishedPacket
                || packet instanceof ClientboundDebugSamplePacket
                || packet instanceof ClientboundSoundPacket sound && sound.getSound().value() == SoundEvents.PLAYER_HURT;
    }

    private static boolean isOrderedTraffic(Packet<?> packet) {
        // Ping is a synchronous game-thread transaction even though its class is in common.
        // Replaying it after the queued knockback lets vanilla send Pong only after applying
        // that knockback. KeepAlive and protocol transitions still use their normal paths.
        return packet instanceof ClientboundPingPacket
                || packet.getClass().getPackageName().equals("net.minecraft.network.protocol.game");
    }

    /** Must run on the client with queueLock held; a queue never crosses listener/player/world identities. */
    private boolean synchronizeSession() {
        ClientPacketListener listener = mc.getConnection();
        if (listener != ownerListener || mc.player != ownerPlayer || mc.level != ownerLevel) {
            clearLag();
            ownerListener = listener;
            ownerConnection = listener != null ? listener.getConnection() : null;
            ownerPlayer = mc.player;
            ownerLevel = mc.level;
            localPlayerId = ownerPlayer != null ? ownerPlayer.getId() : Integer.MIN_VALUE;
            lagActive = false;
            if (session != mc.player) reset();
        }
        if (!sameSession()) {
            clearLag();
            lagActive = false;
            return false;
        }
        return true;
    }

    private boolean sameSession() {
        return ownerListener != null && ownerListener == mc.getConnection() && ownerPlayer != null
                && ownerPlayer == mc.player && ownerLevel != null && ownerLevel == mc.level
                && ownerConnection.isConnected() && ownerConnection.getPacketListener() == ownerListener;
    }

    private void publishLagSettings() {
        lagActive = isEnabled() && mode.is("Lag") && sameSession() && ownerPlayer.isAlive();
        explosionsActive = considerExplosion.isEnabled();
        int a = lagTimeMin.getValue().intValue(), b = lagTimeMax.getValue().intValue();
        minLagTicks = Math.min(a, b);
        maxLagTicks = Math.max(a, b);
    }

    /** Schedule before vanilla schedules the following correction/death packet, preserving FIFO. */
    private void endLagAndScheduleDrain() {
        shouldLag = false;
        lagTicks = 0;
        jumpWindowTicks = 0;
        passUntilTick = true;
        if (packets.isEmpty() || drainScheduled) return;
        drainScheduled = true;
        long serial = ++drainSerial;
        mc.execute(() -> {
            synchronized (queueLock) {
                if (drainScheduled && serial == drainSerial) {
                    synchronizeSession();
                    flushQueue(false);
                }
            }
        });
    }

    /** Client-thread replay follows PacketUtils' acceptance and error handling. */
    @SuppressWarnings("unchecked")
    private void flushQueue(boolean jump) {
        boolean hadPackets = !packets.isEmpty();
        boolean keepPassing = passUntilTick;
        REPLAYING.set(true);
        try {
            while (!packets.isEmpty() && sameSession()) {
                Packet<ClientGamePacketListener> packet = (Packet<ClientGamePacketListener>) packets.removeFirst();
                ClientPacketListener listener = ownerListener;
                if (!listener.shouldHandleMessage(packet)) continue;
                try {
                    packet.handle(listener);
                } catch (Exception exception) {
                    if (exception instanceof ReportedException reported && reported.getCause() instanceof OutOfMemoryError) {
                        throw PacketUtils.makeReportedException(exception, packet, listener);
                    }
                    listener.onPacketError(packet, exception);
                }
            }
        } finally {
            REPLAYING.remove();
            clearLag();
            passUntilTick = keepPassing;
        }
        if (jump && hadPackets && sameSession() && lagActive && ownerPlayer.isAlive()) jumpWindowTicks = 2;
    }

    private void clearLag() {
        packets.clear();
        shouldLag = false;
        lagTicks = 0;
        jumpWindowTicks = 0;
        drainScheduled = false;
        drainSerial++;
        passUntilTick = false;
    }
}
