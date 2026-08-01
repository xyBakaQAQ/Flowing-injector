package com.xybakaqaq.flowing.modules.impl.render;

import org.lwjgl.glfw.GLFW;

import com.xybakaqaq.flowing.render.gui.clickgui.ClickGuiScreen;
import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;

/**
 * Opens the ClickGUI. Bound to Right Shift by default; pressing the bind opens
 * the screen instead of toggling the module.
 */
public class ClickGUI extends Module {

    public ClickGUI() {
        super("ClickGUI", "Opens the module configuration GUI", Category.RENDER, GLFW.GLFW_KEY_RIGHT_SHIFT);
    }

    @Override
    public void onBindPressed() {
        mc.setScreen(new ClickGuiScreen());
    }
}
