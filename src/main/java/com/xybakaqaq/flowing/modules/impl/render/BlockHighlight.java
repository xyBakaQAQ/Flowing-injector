package com.xybakaqaq.flowing.modules.impl.render;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;

/**
 * Highlights the block the crosshair is pointing at with a colored box (outline + optional
 * translucent fill), replacing the default thin hit outline.
 */
public class BlockHighlight extends Module {
    private final ColorSetting color = addSetting(new ColorSetting("Color", 0xFFC20C0C));
    private final BooleanSetting fill = addSetting(new BooleanSetting("Fill", false));
    private final BooleanSetting throughWalls = addSetting(new BooleanSetting("ThroughWalls", true));

    public BlockHighlight() {
        super("BlockHighlight", "Highlights the block you are looking at", Category.RENDER);
    }

    public int color() {
        return color.getColor();
    }

    public boolean fill() {
        return fill.isEnabled();
    }

    public boolean throughWalls() {
        return throughWalls.isEnabled();
    }
}
