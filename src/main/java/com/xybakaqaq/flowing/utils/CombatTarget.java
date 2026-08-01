package com.xybakaqaq.flowing.utils;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Shared combat-target resolver driven by <b>both</b> aiming and attacking: the entity under the
 * crosshair updates the target every frame, and {@link #onAttack} records a hit. The remembered
 * target is kept while alive and within range. Used by the target HUD.
 */
public final class CombatTarget {

    private static LivingEntity lastTarget;

    private CombatTarget() {
    }

    /** Records the entity the player just attacked. */
    public static void onAttack(Entity entity) {
        if (entity instanceof LivingEntity living) {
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
            return null;
        }
        if (mc.crosshairPickEntity instanceof LivingEntity aimed && aimed != mc.player
                && aimed.isAlive() && !aimed.isRemoved()) {
            lastTarget = aimed;
            return aimed;
        }
        if (lastTarget != null
                && (!lastTarget.isAlive() || lastTarget.isRemoved()
                || lastTarget.distanceTo(mc.player) > maxBlocks)) {
            lastTarget = null;
        }
        return lastTarget;
    }
}
