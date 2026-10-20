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

import net.minecraft.ChatFormatting;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;

/** Screen-space boxes, LiquidBounce legacy markers or glowing outlines, sharing target selection. */
public class ESP extends Module {
    private static final double MAX_DISTANCE_SQUARED = 64.0 * 64.0;
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "2D", "2D", "Glow", "lb2d"));
    private final NumberSetting lb2dScale = addSetting(new NumberSetting("Scale", 0.1, 0.02, 0.3, 0.01));
    private final NumberSetting lb2dYOffset = addSetting(new NumberSetting("YOffset", 0, -1, 1, 0.05));
    private final NumberSetting lb2dBackgroundAlpha = addSetting(new NumberSetting("BackgroundAlpha", 150, 0, 255, 1));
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
        super("ESP", "Highlight entities with 2D boxes, lb2d markers or glowing outlines", Category.RENDER);
        for (Setting<?> setting : new Setting<?>[]{lb2dScale, lb2dYOffset, lb2dBackgroundAlpha}) {
            setting.inGroup("lb2d").visibleWhen(this::isLb2d);
        }
        for (Setting<?> setting : new Setting<?>[]{teamColor, playerColor, hostileColor, animalColor}) {
            setting.inGroup("Colors");
        }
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

    public boolean isLb2d() {
        return mode.is("lb2d");
    }

    public float lb2dScale() {
        return lb2dScale.getValue().floatValue();
    }

    public double lb2dYOffset() {
        return lb2dYOffset.getValue();
    }

    public int lb2dBackgroundAlpha() {
        return lb2dBackgroundAlpha.getValue().intValue();
    }

    /** Preserve the existing ESP filters and distance limit in every mode. */
    public boolean shouldRender(Entity entity) {
        if (mc.player == null || mc.level == null || !TargetUtils.isValid(entity)
                || entity.level() != mc.level || entity.distanceToSqr(mc.player) > MAX_DISTANCE_SQUARED) return false;
        if (entity instanceof Player) return showPlayers();
        if (entity instanceof Enemy) return showHostiles();
        if (entity instanceof Animal) return showAnimals();
        return true;
    }

    /** All render modes share custom colors, with player team colors taking precedence. */
    public static int entityColor(Entity entity) {
        ESP esp = ModuleManager.getInstance().getModule(ESP.class);
        if (entity instanceof Player player) {
            if (esp != null && esp.teamColor.isEnabled()) {
                PlayerTeam team = player.getTeam();
                ChatFormatting formatting = team == null ? null : team.getColor();
                Integer rgb = formatting == null ? null : formatting.getColor();
                if (rgb != null) return 0xFF000000 | (rgb & 0xFFFFFF);
            }
            return esp == null ? 0xFFFF4040 : esp.playerColor.getColor();
        }
        if (entity instanceof Enemy) return esp == null ? 0xFFFFA030 : esp.hostileColor.getColor();
        if (entity instanceof Animal) return esp == null ? 0xFF54C85A : esp.animalColor.getColor();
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
