package com.xybakaqaq.flowing.utils.combat;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import com.xybakaqaq.flowing.modules.impl.combat.AntiBots;
import com.xybakaqaq.flowing.modules.impl.combat.Teams;

/**
 * Shared target filtering and selection for combat modules: validity checks
 * (alive, not self, not spectator, not a bot) and crosshair selection.
 */
public final class TargetUtils {
    private static final Minecraft mc = Minecraft.getInstance();

    private TargetUtils() {
    }

    /** @return whether the entity can be treated as a real combat target. */
    public static boolean isValid(Entity entity) {
        if (!(entity instanceof LivingEntity living) || entity == mc.player) {
            return false;
        }
        if (!living.isAlive() || living.isRemoved()) {
            return false;
        }
        if (entity instanceof Player player && (player.isSpectator() || player.isCreative())) {
            return false;
        }
        return !AntiBots.isBot(entity) && !Teams.isTeammate(entity);
    }

    /** @return the entity under the crosshair when it is a valid target, or null. */
    public static LivingEntity getCrosshairTarget() {
        return isValid(mc.crosshairPickEntity) ? (LivingEntity) mc.crosshairPickEntity : null;
    }
}
