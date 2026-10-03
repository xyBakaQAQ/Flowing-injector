package com.xybakaqaq.flowing.utils.combat;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Shared combat-target resolver driven by <b>both</b> aiming and attacking: the entity under the
 * crosshair updates the target every frame, and {@link #onAttack} records a hit. The remembered
 * target is kept while valid for combat and within range. Used by the target HUD and AutoBlock.
 */
public final class CombatTarget {

    private static LivingEntity lastTarget;

    private CombatTarget() {
    }

    /** Records the entity the player just attacked. */
    public static void onAttack(Entity entity) {
        if (entity instanceof LivingEntity living && TargetUtils.isValid(living)) {
            lastTarget = living;
        }
    }

    /** @return whether there is a combat target within {@code maxBlocks}. */
    public static boolean has(double maxBlocks) {
        return resolve(maxBlocks) != null;
    }

    /** @return the current combat target within {@code maxBlocks}, or {@code null}. */
    public static LivingEntity resolve(double maxBlocks) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            lastTarget = null;
            return null;
        }
        if (mc.crosshairPickEntity instanceof LivingEntity aimed && TargetUtils.isValid(aimed)
                && aimed.distanceTo(mc.player) <= maxBlocks) {
            lastTarget = aimed;
            return aimed;
        }
        if (lastTarget != null
                && (!TargetUtils.isValid(lastTarget) || lastTarget.level() != mc.level
                || lastTarget.distanceTo(mc.player) > maxBlocks)) {
            lastTarget = null;
        }
        return lastTarget;
    }
}
