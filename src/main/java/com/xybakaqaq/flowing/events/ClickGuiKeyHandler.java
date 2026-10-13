package com.xybakaqaq.flowing.events;

import java.util.function.Function;
import org.lwjgl.glfw.GLFW;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;
import com.xybakaqaq.flowing.render.gui.ClickGuiScreen;

public final class ClickGuiKeyHandler {
    private static int consumedKey = GLFW.GLFW_KEY_UNKNOWN;

    private ClickGuiKeyHandler() {}

    public static void install() {
        System.getProperties().put("flowing.callback.keyPress", (Function<Object, Boolean>) ClickGuiKeyHandler::onKey);
    }

    private static boolean onKey(Object value) {
        Object[] args = (Object[]) value;
        long window = (Long) args[0];
        int key = (Integer) args[1];
        int scanCode = (Integer) args[2];
        int action = (Integer) args[3];
        Minecraft mc = Minecraft.getInstance();
        if (window != mc.getWindow().getWindow()) return false;
        ModuleBindHandler.onKey(key, action);
        if (consumedKey != GLFW.GLFW_KEY_UNKNOWN && key == consumedKey) {
            if (action == GLFW.GLFW_RELEASE) {
                consumedKey = GLFW.GLFW_KEY_UNKNOWN;
                KeyMapping.set(InputConstants.getKey(key, scanCode), false);
            }
            return true;
        }
        var module = ModuleManager.getInstance().getModule(ClickGUI.class);
        if (module == null || key == GLFW.GLFW_KEY_UNKNOWN || key != module.getKey()
                || action != GLFW.GLFW_PRESS || mc.getOverlay() != null) return false;
        // Allow the current bind to be assigned to another module in the GUI.
        if (mc.screen instanceof ClickGuiScreen screen
                && (screen.isBindingKey() || screen.isTextInputFocused())) return false;
        consumedKey = key;
        KeyMapping.set(InputConstants.getKey(key, scanCode), false);
        if (mc.screen instanceof ClickGuiScreen) mc.setScreen(null);
        else module.onBindPressed();
        ModuleBindHandler.tick();
        return true;
    }
}
