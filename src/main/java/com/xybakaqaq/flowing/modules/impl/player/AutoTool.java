package com.xybakaqaq.flowing.modules.impl.player;

import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.inventory.InventoryUtils;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;

/**
 * AutoTool: switches to the best tool while mining a block, then back.
 * Ported from the Fabric Flowing.
 */
public class AutoTool extends Module {
    private final BooleanSetting sword = addSetting(new BooleanSetting("Sword", false));
    private final BooleanSetting silent = addSetting(new BooleanSetting("Silent", true));
    private final BooleanSetting switchBack = addSetting(new BooleanSetting("SwitchBack", true));
    private final NumberSetting switchBackDelay = addSetting(new NumberSetting("SwitchBackDelay", 150, 0, 1000, 10));
    private final BooleanSetting sneakOnly = addSetting(new BooleanSetting("SneakOnly", true));

    private int previousSlot = -1;
    private int selectedSlot = -1;
    private long switchBackAt = -1L;
    private LocalPlayer session;
    private ClientLevel sessionLevel;
    private boolean lastSilent = true;

    public AutoTool() {
        super("AutoTool", "Switches to the best tool while mining", Category.PLAYER);
        switchBack.visibleWhen(() -> !silent.isEnabled());
        for (var setting : java.util.List.of(silent, switchBack, switchBackDelay)) {
            setting.inGroup("Switching");
        }
    }

    @Override
    public boolean runsBeforeTick() { return true; }

    @Override
    protected void onEnable() {
        resetState(false);
        session = mc.player;
        sessionLevel = mc.level;
        lastSilent = silent.isEnabled();
    }

    @Override
    protected void onDisable() {
        resetState(true);
    }

    @Override
    public void onTick() {
        synchronizeModeAndSession();
        if (mc.player == null || mc.level == null || mc.screen != null) {
            resetState(true);
            return;
        }
        if (sneakOnly.isEnabled() && !mc.player.isShiftKeyDown()) {
            handleRelease();
            return;
        }
        if (!mc.options.keyAttack.isDown()) {
            handleRelease();
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            handleRelease();
            return;
        }

        selectTool(hit.getBlockPos());
    }

    /** Re-evaluate the actual block before vanilla computes continued mining progress. */
    public static void beforeMining(BlockPos pos) {
        AutoTool module = ModuleManager.getInstance().getModule(AutoTool.class);
        if (module == null || !module.isEnabled() || pos == null) return;
        module.synchronizeModeAndSession();
        if (mc.player == null || mc.level == null || mc.screen != null
                || module.sneakOnly.isEnabled() && !mc.player.isShiftKeyDown()) return;
        module.selectTool(pos);
    }

    private void selectTool(BlockPos pos) {
        switchBackAt = -1L;
        int bestSlot = InventoryUtils.getBestToolSlot(mc.player,
                mc.level.getBlockState(pos), sword.isEnabled());
        if (silent.isEnabled()) {
            int leaseTicks = Math.max(1, (int) Math.ceil(switchBackDelay.getValue() / 50.0) + 1);
            SilentHotbar.select(this, bestSlot, leaseTicks);
            return;
        }
        int current = mc.player.getInventory().getSelectedSlot();
        if (previousSlot != -1 && current != selectedSlot) previousSlot = selectedSlot = -1;
        if (bestSlot != current) {
            if (previousSlot == -1) previousSlot = current;
            selectedSlot = bestSlot;
        }
        // An explicit visible selection also supersedes another module's remaining lease.
        SilentHotbar.selectVisible(bestSlot);
    }

    private void handleRelease() {
        if (silent.isEnabled()) {
            if (!SilentHotbar.isSelectedBy(this)) {
                switchBackAt = -1L;
                return;
            }
            long now = System.currentTimeMillis();
            if (switchBackAt == -1L) switchBackAt = now + Math.round(switchBackDelay.getValue());
            if (now >= switchBackAt) resetState(false);
            return;
        }
        if (previousSlot == -1) {
            switchBackAt = -1L;
            return;
        }
        if (!switchBack.isEnabled()) {
            resetState(false);
            return;
        }
        long now = System.currentTimeMillis();
        if (switchBackAt == -1L) {
            switchBackAt = now + Math.round(switchBackDelay.getValue());
            return;
        }
        if (now < switchBackAt) {
            return;
        }
        resetState(true);
    }

    private void synchronizeModeAndSession() {
        if (mc.player != session || mc.level != sessionLevel) {
            resetState(false);
            session = mc.player;
            sessionLevel = mc.level;
        }
        if (lastSilent != silent.isEnabled()) {
            resetState(true);
            lastSilent = silent.isEnabled();
        }
    }

    private void resetState(boolean restoreVisible) {
        SilentHotbar.reset(this);
        if (restoreVisible && mc.player != null && mc.player == session && mc.level == sessionLevel
                && previousSlot >= 0 && mc.player.getInventory().getSelectedSlot() == selectedSlot) {
            mc.player.getInventory().setSelectedSlot(previousSlot);
        }
        previousSlot = -1;
        selectedSlot = -1;
        switchBackAt = -1L;
    }
}
