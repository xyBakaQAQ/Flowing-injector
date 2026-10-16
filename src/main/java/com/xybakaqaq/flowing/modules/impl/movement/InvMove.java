package com.xybakaqaq.flowing.modules.impl.movement;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundContainerSlotStateChangedPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyConflictContext;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.utils.movement.MoveUtil;
import com.xybakaqaq.flowing.utils.input.KeyUtil;
import com.xybakaqaq.flowing.utils.movement.DeferredActionQueue;
import com.xybakaqaq.flowing.network.PacketInterceptor;

/**
 * InvMove: keeps walking while inventory/container screens are open by pushing
 * the physical key state into the movement mappings. Ported from the Fabric
 * Flowing. StopOnAction pauses input for a tick before replaying container
 * actions, including close packets, in their original order.
 */
public class InvMove extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Normal", "Normal", "Safe", "StopOnAction"));
    private final BooleanSetting inventoryOnly = addSetting(new BooleanSetting("InventoryOnly", false));
    private final BooleanSetting passthroughSneak = addSetting(new BooleanSetting("PassthroughSneak", false));
    private final BooleanSetting disableSprint = addSetting(new BooleanSetting("DisableSprint", false));

    private final DeferredActionQueue<Packet<?>> packetBuffer = new DeferredActionQueue<>();
    private LocalPlayer packetOwner;
    private boolean pausedInput;
    private List<KeyMapping> movementKeys = List.of();
    // NeoForge gates KeyMapping.isDown() on the key's conflict context, and
    // movement keys default to IN_GAME (inactive with a screen open) — while
    // this module is on they are switched to UNIVERSAL so our forced key
    // states actually reach KeyboardInput.
    private final Map<KeyMapping, IKeyConflictContext> originalContexts = new HashMap<>();
    private final Map<KeyMapping, Boolean> originalToggleStates = new HashMap<>();
    private boolean trackedInputs;
    private boolean forcingSprint;
    private LocalPlayer inputOwner;
    private ClientLevel inputLevel;

    public InvMove() {
        super("InvMove", "Move while inventory screens are open", Category.MOVEMENT);
        disableSprint.visibleWhen(() -> !mode.is("StopOnAction"));
    }

    @Override
    protected void onEnable() {
        trackedInputs = false;
        forcingSprint = false;
        originalToggleStates.clear();
        inputOwner = null;
        inputLevel = null;
        if (mc.player == null || mc.player != packetOwner || mc.getConnection() == null) {
            packetBuffer.clear();
            packetOwner = null;
            pausedInput = false;
        }
        movementKeys = MoveUtil.createMovementKeys(mc);
        applyUniversalContexts();
    }

    private void applyUniversalContexts() {
        if (!originalContexts.isEmpty()) {
            return;
        }
        for (KeyMapping mapping : movementKeys) {
            originalContexts.put(mapping, mapping.getKeyConflictContext());
            mapping.setKeyConflictContext(KeyConflictContext.UNIVERSAL);
        }
    }

    @Override
    protected void onDisable() {
        restoreTrackedInputs();
        // Pending close/click actions still drain through a paused tick after disabling.
        originalContexts.forEach(KeyMapping::setKeyConflictContext);
        originalContexts.clear();
    }

    @Override
    public boolean runsBeforeTick() {
        return true;
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.getWindow() == null || !mc.isWindowActive() || mc.getOverlay() != null) {
            resetState();
            return;
        }
        if (movementKeys.isEmpty()) {
            movementKeys = MoveUtil.createMovementKeys(mc);
            if (movementKeys.isEmpty()) {
                return;
            }
            applyUniversalContexts();
        }
        if (!MoveUtil.shouldHandleScreen(mc.screen, inventoryOnly.isEnabled())) {
            resetState();
            return;
        }

        if (trackedInputs && (inputOwner != mc.player || inputLevel != mc.level)) restoreTrackedInputs();
        if (!trackedInputs) {
            inputOwner = mc.player;
            inputLevel = mc.level;
            if (KeyUtil.isToggleKey(mc, mc.options.keyShift)) {
                originalToggleStates.put(mc.options.keyShift, KeyUtil.manualSneakState(mc));
            }
        }
        MoveUtil.updateMovementKeys(mc, movementKeys, passthroughSneak.isEnabled());
        trackedInputs = true;

        if (disableSprintInHandledScreen()) {
            if (!forcingSprint && KeyUtil.isToggleKey(mc, mc.options.keySprint)) {
                originalToggleStates.put(mc.options.keySprint, mc.options.keySprint.isDown());
            }
            KeyUtil.setLogicalKeyDown(mc, mc.options.keySprint, false);
            forcingSprint = true;
            mc.player.setSprinting(false);
        } else restoreSprintInput();

        // Do not send an artificial CLOSE_WINDOW while input is already moving.
    }

    private void resetState() {
        restoreTrackedInputs();
        if (mc.player == null || mc.getConnection() == null || mc.player != packetOwner) {
            packetBuffer.clear();
            packetOwner = null;
            pausedInput = false;
        }
    }

    private void restoreSprintInput() {
        if (!forcingSprint) return;
        boolean sameSession = inputOwner == mc.player && inputLevel == mc.level;
        Boolean original = originalToggleStates.remove(mc.options.keySprint);
        boolean restored = KeyUtil.isToggleKey(mc, mc.options.keySprint) && original != null
                ? sameSession && original : KeyUtil.isPhysicalKeyPressed(mc, mc.options.keySprint);
        KeyUtil.setLogicalKeyDown(mc, mc.options.keySprint, restored);
        forcingSprint = false;
    }

    private void restoreTrackedInputs() {
        if (trackedInputs) {
            MoveUtil.restoreMovementKeys(mc, movementKeys);
            restoreSprintInput();
            boolean sameSession = inputOwner == mc.player && inputLevel == mc.level;
            originalToggleStates.forEach((mapping, original) -> KeyUtil.setLogicalKeyDown(mc, mapping,
                    KeyUtil.isToggleKey(mc, mapping) ? sameSession && original
                            : KeyUtil.isPhysicalKeyPressed(mc, mapping)));
        }
        originalToggleStates.clear();
        trackedInputs = false;
        forcingSprint = false;
        inputOwner = null;
        inputLevel = null;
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

    /** Container actions must wait until the server has received a paused input tick. */
    public static boolean interceptContainerPacket(Packet<?> packet) {
        InvMove module = get();
        if (module == null || mc.player == null || mc.getConnection() == null || !isContainerAction(packet)) return false;
        if (module.packetOwner != null && module.packetOwner != mc.player) {
            module.packetBuffer.clear();
            module.packetOwner = null;
            module.pausedInput = false;
        }
        boolean pending = module.packetBuffer.hasActions();
        if (!module.isEnabled() && !pending) return false;
        // Close while moving is invalid in all modes. StopOnAction also pauses for clicks.
        boolean protectedAction = pending || packet instanceof ServerboundContainerClosePacket || module.mode.is("StopOnAction");
        boolean activeInput = !mc.player.input.keyPresses.equals(Input.EMPTY)
                || mc.player.isSprinting() || mc.player.isShiftKeyDown();
        if (!protectedAction || (!activeInput && !pending)) return false;
        module.packetOwner = mc.player;
        module.packetBuffer.add(packet);
        return true;
    }

    private static boolean isContainerAction(Packet<?> packet) {
        return packet instanceof ServerboundContainerClickPacket
                || packet instanceof ServerboundContainerClosePacket
                || packet instanceof ServerboundContainerButtonClickPacket
                || packet instanceof ServerboundContainerSlotStateChangedPacket
                || packet instanceof ServerboundSetCreativeModeSlotPacket;
    }

    /** Called after keyboard polling/rotation correction, before vanilla travels and sends input. */
    public static Vec2 correctInput(ClientInput input, Vec2 movement) {
        InvMove module = get();
        if (module == null) return movement;
        if (mc.player == null || mc.player != module.packetOwner || mc.getConnection() == null) {
            module.packetBuffer.clear();
            module.packetOwner = null;
            module.pausedInput = false;
        } else if (module.packetBuffer.beginPause()) {
            module.pausedInput = true;
            input.keyPresses = Input.EMPTY;
            mc.player.setSprinting(false);
            return Vec2.ZERO;
        }
        return movement;
    }

    /** Runs at ClientTick.Post, after vanilla sent the empty input and stopped sprinting. */
    public static void flushPausedActions() {
        InvMove module = get();
        if (module == null || !module.pausedInput) return;
        module.pausedInput = false;
        if (mc.player == null || mc.player != module.packetOwner || mc.getConnection() == null) {
            module.packetBuffer.clear();
            module.packetOwner = null;
            return;
        }
        if (!mc.player.input.keyPresses.equals(Input.EMPTY) || mc.player.isSprinting() || mc.player.isShiftKeyDown()) return;
        for (Packet<?> packet : module.packetBuffer.finishPause()) PacketInterceptor.sendSilently(packet);
        if (!module.packetBuffer.hasActions()) module.packetOwner = null;
    }

    public static boolean shouldDisableSprint() {
        InvMove module = get();
        return module != null && (module.pausedInput || (module.isEnabled() && module.disableSprintInHandledScreen()));
    }

    /** A paused container tick must stay empty through all later input modifiers. */
    public static boolean isInputPaused(ClientInput input) {
        InvMove module = get();
        return module != null && module.pausedInput && mc.player != null
                && module.packetOwner == mc.player && input == mc.player.input
                && mc.getConnection() != null;
    }

    private boolean disableSprintInHandledScreen() {
        // StopOnAction only stops sprinting for its paused action tick, even in older
        // profiles that still have DisableSprint enabled from the previous default.
        return !mode.is("StopOnAction") && disableSprint.isEnabled()
                && MoveUtil.shouldAffectHandledScreen(mc.screen, inventoryOnly.isEnabled());
    }
}
