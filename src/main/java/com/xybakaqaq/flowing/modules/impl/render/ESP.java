package com.xybakaqaq.flowing.modules.impl.render;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;

/**
 * 2D ESP: draws a screen-space box around entities. Name, health bar, health
 * number and distance each have their own toggle.
 */
public class ESP extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "2D", "2D"));
    private final BooleanSetting fill = addSetting(new BooleanSetting("Fill", false));
    private final BooleanSetting name = addSetting(new BooleanSetting("Name", true));
    private final BooleanSetting healthBar = addSetting(new BooleanSetting("HealthBar", true));
    private final BooleanSetting healthText = addSetting(new BooleanSetting("HealthText", true));
    private final BooleanSetting distance = addSetting(new BooleanSetting("Distance", true));
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting hostiles = addSetting(new BooleanSetting("Hostiles", true));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", true));

    public ESP() {
        super("ESP", "Draws a 2D box around entities", Category.RENDER);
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
