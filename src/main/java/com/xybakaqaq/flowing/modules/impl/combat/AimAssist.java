package com.xybakaqaq.flowing.modules.impl.combat;

import org.lwjgl.glfw.GLFW;

import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;

/**
 * Aim assist: smoothly rotates the camera towards the nearest valid target
 * within range and FOV. Bot/team filtering comes from {@link TargetUtils}.
 * Note: rotating between ticks can trip Grim's Simulation check.
 */
public class AimAssist extends Module {
    private final NumberSetting range = addSetting(new NumberSetting("Range", 4.5, 1, 8, 0.1));
    private final NumberSetting fov = addSetting(new NumberSetting("FOV", 90, 10, 360, 5));
    // Fraction of the remaining angle covered per tick (1 = instant snap)
    private final NumberSetting speed = addSetting(new NumberSetting("Speed", 0.3, 0.05, 1, 0.05));
    private final BooleanSetting clickOnly = addSetting(new BooleanSetting("ClickOnly", true));
    private final BooleanSetting swordOnly = addSetting(new BooleanSetting("SwordOnly", true));
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting hostiles = addSetting(new BooleanSetting("Hostiles", true));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", false));

    public AimAssist() {
        super("AimAssist", "Smoothly aims at the nearest valid target", Category.COMBAT);
    }

    /**
     * Per-frame smooth rotation, called from the render pipeline (every frame,
     * not every tick). The speed fraction is scaled by the elapsed frame time
     * so the aim feels identical at any frame rate.
     */
    public void onFrame() {
        if (mc.player == null || mc.level == null || mc.screen != null
                || !mc.isWindowActive() || mc.getOverlay() != null) {
            return;
        }
        if (clickOnly.isEnabled() && GLFW.glfwGetMouseButton(mc.getWindow().getWindow(),
                GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS) {
            return;
        }
        if (swordOnly.isEnabled() && !mc.player.getMainHandItem().is(ItemTags.SWORDS)) {
            return;
        }
        LivingEntity target = selectTarget();
        if (target == null) {
            return;
        }
        // Assist, not lock: once the crosshair is anywhere on the target the
        // player has full control (e.g. adjust to the head); the assist only
        // re-engages when the crosshair slips off the entity.
        if (mc.crosshairPickEntity == target) {
            return;
        }
        float[] rotations = rotationsTo(target);
        float factor = (float) (speed.getValue() * mc.getDeltaTracker().getRealtimeDeltaTicks());
        factor = Math.min(factor, 1.0f);
        float yaw = mc.player.getYRot() + Mth.wrapDegrees(rotations[0] - mc.player.getYRot()) * factor;
        float pitch = mc.player.getXRot() + Mth.wrapDegrees(rotations[1] - mc.player.getXRot()) * factor;
        mc.player.setYRot(yaw);
        mc.player.setXRot(Mth.clamp(pitch, -90.0f, 90.0f));
    }

    /** @return the nearest valid target inside the configured FOV cone, or null. */
    private LivingEntity selectTarget() {
        LivingEntity best = null;
        double rangeSquared = range.getValue() * range.getValue();
        double bestDistance = Double.MAX_VALUE;
        float halfFov = fov.getValue().floatValue() * 0.5f;
        float playerYaw = mc.player.getYRot();
        for (Entity candidate : mc.level.entitiesForRendering()) {
            if (!(candidate instanceof LivingEntity entity) || !acceptsType(entity)) {
                continue;
            }
            double distance = mc.player.distanceToSqr(entity);
            if (distance > rangeSquared || distance >= bestDistance || !TargetUtils.isValid(entity)) continue;
            float yawDiff = Math.abs(Mth.wrapDegrees(yawTo(entity) - playerYaw));
            if (yawDiff > halfFov) {
                continue;
            }
            bestDistance = distance;
            best = entity;
        }
        return best;
    }

    private boolean acceptsType(LivingEntity entity) {
        if (entity instanceof Player) {
            return players.isEnabled();
        }
        if (entity instanceof Enemy) {
            return hostiles.isEnabled();
        }
        if (entity instanceof Animal) {
            return animals.isEnabled();
        }
        return false;
    }

    /** Yaw/pitch from the player's eyes to the target's upper chest. */
    private float[] rotationsTo(LivingEntity target) {
        double dx = target.getX() - mc.player.getX();
        double dy = target.getY() + target.getBbHeight() * 0.7
                - (mc.player.getY() + mc.player.getEyeHeight());
        double dz = target.getZ() - mc.player.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        return new float[]{yaw, pitch};
    }

    private float yawTo(LivingEntity target) {
        return (float) (Math.toDegrees(Math.atan2(target.getZ() - mc.player.getZ(),
                target.getX() - mc.player.getX())) - 90.0);
    }
}
