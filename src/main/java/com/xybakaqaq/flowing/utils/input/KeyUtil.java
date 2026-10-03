package com.xybakaqaq.flowing.utils.input;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * Physical key-state helpers: bypass the logical {@link KeyMapping} state
 * (which is frozen while a screen is open) and read GLFW directly.
 */
public final class KeyUtil {

    private KeyUtil() {
    }

    /** @return whether the physical key bound to the mapping is held right now. */
    public static boolean isPhysicalKeyPressed(Minecraft mc, KeyMapping mapping) {
        if (mc == null || mc.getWindow() == null) {
            return false;
        }
        InputConstants.Key key = mapping.getKey();
        long window = mc.getWindow().getWindow();
        return switch (key.getType()) {
            case KEYSYM -> InputConstants.isKeyDown(window, key.getValue());
            case MOUSE -> GLFW.glfwGetMouseButton(window, key.getValue()) == GLFW.GLFW_PRESS;
            default -> false;
        };
    }
}
