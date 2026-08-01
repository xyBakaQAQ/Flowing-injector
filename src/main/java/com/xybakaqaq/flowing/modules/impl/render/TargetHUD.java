package com.xybakaqaq.flowing.modules.impl.render;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;

/**
 * Target HUD: shows the entity you aim at or most recently attacked (head for
 * players, name + animated health bar). Draggable while the chat screen is open.
 */
public class TargetHUD extends Module {
    private final NumberSetting distance = addSetting(new NumberSetting("Distance", 6.0, 1.0, 10.0, 1.0));

    public TargetHUD() {
        super("TargetHUD", "Shows info about your current target", Category.RENDER);
    }

    /** @return the max distance (blocks) the target stays shown. */
    public double distance() {
        return distance.getValue();
    }
}
