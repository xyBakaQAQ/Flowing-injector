package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;

/**
 * Triggerbot: automatically attacks the entity under the crosshair at a
 * randomized CPS rate. Bots are skipped via {@link TargetUtils}.
 */
public class Trigger extends Module {
    private final NumberSetting minCps = addSetting(new NumberSetting("MinCPS", 9, 1, 20, 1));
    private final NumberSetting maxCps = addSetting(new NumberSetting("MaxCPS", 12, 1, 20, 1));
    // 1.9+ cooldown: only swing when the attack strength bar is fully charged
    private final BooleanSetting perfectAttack = addSetting(new BooleanSetting("PerfectAttack", true));
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting hostiles = addSetting(new BooleanSetting("Hostiles", true));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", false));

    private long nextAttack;

    public Trigger() {
        super("Trigger", "Automatically attacks the entity you look at", Category.COMBAT);
        minCps.linkMaximum(maxCps);
    }

    @Override
    public boolean runsBeforeTick() {
        return true; // attack packets must precede the movement packet (Grim "Post")
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.level == null || mc.screen != null || mc.gameMode == null) {
            return;
        }
        // Vanilla startAttack refuses to attack while eating/drawing a bow/etc.
        if (mc.player.isHandsBusy()) {
            return;
        }
        LivingEntity target = TargetUtils.getCrosshairTarget();
        if (target == null || !acceptsType(target)) {
            return;
        }
        if (perfectAttack.isEnabled() && mc.player.getAttackStrengthScale(0.5f) < 1.0f) {
            return; // wait for a full charge so every hit deals max damage
        }
        long now = System.currentTimeMillis();
        if (now < nextAttack) {
            return;
        }
        if (Criticals.shouldWaitForCrit(target)) return;
        mc.gameMode.attack(mc.player, target);
        mc.player.swing(InteractionHand.MAIN_HAND);
        nextAttack = now + randomDelay();
    }

    /** Unclassified entities (villagers, golems, ...) are never attacked. */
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

    private long randomDelay() {
        double min = Math.min(minCps.getValue(), maxCps.getValue());
        double max = Math.max(minCps.getValue(), maxCps.getValue());
        double cps = min + ThreadLocalRandom.current().nextDouble() * (max - min);
        return (long) (1000.0 / cps);
    }
}
