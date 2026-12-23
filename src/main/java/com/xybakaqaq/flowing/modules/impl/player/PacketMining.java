package com.xybakaqaq.flowing.modules.impl.player;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Set;

import com.xybakaqaq.flowing.agent.PatchAgent;
import com.xybakaqaq.flowing.network.PacketInterceptor;
import com.xybakaqaq.flowing.utils.system.FileLogger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.prediction.BlockStatePredictionHandler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** Shared digging protocol; each caller validates and owns its own target. */
final class PacketMining {
    private static final int UPDATE_TIMEOUT = 20;
    private Method predictionAccessor;
    private boolean bindingAttempted;
    private BlockPos position;
    private Direction side;
    private BlockState original;
    private ItemStack tool = ItemStack.EMPTY;
    private float progress;
    private boolean finished;
    private long retryAt;
    private long processedAt = Long.MIN_VALUE;

    /** Returns false only when packet mining is unavailable and normal mining should take over. */
    boolean tick(Minecraft mc, BlockPos pos, BlockHitResult hit, long tick) {
        if (pos.equals(position) && processedAt == tick) return true;
        Direction face = hit.getDirection();
        BlockStatePredictionHandler prediction = prediction(mc.level);
        if (prediction == null) {
            cancel(mc, true);
            return false;
        }
        if (mc.player.blockActionRestricted(mc.level, pos, mc.gameMode.getPlayerMode())) {
            cancel(mc, true);
            return true;
        }

        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir()) { clear(); return true; }
        if (position != null && (!pos.equals(position) || state != original)) cancel(mc, true);
        if (finished) {
            if (tick < retryAt) return true;
            clear();
        }

        ItemStack held = mc.player.getMainHandItem();
        if (!held.canDestroyBlock(state, mc.level, pos, mc.player)) {
            cancel(mc, true);
            return true;
        }
        if (position != null && !ItemStack.isSameItemSameComponents(tool, held)) cancel(mc, true);
        float delta = state.getDestroyProgress(mc.player, mc.level, pos);
        if (position == null) {
            if (!(delta > 0) && !mc.player.getAbilities().instabuild) return true;
            if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
            send(prediction, Action.START_DESTROY_BLOCK, pos, face);
            position = pos.immutable();
            original = state;
            side = face;
            tool = held.copy();
            processedAt = tick;
            if (delta >= 1 || mc.player.getAbilities().instabuild) finish(tick);
            swing(mc, pos, hit);
            return true;
        }

        progress = Math.min(1.0F, progress + Math.max(0, delta));
        processedAt = tick;
        if (progress >= 1.0F) {
            send(prediction, Action.STOP_DESTROY_BLOCK, pos, face);
            finish(tick);
            swing(mc, pos, hit);
        }
        return true;
    }

    boolean isTracking(BlockPos pos) { return pos.equals(position); }

    boolean available(ClientLevel level) { return prediction(level) != null; }

    float progress() { return progress; }

    void cancel(Minecraft mc, boolean sameSession) {
        try {
            if (sameSession && !finished && position != null && mc.level.hasChunkAt(position)
                    && mc.level.getBlockState(position) == original) {
                // As in vanilla, ABORT has no local block prediction.
                PacketInterceptor.sendMiningAction(new ServerboundPlayerActionPacket(Action.ABORT_DESTROY_BLOCK, position, side));
            }
        } finally {
            clear();
        }
    }

    private void finish(long tick) {
        finished = true;
        retryAt = tick + UPDATE_TIMEOUT;
        progress = 1.0F;
    }

    private void clear() {
        position = null;
        side = null;
        original = null;
        tool = ItemStack.EMPTY;
        progress = 0;
        finished = false;
        retryAt = 0;
        processedAt = Long.MIN_VALUE;
    }

    private static void send(BlockStatePredictionHandler handler, Action action, BlockPos pos, Direction face) {
        // Share vanilla's sequence counter without predicting air or changing the client world.
        try (var prediction = handler.startPredicting()) {
            PacketInterceptor.sendMiningAction(new ServerboundPlayerActionPacket(action, pos, face, prediction.currentSequence()));
        }
    }

    private static void swing(Minecraft mc, BlockPos pos, BlockHitResult hit) {
        mc.player.swing(InteractionHand.MAIN_HAND);
        mc.particleEngine.addBlockHitEffects(pos, hit);
    }

    private BlockStatePredictionHandler prediction(ClientLevel level) {
        if (!bindingAttempted) {
            bindingAttempted = true;
            try {
                Method method = ClientLevel.class.getDeclaredMethod("getBlockStatePredictionHandler");
                if (!method.trySetAccessible()) {
                    var instrumentation = PatchAgent.getInstrumentation();
                    var gameModule = ClientLevel.class.getModule();
                    if (instrumentation == null || !instrumentation.isModifiableModule(gameModule))
                        throw new IllegalAccessException("Minecraft prediction handler is not accessible");
                    instrumentation.redefineModule(gameModule, Set.of(), Map.of(),
                            Map.of(ClientLevel.class.getPackageName(), Set.of(getClass().getModule())), Set.of(), Map.of());
                    method.setAccessible(true);
                }
                predictionAccessor = method;
            } catch (ReflectiveOperationException | RuntimeException failure) {
                FileLogger.INSTANCE.warn("PacketMine unavailable; using normal mining", failure);
            }
        }
        if (predictionAccessor == null) return null;
        try {
            return (BlockStatePredictionHandler) predictionAccessor.invoke(level);
        } catch (IllegalAccessException | InvocationTargetException | RuntimeException failure) {
            predictionAccessor = null;
            FileLogger.INSTANCE.warn("PacketMine could not read prediction state; using normal mining", failure);
            return null;
        }
    }
}
