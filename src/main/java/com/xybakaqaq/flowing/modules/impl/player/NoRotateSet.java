package com.xybakaqaq.flowing.modules.impl.player;

import java.util.List;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.rotations.MovementFix;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.RotationSmoothing;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.ReceivingLevelScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;

/** Accepts server corrections while keeping the camera; optional silent, smoothed rotation reset. */
public final class NoRotateSet extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "SilentAccept", "SilentAccept", "ResetRotation"));
    private final NumberSetting horizontalSpeed = addSetting(new NumberSetting("HorizontalTurnSpeed", 180, 1, 180, 1));
    private final NumberSetting verticalSpeed = addSetting(new NumberSetting("VerticalTurnSpeed", 180, 1, 180, 1));
    private final NumberSetting ticksUntilReset = addSetting(new NumberSetting("TicksUntilReset", 5, 1, 30, 1));
    private final NumberSetting resetThreshold = addSetting(new NumberSetting("ResetThreshold", 2, 1, 10, 0.5));
    private final ModeSetting movementFix = addSetting(new ModeSetting("MovementFix", "Silent", "Off", "Strict", "Silent"));
    private final RotationSmoothing smoothing;

    private Snapshot correction;
    private LocalPlayer owner;
    private ClientLevel level;
    private Rotation accepted;
    private Rotation resetting;
    private boolean synchronizeYaw;
    private boolean synchronizePitch;
    private boolean startReset;
    private int resetAt;

    private record Snapshot(Packet<?> packet, LocalPlayer player, ClientLevel level,
                            float yaw, float pitch, float previousYaw, float previousPitch) {}

    public NoRotateSet() {
        super("NoRotateSet", "Keep your camera direction when the server changes your rotation", Category.PLAYER);
        for (var setting : List.of(horizontalSpeed, verticalSpeed, ticksUntilReset, resetThreshold, movementFix)) {
            setting.inGroup("Rotation").visibleWhen(() -> mode.is("ResetRotation"));
        }
        smoothing = new RotationSmoothing(this::addSetting, () -> mode.is("ResetRotation"), "Rotation");
    }

    @Override public boolean runsBeforeTick() { return true; }

    @Override protected void onEnable() { clearSession(); }

    @Override protected void onDisable() {
        correction = null;
        resetting = null;
        startReset = false;
        // A restored camera still needs vanilla's sent-angle cache synchronized once.
        releaseContextIfIdle();
    }

    private void clearSession() {
        correction = null;
        owner = null;
        level = null;
        accepted = resetting = null;
        synchronizeYaw = synchronizePitch = startReset = false;
    }

    private void releaseContextIfIdle() {
        if (correction == null && resetting == null && !synchronizeYaw && !synchronizePitch) clearSession();
    }

    public static void beforeWorldChange() {
        NoRotateSet module = ModuleManager.getInstance().getModule(NoRotateSet.class);
        if (module != null && mc.isSameThread()) module.clearSession();
    }

    public static void beforeCorrection(Packet<?> packet) {
        NoRotateSet module = ModuleManager.getInstance().getModule(NoRotateSet.class);
        if (module == null || !mc.isSameThread()) return;
        module.correction = null;
        if (!module.isEnabled() || mc.player == null || mc.level == null || mc.player.tickCount == 0
                || mc.screen instanceof LevelLoadingScreen || mc.screen instanceof ReceivingLevelScreen
                || packet instanceof ClientboundPlayerPositionPacket && mc.player.isPassenger()) return;
        LocalPlayer player = mc.player;
        module.correction = new Snapshot(packet, player, mc.level, player.getYRot(), player.getXRot(), player.yRotO, player.xRotO);
    }

    public static void afterCorrection(Packet<?> packet) {
        NoRotateSet module = ModuleManager.getInstance().getModule(NoRotateSet.class);
        if (module == null || !mc.isSameThread()) return;
        Snapshot saved = module.correction;
        module.correction = null;
        if (saved == null || saved.packet != packet || !module.isEnabled() || saved.player != mc.player || saved.level != mc.level) return;
        LocalPlayer player = saved.player;
        Rotation serverRotation = new Rotation(player.getYRot(), player.getXRot());
        module.owner = player;
        module.level = saved.level;
        module.accepted = serverRotation;
        module.synchronizeYaw = module.synchronizePitch = true;
        module.resetting = module.mode.is("ResetRotation") ? serverRotation : null;
        module.startReset = module.resetting != null;
        module.resetAt = player.tickCount + module.ticksUntilReset.getValue().intValue();
        player.setYRot(saved.yaw);
        player.setXRot(saved.pitch);
        player.yRotO = saved.previousYaw;
        player.xRotO = saved.previousPitch;
    }

    /** The acknowledgement is sent before restoration; let the next vanilla move report the restored view. */
    public static float synchronizeSentAngle(LocalPlayer player, float original, boolean yaw) {
        NoRotateSet module = ModuleManager.getInstance().getModule(NoRotateSet.class);
        if (module == null || player != mc.player) return original;
        if (module.owner != player || module.level != mc.level) { module.clearSession(); return original; }
        if (module.accepted == null) return original;
        float result;
        if (yaw) {
            if (!module.synchronizeYaw) return original;
            module.synchronizeYaw = false;
            result = module.accepted.yaw();
        } else {
            if (!module.synchronizePitch) return original;
            module.synchronizePitch = false;
            result = module.accepted.pitch();
        }
        module.releaseContextIfIdle();
        return result;
    }

    @Override public void onTick() {
        if (owner != mc.player || level != mc.level) { clearSession(); return; }
        if (!mode.is("ResetRotation") || resetting == null) {
            resetting = null;
            releaseContextIfIdle();
            return;
        }
        if (startReset) {
            startReset = false;
            if (!RotationManager.startFromServerCorrection(resetting)) {
                resetting = null;
                releaseContextIfIdle();
                return;
            }
        }
        Rotation camera = Rotation.player();
        Rotation current = RotationManager.getSentRotation();
        if (mc.player.tickCount >= resetAt && (current == null || current.distanceTo(camera) <= resetThreshold.getValue())) {
            resetting = null;
            releaseContextIfIdle();
            return;
        }
        MovementFix fix = movementFix.is("Off") ? MovementFix.OFF : movementFix.is("Strict") ? MovementFix.STRICT : MovementFix.SILENT;
        smoothing.aim(mc.player.tickCount < resetAt ? resetting : camera, horizontalSpeed.getValue().floatValue(),
                verticalSpeed.getValue().floatValue(), -1000, fix);
        RotationManager.advanceForPlacement();
    }
}
