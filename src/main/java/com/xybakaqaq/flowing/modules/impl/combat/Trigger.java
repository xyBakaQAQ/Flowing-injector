package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.TargetUtils;

/**
 * Triggerbot: automatically attacks the entity under the crosshair at a
 * randomized CPS rate. Bots are skipped via {@link TargetUtils}.
 */
public class Trigger extends Module {
    private final NumberSetting minCps = addSetting(new NumberSetting("MinCPS", 9, 1, 20, 1));
    private final NumberSetting maxCps = addSetting(new NumberSetting("MaxCPS", 12, 1, 20, 1));
    // 1.9+ cooldown: only swing when the attack strength bar is fully charged
    private final BooleanSetting perfectAttack = addSetting(new BooleanSetting("PerfectAttack", true));

    private long nextAttack;

    public Trigger() {
        super("Trigger", "Automatically attacks the entity you look at", Category.COMBAT);
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.level == null || mc.screen != null || mc.gameMode == null) {
            return;
        }
        LivingEntity target = TargetUtils.getCrosshairTarget();
        if (target == null) {
            return;
        }
        if (perfectAttack.isEnabled() && mc.player.getAttackStrengthScale(0.5f) < 1.0f) {
            return; // wait for a full charge so every hit deals max damage
        }
        long now = System.currentTimeMillis();
        if (now < nextAttack) {
            return;
        }
        mc.gameMode.attack(mc.player, target);
        mc.player.swing(InteractionHand.MAIN_HAND);
        nextAttack = now + randomDelay();
    }

    private long randomDelay() {
        double min = Math.min(minCps.getValue(), maxCps.getValue());
        double max = Math.max(minCps.getValue(), maxCps.getValue());
        double cps = min + ThreadLocalRandom.current().nextDouble() * (max - min);
        return (long) (1000.0 / cps);
    }
}
