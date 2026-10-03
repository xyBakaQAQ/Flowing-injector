package com.xybakaqaq.flowing.modules.impl.render;

import net.minecraft.client.Minecraft;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.AnvilBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.EnderChestBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.combat.CombatTarget;

/**
 * Legacy first-person combat animations: holding right-click with a sword (or axe, optionally)
 * shows an old-style block pose. The {@code Mode} setting picks the style — Sigma / Old / Astra /
 * Slide / Swank — applied in ClientEvents via RenderHandEvent. Looking at an interactive block
 * (chest, door, etc.) suppresses the pose so you can still use it.
 */
public class Animation extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Sigma", "Sigma", "Old", "Astra", "Slide", "Swank"));
    private final BooleanSetting axes = addSetting(new BooleanSetting("Axes", false));
    private final BooleanSetting autoBlock = addSetting(new BooleanSetting("Autoblock", false));
    private final NumberSetting autoBlockRange = addSetting(new NumberSetting("Range", 4.5, 1.0, 6.0, 0.1));
    private final NumberSetting itemX = addSetting(new NumberSetting("Item X", 0.0, -1.0, 1.0, 0.01));
    private final NumberSetting itemY = addSetting(new NumberSetting("Item Y", 0.0, -1.0, 1.0, 0.01));
    private final NumberSetting itemZ = addSetting(new NumberSetting("Item Z", 0.0, -1.0, 1.0, 0.01));

    public Animation() {
        super("Animation", "Legacy sword block animations (right-click)", Category.RENDER);
        autoBlockRange.visibleWhen(autoBlock::isEnabled);
    }

    public String mode() {
        return mode.getValue();
    }

    public float itemX() {
        return itemX.getValue().floatValue();
    }

    public float itemY() {
        return itemY.getValue().floatValue();
    }

    public float itemZ() {
        return itemZ.getValue().floatValue();
    }

    public boolean autoBlock() {
        return autoBlock.isEnabled();
    }

    public double autoBlockRange() {
        return autoBlockRange.getValue();
    }

    /** @return whether {@code stack} is a weapon the block pose applies to (sword, or axe when enabled). */
    public boolean isWeapon(ItemStack stack) {
        return stack.is(ItemTags.SWORDS) || (axes.isEnabled() && stack.is(ItemTags.AXES));
    }

    /**
     * @return whether the block pose should currently show: right-click held — or Autoblock engaged
     *         by a combat target — and not aiming at an interactive block (so chests / doors work).
     */
    public static boolean blocking() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return false;
        }
        Module module = ModuleManager.getInstance().getModule(Animation.class);
        boolean auto = module instanceof Animation animation && animation.autoBlock()
                && CombatTarget.has(animation.autoBlockRange());
        if (!mc.options.keyUse.isDown() && !auto) {
            return false;
        }
        HitResult hit = mc.hitResult;
        if (hit != null && hit.getType() == HitResult.Type.BLOCK) {
            Block block = mc.level.getBlockState(((BlockHitResult) hit).getBlockPos()).getBlock();
            if (isInteractive(block)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isInteractive(Block block) {
        return block instanceof ChestBlock || block instanceof EnderChestBlock
                || block instanceof TrapDoorBlock || block instanceof DoorBlock
                || block instanceof AnvilBlock || block instanceof LeverBlock
                || block instanceof ButtonBlock || block instanceof FenceGateBlock;
    }
}
