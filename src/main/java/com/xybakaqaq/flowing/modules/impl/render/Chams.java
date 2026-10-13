package com.xybakaqaq.flowing.modules.impl.render;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;
import com.xybakaqaq.flowing.utils.render.ChamsRenderer;

public final class Chams extends Module {
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting hostiles = addSetting(new BooleanSetting("Hostiles", false));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", false));

    public Chams() {
        super("Chams", "Shows textured entity models through walls", Category.RENDER);
        for (Setting<?> setting : new Setting<?>[]{players, hostiles, animals}) setting.inGroup("Targets");
    }

    public boolean shouldRender(Entity entity) {
        if (!isEnabled() || mc.player == null || mc.level == null || !TargetUtils.isValid(entity)
                || entity.level() != mc.level) return false;
        if (entity instanceof Player) return players.isEnabled();
        if (entity instanceof Enemy) return hostiles.isEnabled();
        if (entity instanceof Animal) return animals.isEnabled();
        return false;
    }

    @Override
    protected void onDisable() {
        ChamsRenderer.close();
    }
}
