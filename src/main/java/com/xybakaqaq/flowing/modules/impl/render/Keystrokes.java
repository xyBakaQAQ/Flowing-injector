package com.xybakaqaq.flowing.modules.impl.render;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;

/**
 * On-screen key display: the movement keys (W/A/S/D) and the mouse buttons, highlighting each while
 * pressed, with optional Space and Shift rows and a CPS counter on the mouse buttons. Draggable
 * while the chat screen is open.
 */
public class Keystrokes extends Module {
    private final BooleanSetting space = addSetting(new BooleanSetting("Space", true));
    private final BooleanSetting shift = addSetting(new BooleanSetting("Shift", true));
    private final BooleanSetting cps = addSetting(new BooleanSetting("CPS", false));

    public Keystrokes() {
        super("Keystrokes", "Shows your movement + mouse keys on screen", Category.RENDER);
    }

    public boolean showSpace() {
        return space.isEnabled();
    }

    public boolean showShift() {
        return shift.isEnabled();
    }

    public boolean showCps() {
        return cps.isEnabled();
    }
}
