package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.movement.Sprint;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;

/** Controls only the horizontal slowdown applied by Player.attack. */
public final class KeepSprint extends Module {
    private final NumberSetting minMotion = addSetting(new NumberSetting("MinMotion", 100, 0, 100, 1));
    private final NumberSetting maxMotion = addSetting(new NumberSetting("MaxMotion", 100, 0, 100, 1));
    private final NumberSetting minHurtMotion = addSetting(new NumberSetting("MinMotionWhenHurt", 100, 0, 100, 1));
    private final NumberSetting maxHurtMotion = addSetting(new NumberSetting("MaxMotionWhenHurt", 100, 0, 100, 1));
    private final NumberSetting minHurtTime = addSetting(new NumberSetting("MinHurtTime", 1, 1, 10, 1));
    private final NumberSetting maxHurtTime = addSetting(new NumberSetting("MaxHurtTime", 10, 1, 10, 1));
    private final NumberSetting chance = addSetting(new NumberSetting("Chance", 100, 0, 100, 1));

    private Player owner;
    private int sprintTick = Integer.MIN_VALUE;
    private boolean attackSprinting;
    private boolean restoreSprint;

    public KeepSprint() {
        super("KeepSprint", "Keep sprinting and control horizontal attack slowdown", Category.COMBAT);
        minMotion.linkMaximum(maxMotion);
        minHurtMotion.linkMaximum(maxHurtMotion);
        minHurtTime.linkMaximum(maxHurtTime);
        minMotion.inGroup("Motion");
        maxMotion.inGroup("Motion");
        for (var setting : new NumberSetting[]{minHurtMotion, maxHurtMotion, minHurtTime, maxHurtTime}) {
            setting.inGroup("When Hurt");
        }
    }

    @Override
    protected void onDisable() {
        owner = null;
        sprintTick = Integer.MIN_VALUE;
        restoreSprint = false;
    }

    private static KeepSprint active(Player player) {
        if (player != mc.player || !mc.isSameThread()) return null;
        KeepSprint module = ModuleManager.getInstance().getModule(KeepSprint.class);
        return module != null && module.isEnabled() ? module : null;
    }

    public static void beforeAttack(Player player) {
        KeepSprint module = active(player);
        if (module == null) return;
        module.restoreSprint = false;
        if (module.owner != player || module.sprintTick != player.tickCount) {
            module.owner = player;
            module.sprintTick = player.tickCount;
            module.attackSprinting = player.isSprinting();
        }
    }

    /** Keep the original sprint-knockback eligibility after a hit consumes it in this tick. */
    public static boolean attackSprinting(Player player, boolean original) {
        KeepSprint module = active(player);
        return module == null ? original : original && module.attackSprinting && !Sprint.shouldPreventSprint();
    }

    public static Vec3 attackMotion(Player player, Vec3 original) {
        KeepSprint module = active(player);
        if (module == null) return original;
        module.restoreSprint = player.isSprinting();
        module.attackSprinting = false;
        double factor = 0.6;
        if (ThreadLocalRandom.current().nextDouble(100) < module.chance.getValue()) {
            boolean hurt = player.hurtTime >= module.minHurtTime.getValue()
                    && player.hurtTime <= module.maxHurtTime.getValue();
            double min = (hurt ? module.minHurtMotion : module.minMotion).getValue();
            double max = (hurt ? module.maxHurtMotion : module.maxMotion).getValue();
            factor = (min + ThreadLocalRandom.current().nextDouble() * (max - min)) / 100.0;
        }
        Vec3 beforeSlowdown = player.getDeltaMovement();
        return new Vec3(beforeSlowdown.x * factor, original.y, beforeSlowdown.z * factor);
    }

    public static void afterAttack(Player player) {
        KeepSprint module = active(player);
        if (module == null) return;
        if (module.restoreSprint && !Sprint.shouldPreventSprint()) player.setSprinting(true);
        module.restoreSprint = false;
    }
}
