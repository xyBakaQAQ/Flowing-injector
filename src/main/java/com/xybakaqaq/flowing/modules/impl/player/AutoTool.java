package com.xybakaqaq.flowing.modules.impl.player;

import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.inventory.InventoryUtils;

/**
 * AutoTool: switches to the best tool while mining a block, then back.
 * Ported from the Fabric Flowing.
 */
public class AutoTool extends Module {
    private final BooleanSetting sword = addSetting(new BooleanSetting("Sword", false));
    private final BooleanSetting switchBack = addSetting(new BooleanSetting("SwitchBack", true));
    private final NumberSetting switchBackDelay = addSetting(new NumberSetting("SwitchBackDelay", 150, 0, 1000, 10));
    private final BooleanSetting sneakOnly = addSetting(new BooleanSetting("SneakOnly", true));

    private int previousSlot = -1;
    private long switchBackAt = -1L;

    public AutoTool() {
        super("AutoTool", "Switches to the best tool while mining", Category.PLAYER);
    }

    @Override
    protected void onDisable() {
        resetState();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.level == null || mc.screen != null) {
            resetState();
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

        switchBackAt = -1L;
        if (previousSlot == -1) {
            previousSlot = mc.player.getInventory().getSelectedSlot();
        }
        int bestSlot = InventoryUtils.getBestToolSlot(mc.player,
                mc.level.getBlockState(hit.getBlockPos()), sword.isEnabled());
        if (bestSlot != mc.player.getInventory().getSelectedSlot()) {
            mc.player.getInventory().setSelectedSlot(bestSlot);
        }
    }

    private void handleRelease() {
        if (previousSlot == -1) {
            switchBackAt = -1L;
            return;
        }
        if (!switchBack.isEnabled()) {
            resetState();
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
        if (previousSlot >= 0 && previousSlot < 9) {
            mc.player.getInventory().setSelectedSlot(previousSlot);
        }
        resetState();
    }

    private void resetState() {
        previousSlot = -1;
        switchBackAt = -1L;
    }
}
