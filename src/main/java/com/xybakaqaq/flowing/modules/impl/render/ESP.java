package com.xybakaqaq.flowing.modules.impl.render;

import java.util.function.Function;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;
import com.xybakaqaq.flowing.utils.EaseCation.PlayerAdapter;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/** Normal 2D boxes, LB-style billboards or glowing outlines, sharing filters and colors. */
public class ESP extends Module {
    private static final double MAX_DISTANCE_SQUARED = 64.0 * 64.0;
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "2D", "2D", "Glow"));
    private final BooleanSetting lbStyle = addSetting(new BooleanSetting("LBStyle", false));
    private final NumberSetting lbScale = addSetting(new NumberSetting("Scale", 0.1, 0.02, 0.3, 0.01));
    private final NumberSetting lbYOffset = addSetting(new NumberSetting("YOffset", 0, -1, 1, 0.05));
    private final NumberSetting lbBackgroundAlpha = addSetting(new NumberSetting("BackgroundAlpha", 150, 0, 255, 1));
    private final BooleanSetting teamColor = addSetting(new BooleanSetting("TeamColor", true));
    private final ColorSetting playerColor = addSetting(new ColorSetting("PlayerColor", 0xFFFF4040));
    private final ColorSetting hostileColor = addSetting(new ColorSetting("HostileColor", 0xFFFFA030));
    private final ColorSetting animalColor = addSetting(new ColorSetting("AnimalColor", 0xFF54C85A));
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
        for (Setting<?> setting : new Setting<?>[]{teamColor, playerColor, hostileColor, animalColor}) {
            setting.inGroup("Colors");
        }
        lbStyle.inGroup("2D").visibleWhen(this::is2D);
        for (Setting<?> setting : new Setting<?>[]{fill, name, healthBar, healthText, distance}) {
            setting.inGroup("2D").visibleWhen(() -> is2D() && !lbStyle());
        }
        for (Setting<?> setting : new Setting<?>[]{lbScale, lbYOffset, lbBackgroundAlpha}) {
            setting.inGroup("LBStyle").visibleWhen(this::lbStyle);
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

    public boolean lbStyle() {
        return is2D() && lbStyle.isEnabled();
    }

    public float lbScale() { return lbScale.getValue().floatValue(); }
    public double lbYOffset() { return lbYOffset.getValue(); }
    public int lbBackgroundAlpha() { return lbBackgroundAlpha.getValue().intValue(); }

    /** Preserve the existing ESP filters and distance limit in every mode. */
    public boolean shouldRender(Entity entity) {
        if (mc.player == null || mc.level == null || !TargetUtils.isValid(entity)
                || entity.level() != mc.level || entity.distanceToSqr(mc.player) > MAX_DISTANCE_SQUARED) return false;
        if (entity instanceof Player) return showPlayers();
        if (entity instanceof Enemy) return showHostiles();
        if (entity instanceof Animal) return showAnimals();
        return false;
    }

    /** All render modes share custom colors, with player team colors taking precedence. */
    public static int entityColor(Entity entity) {
        ESP esp = ModuleManager.getInstance().getModule(ESP.class);
        if (entity instanceof Player player) {
            if (esp != null && esp.teamColor.isEnabled()) {
                Integer rgb = PlayerAdapter.teamColor(player);
                if (rgb != null) return 0xFF000000 | (rgb & 0xFFFFFF);
            }
            return esp == null ? 0xFFFF4040 : esp.playerColor.getColor();
        }
        if (entity instanceof Enemy) return esp == null ? 0xFFFFA030 : esp.hostileColor.getColor();
        if (entity instanceof Animal) return esp == null ? 0xFF54C85A : esp.animalColor.getColor();
        return 0xFFFFFFFF;
    }

    public boolean fill() {
        return !lbStyle() && fill.isEnabled();
    }

    public boolean showName() {
        return !lbStyle() && name.isEnabled();
    }

    public boolean showHealthBar() {
        return !lbStyle() && healthBar.isEnabled();
    }

    public boolean showHealthText() {
        return !lbStyle() && healthText.isEnabled();
    }

    public boolean showDistance() {
        return !lbStyle() && distance.isEnabled();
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
