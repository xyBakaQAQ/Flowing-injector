package com.xybakaqaq.flowing.modules.impl.player;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.inventory.InventoryUtils;
import com.xybakaqaq.flowing.utils.input.KeyUtil;
import com.xybakaqaq.flowing.utils.movement.MoveUtil;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;

/**
 * Eagle: sneaks automatically at block edges while bridging.
 * Ported from the Fabric Flowing.
 */
public class Eagle extends Module {
    private static final double EDGE_CHECK_DISTANCE = 0.32D;
    private static final double EDGE_CHECK_DROP = 0.55D;
    private static final double EDGE_CHECK_INSET = 0.05D;

    private final BooleanSetting blocksOnly = addSetting(new BooleanSetting("BlocksOnly", true));
    private final BooleanSetting requiredPitch = addSetting(new BooleanSetting("RequiredPitch", false));
    private final NumberSetting pitch = addSetting(new NumberSetting("Pitch", 45, 0, 90, 1));

    private boolean forcingSneak;
    private float lastWorldX;
    private float lastWorldZ;

    public Eagle() {
        super("Eagle", "Automatically sneaks at block edges", Category.PLAYER);
    }

    @Override
    protected void onDisable() {
        releaseSneak();
        clearMovementState();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.level == null || mc.screen != null
                || !mc.isWindowActive() || mc.getOverlay() != null) {
            resetState();
            return;
        }
        if (!mc.player.onGround() || mc.player.getAbilities().flying
                || mc.player.onClimbable() || mc.player.isInWater()) {
            resetState();
            return;
        }
        if (requiredPitch.isEnabled() && mc.player.getXRot() < pitch.getValue()) {
            resetState();
            return;
        }
        if (blocksOnly.isEnabled() && !isHoldingBlocks()) {
            resetState();
            return;
        }

        boolean moving = MoveUtil.isInputtingMovement(mc);
        boolean pressingMovementKeys = MoveUtil.isPressingMovementKeys(mc);
        if (moving) {
            float forward = mc.player.input.getMoveVector().y;
            float sideways = mc.player.input.getMoveVector().x;
            Float movementYaw = RotationManager.getMovementYaw();
            float yawRadians = (movementYaw == null ? mc.player.getYRot() : movementYaw) * Mth.DEG_TO_RAD;
            // Corrected input is expressed in the physics yaw, not the restored camera yaw.
            lastWorldX = -Mth.sin(yawRadians) * forward + Mth.cos(yawRadians) * sideways;
            lastWorldZ = Mth.cos(yawRadians) * forward + Mth.sin(yawRadians) * sideways;
        } else if (!pressingMovementKeys && !forcingSneak) {
            resetState();
            return;
        }

        if (shouldSneakAtEdge(lastWorldX, lastWorldZ)) {
            KeyUtil.forceAutomaticSneak(mc, this);
            forcingSneak = true;
            return;
        }

        resetState();
    }

    private boolean shouldSneakAtEdge(float worldX, float worldZ) {
        float length = Mth.sqrt(worldX * worldX + worldZ * worldZ);
        if (length <= 0.0F) {
            return false;
        }

        double offsetX = worldX / length * EDGE_CHECK_DISTANCE;
        double offsetZ = worldZ / length * EDGE_CHECK_DISTANCE;

        AABB supportBox = mc.player.getBoundingBox()
                .move(offsetX, -EDGE_CHECK_DROP, offsetZ)
                .deflate(EDGE_CHECK_INSET, 0.0D, EDGE_CHECK_INSET);

        return mc.level.noCollision(mc.player, supportBox);
    }

    private boolean isHoldingBlocks() {
        return InventoryUtils.isBlock(mc.player.getMainHandItem())
                || InventoryUtils.isBlock(mc.player.getOffhandItem());
    }

    private void resetState() {
        releaseSneak();
        clearMovementState();
    }

    private void clearMovementState() {
        lastWorldX = 0.0F;
        lastWorldZ = 0.0F;
    }

    private void releaseSneak() {
        if (!forcingSneak) {
            return;
        }
        KeyUtil.releaseAutomaticSneak(mc, this);
        forcingSneak = false;
    }
}
