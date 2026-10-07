package com.xybakaqaq.flowing.modules.impl.render;

import java.util.function.Function;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/** Screen-space boxes or vanilla glowing entity outlines, using the same target selection. */
public class ESP extends Module {
    private static final double MAX_DISTANCE_SQUARED = 64.0 * 64.0;
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "2D", "2D", "Glow"));
    private final BooleanSetting fill = addSetting(new BooleanSetting("Fill", false));
    private final BooleanSetting name = addSetting(new BooleanSetting("Name", true));
    private final BooleanSetting healthBar = addSetting(new BooleanSetting("HealthBar", true));
    private final BooleanSetting healthText = addSetting(new BooleanSetting("HealthText", true));
    private final BooleanSetting distance = addSetting(new BooleanSetting("Distance", true));
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting hostiles = addSetting(new BooleanSetting("Hostiles", true));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", true));

    public ESP() {
        super("ESP", "Highlight entities with 2D boxes or glowing outlines", Category.RENDER);
        for (Setting<?> setting : new Setting<?>[]{fill, name, healthBar, healthText, distance}) {
            setting.inGroup("2D").visibleWhen(this::is2D);
        }
        for (Setting<?> setting : new Setting<?>[]{players, hostiles, animals}) setting.inGroup("Targets");
    }

    /** Render callbacks only affect local display; no entity metadata is changed. */
    public static void installGlowHooks() {
        System.getProperties().put("flowing.callback.esp.glow", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return (Boolean) arguments[1] || isGlowTarget((Entity) arguments[0]);
        });
        System.getProperties().put("flowing.callback.esp.color", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            Entity entity = (Entity) arguments[0];
            return isGlowTarget(entity) ? entityColor(entity) : (Integer) arguments[1];
        });
    }

    private static boolean isGlowTarget(Entity entity) {
        ESP esp = ModuleManager.getInstance().getModule(ESP.class);
        return esp != null && esp.isEnabled() && esp.mode.is("Glow") && esp.shouldRender(entity);
    }

    public boolean is2D() {
        return mode.is("2D");
    }

    /** Preserve the existing ESP filters and distance limit in both modes. */
    public boolean shouldRender(Entity entity) {
        if (mc.player == null || mc.level == null || !TargetUtils.isValid(entity)
                || entity.level() != mc.level || entity.distanceToSqr(mc.player) > MAX_DISTANCE_SQUARED) return false;
        if (entity instanceof Player) return showPlayers();
        if (entity instanceof Enemy) return showHostiles();
        if (entity instanceof Animal) return showAnimals();
        return true;
    }

    /** Keep the existing entity-type colors for boxes and glowing outlines. */
    public static int entityColor(Entity entity) {
        if (entity instanceof Player) return 0xFFFF4040;
        if (entity instanceof Enemy) return 0xFFFFA030;
        if (entity instanceof Animal) return 0xFF54C85A;
        return 0xFFFFFFFF;
    }

    public boolean fill() {
        return fill.isEnabled();
    }

    public boolean showName() {
        return name.isEnabled();
    }

    public boolean showHealthBar() {
        return healthBar.isEnabled();
    }

    public boolean showHealthText() {
        return healthText.isEnabled();
    }

    public boolean showDistance() {
        return distance.isEnabled();
    }

    public boolean showPlayers() {
        return players.isEnabled();
    }

    public boolean showHostiles() {
        return hostiles.isEnabled();
    }

    public boolean showAnimals() {
        return animals.isEnabled();
    }
}
