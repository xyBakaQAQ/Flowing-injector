package com.xybakaqaq.flowing.modules.impl.player;

import java.lang.reflect.Method;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.inventory.InventoryUtils;
import com.xybakaqaq.flowing.utils.input.KeyUtil;

/**
 * AutoPlace: automatically re-uses the held block when the crosshair moves to a
 * new block face (bridge/scaffold helper). Ported from the Fabric Flowing.
 */
public class AutoPlace extends Module {
    private static final Method START_USE_ITEM = findStartUseItem();

    private final BooleanSetting holdRightClick = addSetting(new BooleanSetting("HoldRightClick", true));
    private final NumberSetting minCps = addSetting(new NumberSetting("MinCPS", 8, 1, 20, 1));
    private final NumberSetting maxCps = addSetting(new NumberSetting("MaxCPS", 12, 1, 20, 1));

    private long nextUseAt;
    private BlockPos lastTargetPos;
    private Direction lastTargetSide;

    public AutoPlace() {
        super("AutoPlace", "Automatically places blocks on new faces", Category.PLAYER);
        minCps.linkMaximum(maxCps);
    }

    @Override
    public boolean runsBeforeTick() {
        return true; // place packets must precede the movement packet (Grim "Post")
    }

    private static Method findStartUseItem() {
        try {
            Method method = Minecraft.class.getDeclaredMethod("startUseItem");
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @Override
    protected void onEnable() {
        nextUseAt = 0;
        resetPlacementTarget();
    }

    @Override
    protected void onDisable() {
        resetPlacementTarget();
    }

    @Override
    public void onTick() {
        if (Scaffold.isActive() || BlockIn.isPlacing()) {
            resetPlacementTarget();
            return;
        }
        if (mc.player == null || mc.level == null || mc.screen != null || mc.gameMode == null) {
            resetPlacementTarget();
            return;
        }
        if (holdRightClick.isEnabled() && !KeyUtil.isPhysicalKeyPressed(mc, mc.options.keyUse)) {
            resetPlacementTarget();
            return;
        }
        if (getBlockHand() == null) {
            resetPlacementTarget();
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() == HitResult.Type.MISS) {
            resetPlacementTarget();
            return;
        }
        Direction side = hit.getDirection();
        if (side == Direction.UP || side == Direction.DOWN) {
            resetPlacementTarget();
            return;
        }
        BlockPos targetPos = hit.getBlockPos();
        BlockState targetState = mc.level.getBlockState(targetPos);
        if (targetState.isAir() || !targetState.getFluidState().isEmpty()) {
            resetPlacementTarget();
            return;
        }
        if (targetPos.equals(lastTargetPos) && side == lastTargetSide) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now < nextUseAt) {
            return;
        }
        try {
            START_USE_ITEM.invoke(mc);
        } catch (ReflectiveOperationException e) {
            return;
        }
        lastTargetPos = targetPos.immutable();
        lastTargetSide = side;
        nextUseAt = now + randomClickDelay();
    }

    private InteractionHand getBlockHand() {
        ItemStack mainHand = mc.player.getMainHandItem();
        if (InventoryUtils.isBlock(mainHand)) {
            return InteractionHand.MAIN_HAND;
        }
        ItemStack offHand = mc.player.getOffhandItem();
        if (InventoryUtils.isBlock(offHand)) {
            return InteractionHand.OFF_HAND;
        }
        return null;
    }

    private long randomClickDelay() {
        double min = Math.min(minCps.getValue(), maxCps.getValue());
        double max = Math.max(minCps.getValue(), maxCps.getValue());
        double cps = min + ThreadLocalRandom.current().nextDouble() * (max - min);
        return Math.max(1L, Math.round(1000.0 / cps));
    }

    private void resetPlacementTarget() {
        lastTargetPos = null;
        lastTargetSide = null;
    }
}
