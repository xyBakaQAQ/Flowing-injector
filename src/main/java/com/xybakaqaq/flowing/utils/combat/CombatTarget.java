package com.xybakaqaq.flowing.utils.combat;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.EntityHitResult;

import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.combat.KillAura;

/**
 * Combat target sources. The HUD and AutoBlock read the current KillAura selection or entity pick;
 * remembered aiming/attack targets remain separate from that current selection.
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

    /** Returns the remembered combat target without a distance limit. */
    public static LivingEntity resolve() {
        return resolve(Double.POSITIVE_INFINITY);
    }

    /** Returns a current HUD target without reading or updating the remembered combat target. */
    public static LivingEntity resolveHud() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return null;
        }
        KillAura aura = ModuleManager.getInstance().getModule(KillAura.class);
        LivingEntity selected = aura == null ? null : aura.getCurrentTarget();
        if (selected != null) {
            return selected;
        }
        if (mc.hitResult instanceof EntityHitResult hit
                && hit.getEntity() instanceof LivingEntity aimed
                && aimed == mc.crosshairPickEntity && aimed.level() == mc.level
                && mc.level.getEntity(aimed.getId()) == aimed && TargetUtils.isValid(aimed)) {
            return aimed;
        }
        return null;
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
                && (!TargetUtils.isValid(lastTarget) || lastTarget.level() != mc.level)) {
            lastTarget = null;
        }
        return lastTarget != null && lastTarget.distanceTo(mc.player) <= maxBlocks ? lastTarget : null;
    }
}
