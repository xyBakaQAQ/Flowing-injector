package com.xybakaqaq.flowing.modules.impl.combat;

import com.xybakaqaq.flowing.modules.impl.player.Blink;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import io.netty.channel.ChannelFutureListener;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.network.PacketInterceptor;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSetHealthPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChatAckPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;
import net.minecraft.network.protocol.game.ServerboundConfigurationAcknowledgedPacket;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundContainerSlotStateChangedPacket;
import net.minecraft.network.protocol.game.ServerboundDebugSampleSubscriptionPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Squid;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Holds outgoing gameplay packets and synchronous Pong replies in one ordered queue. */
public final class FakeLag extends Module {
    private static final int MAX_QUEUED_PACKETS = 512;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Dynamic", "Dynamic", "Constant"));
    private final NumberSetting rangeMin = addSetting(new NumberSetting("RangeMin", 2, 0, 10, 0.1));
    private final NumberSetting rangeMax = addSetting(new NumberSetting("RangeMax", 5, 0, 10, 0.1));
    private final NumberSetting delayMin = addSetting(new NumberSetting("DelayMin", 300, 0, 1000, 1));
    private final NumberSetting delayMax = addSetting(new NumberSetting("DelayMax", 600, 0, 1000, 1));
    private final NumberSetting recoilTime = addSetting(new NumberSetting("RecoilTime", 250, 0, 1000, 1));
    private final BooleanSetting entityInteract = addSetting(new BooleanSetting("EntityInteract", true));
    private final BooleanSetting blockInteract = addSetting(new BooleanSetting("BlockInteract", true));
    private final BooleanSetting action = addSetting(new BooleanSetting("Action", true));
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting mobs = addSetting(new BooleanSetting("Mobs", true));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", false));
    private final BooleanSetting invisible = addSetting(new BooleanSetting("Invisible", false));

    private final Object queueLock = new Object();
    private final ArrayDeque<QueuedPacket> packets = new ArrayDeque<>();
    private ClientPacketListener ownerConnection;
    private LocalPlayer ownerPlayer;
    private ClientLevel ownerLevel;
    private Vec3 firstPosition;
    private long queuedAt;
    private long recoilStartedAt;
    private boolean recoiling;
    private int nextDelay;
    private int correctionTick = Integer.MIN_VALUE;
    private boolean enemyNearby;

    private record QueuedPacket(Packet<?> packet, ChannelFutureListener listener, boolean flush) {}

    public FakeLag() {
        super("FakeLag", "Delays outgoing packets while keeping a safer server position", Category.COMBAT);
        rangeMin.linkMaximum(rangeMax);
        delayMin.linkMaximum(delayMax);
        rangeMin.inGroup("Range").visibleWhen(() -> mode.is("Dynamic"));
        rangeMax.inGroup("Range").visibleWhen(() -> mode.is("Dynamic"));
        delayMin.inGroup("Timing");
        delayMax.inGroup("Timing");
        recoilTime.inGroup("Timing");
        entityInteract.inGroup("FlushOn");
        blockInteract.inGroup("FlushOn");
        action.inGroup("FlushOn");
        for (var setting : List.of(players, mobs, animals, invisible)) {
            setting.inGroup("Targets").visibleWhen(() -> mode.is("Dynamic"));
        }
    }

    @Override
    public boolean runsBeforeTick() {
        return true;
    }

    @Override
    protected void onEnable() {
        synchronized (queueLock) {
            clearQueue();
            ownerConnection = null;
            recoiling = false;
            correctionTick = Integer.MIN_VALUE;
            randomizeDelay();
            if (synchronizeSession()) updateEnemyNearby();
        }
    }

    @Override
    protected void onDisable() {
        synchronized (queueLock) {
            synchronizeSession();
            flushQueue(false);
            recoiling = false;
        }
    }

    @Override
    public void onTick() {
        synchronized (queueLock) {
            if (!synchronizeSession()) return;
            updateEnemyNearby();
            long now = System.nanoTime();
            if (!canLag() || (!packets.isEmpty() && (!canKeepQueue() || delayElapsed(now)))) {
                flushQueue(false);
            }
        }
    }

    /** Called after the central interceptor has applied any silent rotation to this packet. */
    public static boolean intercept(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        FakeLag module = ModuleManager.getInstance().getModule(FakeLag.class);
        return module != null && module.isEnabled() && module.interceptPacket(packet, listener, flush);
    }

    /** Drain pending gameplay before a second sender takes ownership. */
    public static void flushGameplay() {
        if (!mc.isSameThread()) return;
        FakeLag module = ModuleManager.getInstance().getModule(FakeLag.class);
        if (module == null || !module.isEnabled()) return;
        synchronized (module.queueLock) {
            if (module.synchronizeSession()) module.flushQueue(false);
        }
    }

    /** Asynchronous barriers drain the cached connection without reading player/world state. */
    public static boolean interceptAsync(Connection source, Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        if (isIndependentTraffic(packet)) return false;
        FakeLag module = ModuleManager.getInstance().getModule(FakeLag.class);
        if (module == null) return false;
        synchronized (module.queueLock) {
            if (module.packets.isEmpty() || module.ownerConnection == null
                    || module.ownerConnection.getConnection() != source
                    || source.getPacketListener() != module.ownerConnection || !source.isConnected()) return false;
            try {
                while (!module.packets.isEmpty()) module.sendQueued(module.packets.removeFirst());
                PacketInterceptor.sendSilently(source, packet, listener, flush);
            } finally {
                module.clearQueue();
            }
            return true;
        }
    }

    private boolean interceptPacket(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        // Only asynchronous heartbeats and chunk acknowledgements may overtake the tick stream.
        if (isIndependentTraffic(packet)) return false;
        if (!mc.isSameThread()) return false;
        synchronized (queueLock) {
            if (!synchronizeSession()) return false;
            if (packet instanceof ServerboundAcceptTeleportationPacket) {
                // Vanilla sends this before the incoming position handler returns. Old movement must not
                // be replayed after a correction, and its following PosRot must also pass at RecoilTime=0.
                discardMovement();
                correctionTick = mc.player.tickCount;
                startRecoil();
                return false;
            }
            if (isResponsiveTraffic(packet)) {
                // Send promptly, but first close any buffered movement/tick sequence.
                flushQueue(false);
                return false;
            }
            long now = System.nanoTime();
            boolean coolingDown = inRecoil(now);
            if (mustFlush(packet)) {
                // Like LB, actions during recoil pass without extending the same cooldown.
                flushQueue(!coolingDown);
                return false;
            }
            if (!isOrderedTraffic(packet) || packet.isTerminal()) {
                flushQueue(false);
                return false;
            }
            if (!canLag() || correctionTick == mc.player.tickCount || coolingDown
                    || nextDelay == 0 || !canKeepQueue()) {
                flushQueue(false);
                return false;
            }
            if (delayElapsed(now) || packets.size() >= MAX_QUEUED_PACKETS) {
                flushQueue(false);
                return false;
            }
            if (packets.isEmpty()) queuedAt = now;
            if (firstPosition == null && packet instanceof ServerboundMovePlayerPacket move && move.hasPosition()) {
                firstPosition = new Vec3(move.getX(0), move.getY(0), move.getZ(0));
            }
            packets.addLast(new QueuedPacket(packet, listener, flush));
            return true;
        }
    }

    /** Incoming hook runs on the client thread after vanilla packet handling. */
    public static void onIncoming(Packet<?> packet) {
        if (!mc.isSameThread()) return;
        FakeLag module = ModuleManager.getInstance().getModule(FakeLag.class);
        if (module == null || !module.isEnabled()) return;
        synchronized (module.queueLock) {
            if (!module.synchronizeSession()) return;
            if (packet instanceof ClientboundPlayerPositionPacket || packet instanceof ClientboundRespawnPacket
                    || packet instanceof ClientboundLoginPacket) {
                if (packet instanceof ClientboundPlayerPositionPacket) module.discardMovement();
                else module.discardStaleGameplay();
                module.correctionTick = mc.player.tickCount;
                module.startRecoil();
                return;
            }
            boolean hurt = packet instanceof ClientboundSetHealthPacket
                    || packet instanceof ClientboundDamageEventPacket damage && damage.entityId() == mc.player.getId();
            boolean knockback = packet instanceof ClientboundSetEntityMotionPacket motion
                    && motion.getId() == mc.player.getId()
                    && (motion.getXa() != 0 || motion.getYa() != 0 || motion.getZa() != 0);
            boolean explosion = packet instanceof ClientboundExplodePacket explode
                    && explode.playerKnockback().filter(v -> v.lengthSqr() > 0).isPresent();
            if (hurt || knockback || explosion) module.flushQueue(true);
        }
    }

    /** Main-thread HEAD observer, before vanilla replaces the player or world. */
    public static void beforeWorldChange() {
        if (!mc.isSameThread()) return;
        FakeLag module = ModuleManager.getInstance().getModule(FakeLag.class);
        if (module == null) return;
        synchronized (module.queueLock) {
            module.discardStaleGameplay();
        }
    }

    private boolean canLag() {
        return !Blink.takesMovement() && mc.screen == null && mc.player.isAlive() && !mc.player.isInWater()
                && !InvMove.shouldDisableSprint()
                && !(mc.player.isUsingItem() && mc.player.getUseItem().has(DataComponents.CONSUMABLE));
    }

    private boolean canKeepQueue() {
        if (mode.is("Constant")) return true;
        if (!enemyNearby) return false;
        double max = Math.max(rangeMin.getValue(), rangeMax.getValue());
        // As in LB, the first queued position is the anchor for the current lag window.
        if (firstPosition == null) return true;
        AABB oldBox = mc.player.getBoundingBox().move(firstPosition.subtract(mc.player.position()));
        List<Entity> oldEnemies = mc.level.getEntities(mc.player, oldBox.inflate(max),
                entity -> isEnemy(entity) && combatBox(entity).distanceToSqr(firstPosition) <= max * max);
        if (oldEnemies.isEmpty()) return false;
        double serverDistance = Double.POSITIVE_INFINITY;
        double clientDistance = Double.POSITIVE_INFINITY;
        for (Entity entity : oldEnemies) {
            if (combatBox(entity).intersects(oldBox)) return false;
            serverDistance = Math.min(serverDistance, entity.position().distanceToSqr(firstPosition));
            clientDistance = Math.min(clientDistance, entity.position().distanceToSqr(mc.player.position()));
        }
        return serverDistance >= clientDistance;
    }

    /** LB samples the near-enemy condition once per game tick, not once per packet. */
    private void updateEnemyNearby() {
        enemyNearby = false;
        if (!mode.is("Dynamic")) return;
        double min = Math.min(rangeMin.getValue(), rangeMax.getValue());
        double max = Math.max(rangeMin.getValue(), rangeMax.getValue());
        Vec3 eye = mc.player.getEyePosition();
        for (Entity entity : mc.level.getEntities(mc.player, mc.player.getBoundingBox().inflate(max), this::isEnemy)) {
            double distance = combatBox(entity).distanceToSqr(eye);
            if (distance >= min * min && distance <= max * max) {
                enemyNearby = true;
                break;
            }
        }
    }

    private boolean isEnemy(Entity entity) {
        if (!TargetUtils.isValid(entity) || entity instanceof ArmorStand
                || entity.isInvisible() && !invisible.isEnabled()) return false;
        if (entity instanceof Player player) return players.isEnabled() && !player.isSleeping();
        if (entity instanceof Enemy) return mobs.isEnabled();
        if (entity instanceof Animal || entity instanceof Squid || entity instanceof Villager) return animals.isEnabled();
        return false;
    }

    private static AABB combatBox(Entity entity) {
        return entity.getBoundingBox().inflate(entity.getPickRadius());
    }

    private boolean mustFlush(Packet<?> packet) {
        return packet instanceof ServerboundResourcePackPacket || packet instanceof ServerboundConfigurationAcknowledgedPacket
                || packet instanceof ServerboundClientCommandPacket || packet instanceof ServerboundPlayerAbilitiesPacket
                || packet instanceof ServerboundContainerClickPacket || packet instanceof ServerboundContainerButtonClickPacket
                || packet instanceof ServerboundContainerClosePacket || packet instanceof ServerboundContainerSlotStateChangedPacket
                || entityInteract.isEnabled() && (packet instanceof ServerboundInteractPacket
                    || packet instanceof ServerboundSwingPacket || packet instanceof ServerboundTeleportToEntityPacket)
                || blockInteract.isEnabled() && (packet instanceof ServerboundUseItemOnPacket || packet instanceof ServerboundSignUpdatePacket)
                || action.isEnabled() && packet instanceof ServerboundPlayerActionPacket;
    }

    private static boolean isIndependentTraffic(Packet<?> packet) {
        return packet instanceof ServerboundKeepAlivePacket || packet instanceof ServerboundChunkBatchReceivedPacket;
    }

    private static boolean isResponsiveTraffic(Packet<?> packet) {
        return packet instanceof ServerboundChatPacket || packet instanceof ServerboundChatCommandPacket
                || packet instanceof ServerboundChatCommandSignedPacket || packet instanceof ServerboundChatAckPacket
                || packet instanceof ServerboundChatSessionUpdatePacket || packet instanceof ServerboundCommandSuggestionPacket
                || packet instanceof ServerboundPlayerLoadedPacket
                || packet instanceof ServerboundDebugSampleSubscriptionPacket;
    }

    private static boolean isOrderedTraffic(Packet<?> packet) {
        // handlePing sends Pong on the game thread. Its common package does not make it
        // asynchronous: it must not overtake buffered movement or CLIENT_TICK_END.
        return packet instanceof ServerboundPongPacket
                || packet.getClass().getPackageName().equals("net.minecraft.network.protocol.game");
    }

    /** A packet queue belongs to one listener, local player and level; stale sessions are discarded. */
    private boolean synchronizeSession() {
        ClientPacketListener connection = mc.getConnection();
        if (connection != ownerConnection || mc.player != ownerPlayer || mc.level != ownerLevel) {
            discardStaleGameplay();
            ownerConnection = connection;
            ownerPlayer = mc.player;
            ownerLevel = mc.level;
            enemyNearby = false;
            recoiling = false;
            correctionTick = Integer.MIN_VALUE;
            randomizeDelay();
        }
        if (connection == null || ownerPlayer == null || ownerLevel == null || !connection.getConnection().isConnected()) {
            clearQueue();
            return false;
        }
        return true;
    }

    /** Called with queueLock held. Silent replay must retain original packet order and rotation. */
    private void flushQueue(boolean recoil) {
        boolean sameSession = ownerConnection != null && ownerConnection == mc.getConnection()
                && ownerPlayer == mc.player && ownerLevel == mc.level && ownerConnection.getConnection().isConnected();
        try {
            if (sameSession) {
                while (!packets.isEmpty()) sendQueued(packets.removeFirst());
            }
        } finally {
            clearQueue();
            if (recoil) startRecoil();
        }
    }

    private void clearQueue() {
        packets.clear();
        firstPosition = null;
        queuedAt = 0;
        randomizeDelay();
    }

    private void sendQueued(QueuedPacket queued) {
        PacketInterceptor.sendSilently(ownerConnection.getConnection(), queued.packet(), queued.listener(), queued.flush());
    }

    /** Same-world corrections invalidate movement, not already-applied client state or actions. */
    private void discardMovement() {
        discardPackets(false);
    }

    /** A world change drops old-world actions while preserving transactions and cached client state. */
    private void discardStaleGameplay() {
        discardPackets(true);
    }

    private void discardPackets(boolean worldChange) {
        boolean sameConnection = ownerConnection != null && ownerConnection == mc.getConnection()
                && ownerConnection.getConnection().isConnected();
        try {
            if (sameConnection) {
                while (!packets.isEmpty()) {
                    QueuedPacket queued = packets.removeFirst();
                    Packet<?> packet = queued.packet();
                    if (worldChange ? isPersistentState(packet) : !(packet instanceof ServerboundMovePlayerPacket)) {
                        sendQueued(queued);
                    }
                }
            }
        } finally {
            clearQueue();
        }
    }

    private static boolean isPersistentState(Packet<?> packet) {
        if (packet instanceof ServerboundPongPacket || packet instanceof ServerboundClientTickEndPacket
                || packet instanceof ServerboundSetCarriedItemPacket || packet instanceof ServerboundPlayerInputPacket) return true;
        if (packet instanceof ServerboundPlayerCommandPacket command) {
            return switch (command.getAction()) {
                case START_SPRINTING, STOP_SPRINTING -> true;
                default -> false;
            };
        }
        return false;
    }

    private boolean delayElapsed(long now) {
        return !packets.isEmpty() && now - queuedAt >= nextDelay * NANOS_PER_MILLI;
    }

    private boolean inRecoil(long now) {
        if (!recoiling) return false;
        if (now - recoilStartedAt < recoilTime.getValue() * NANOS_PER_MILLI) return true;
        recoiling = false;
        return false;
    }

    private void startRecoil() {
        recoiling = true;
        recoilStartedAt = System.nanoTime();
    }

    private void randomizeDelay() {
        int a = delayMin.getValue().intValue(), b = delayMax.getValue().intValue();
        nextDelay = ThreadLocalRandom.current().nextInt(Math.min(a, b), Math.max(a, b) + 1);
    }
}
