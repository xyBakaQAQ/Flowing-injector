package com.xybakaqaq.flowing.modules.impl.movement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.utils.MoveUtil;

/**
 * InvMove: keeps walking while inventory/container screens are open by pushing
 * the physical key state into the movement mappings. Ported from the Fabric
 * Flowing. StopOnAction buffers container click packets while moving and
 * replays them on stop (via the ConnectionPatch send interception).
 */
public class InvMove extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Normal", "Normal", "Safe", "StopOnAction"));
    private final BooleanSetting inventoryOnly = addSetting(new BooleanSetting("InventoryOnly", false));
    private final BooleanSetting passthroughSneak = addSetting(new BooleanSetting("PassthroughSneak", false));
    private final BooleanSetting disableSprint = addSetting(new BooleanSetting("DisableSprint", true));

    private final List<ServerboundContainerClickPacket> packetBuffer = new ArrayList<>();
    private Map<KeyMapping, Integer> movementKeys = Map.of();
    private boolean trackedInputs;
    private boolean wasMoving;
    private boolean bufferPackets;

    public InvMove() {
        super("InvMove", "Move while inventory screens are open", Category.MOVEMENT);
    }

    @Override
    protected void onEnable() {
        trackedInputs = false;
        wasMoving = false;
        bufferPackets = false;
        packetBuffer.clear();
        movementKeys = MoveUtil.createMovementKeyMap(mc);
    }

    @Override
    protected void onDisable() {
        MoveUtil.restoreMovementKeys(mc, movementKeys);
        replayPacketBuffer();
        trackedInputs = false;
        wasMoving = false;
        bufferPackets = false;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.getWindow() == null) {
            resetState();
            return;
        }
        if (movementKeys.isEmpty()) {
            movementKeys = MoveUtil.createMovementKeyMap(mc);
            if (movementKeys.isEmpty()) {
                return;
            }
        }
        if (!MoveUtil.shouldHandleScreen(mc.screen, inventoryOnly.isEnabled())) {
            resetState();
            return;
        }

        MoveUtil.updateMovementKeys(mc, movementKeys, passthroughSneak.isEnabled());
        trackedInputs = true;

        if (disableSprint.isEnabled() && mc.screen instanceof AbstractContainerScreen<?>) {
            mc.options.keySprint.setDown(false);
            mc.player.setSprinting(false);
        }

        boolean moving = MoveUtil.isMoving(mc, movementKeys, passthroughSneak.isEnabled());
        boolean handledScreen = MoveUtil.shouldAffectHandledScreen(mc.screen, inventoryOnly.isEnabled());

        if (mode.is("StopOnAction")) {
            // Buffer container clicks while moving, replay them on stop
            bufferPackets = moving && handledScreen;
            if (!moving && wasMoving) {
                replayPacketBuffer();
            }
        } else {
            bufferPackets = false;
            if (moving && !wasMoving) {
                // Safe: close any container; Normal: only the player's own inventory
                if (mode.is("Safe") ? handledScreen : MoveUtil.isPlayerInventoryScreen(mc.screen)) {
                    sendCloseScreen();
                }
            }
            if (!packetBuffer.isEmpty()) {
                replayPacketBuffer();
            }
        }
        wasMoving = moving;
    }

    private void sendCloseScreen() {
        if (mc.getConnection() == null || !(mc.screen instanceof AbstractContainerScreen<?> screen)) {
            return;
        }
        mc.getConnection().send(new ServerboundContainerClosePacket(screen.getMenu().containerId));
    }

    private void resetState() {
        if (trackedInputs) {
            MoveUtil.restoreMovementKeys(mc, movementKeys);
        }
        if (!bufferPackets && !packetBuffer.isEmpty()) {
            replayPacketBuffer();
        }
        trackedInputs = false;
        wasMoving = false;
        bufferPackets = false;
    }

    private void replayPacketBuffer() {
        if (packetBuffer.isEmpty()) {
            return;
        }
        if (mc.getConnection() == null) {
            packetBuffer.clear();
            return;
        }
        List<ServerboundContainerClickPacket> replay = new ArrayList<>(packetBuffer);
        packetBuffer.clear();
        boolean previous = bufferPackets;
        bufferPackets = false; // let the replayed packets pass the interception
        for (ServerboundContainerClickPacket packet : replay) {
            mc.getConnection().send(packet);
        }
        bufferPackets = previous && MoveUtil.shouldAffectHandledScreen(mc.screen, inventoryOnly.isEnabled());
    }

    private static InvMove get() {
        return ModuleManager.getInstance().getModule(InvMove.class);
    }

    private boolean movingInHandledScreen() {
        return MoveUtil.shouldAffectHandledScreen(mc.screen, inventoryOnly.isEnabled())
                && MoveUtil.isMoving(mc, movementKeys, passthroughSneak.isEnabled());
    }

    /** Safe mode: container clicks are blocked while moving (ScreenEvent cancels them). */
    public static boolean shouldBlockHandledClicks() {
        InvMove module = get();
        return module != null && module.isEnabled()
                && module.mode.is("Safe")
                && module.movingInHandledScreen();
    }

    /** InventoryHelper pauses its actions while the player is moving in a container. */
    public static boolean shouldPauseInventoryActions() {
        InvMove module = get();
        return module != null && module.isEnabled()
                && !module.mode.is("StopOnAction")
                && module.movingInHandledScreen();
    }

    /** StopOnAction: container click packets are buffered while moving. */
    public static boolean shouldBufferClickSlotPacket() {
        InvMove module = get();
        return module != null && module.isEnabled()
                && module.mode.is("StopOnAction")
                && module.bufferPackets
                && MoveUtil.shouldAffectHandledScreen(module.mc.screen, module.inventoryOnly.isEnabled());
    }

    /** Called by the packet interceptor for each swallowed container click. */
    public static void bufferPacket(ServerboundContainerClickPacket packet) {
        InvMove module = get();
        if (module != null) {
            module.packetBuffer.add(packet);
        }
    }
}
