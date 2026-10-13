package com.xybakaqaq.flowing.events;

import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;

import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;

/** Shares physical press edges between keyboard callbacks and the tick fallback. */
final class ModuleBindHandler {
    private static final Map<Module, Integer> downKeys = new IdentityHashMap<>();
    // Raw keys are tracked too: a screen can bind a key after its press callback has run.
    private static final Set<Integer> blockedKeys = new HashSet<>();

    private ModuleBindHandler() {}

    static void onKey(int key, int action) {
        if (key == GLFW.GLFW_KEY_UNKNOWN || action == GLFW.GLFW_REPEAT) return;
        Minecraft mc = Minecraft.getInstance();
        ClickGUI clickGui = ModuleManager.getInstance().getModule(ClickGUI.class);
        boolean allowPress = canHandle(mc);
        if (action == GLFW.GLFW_RELEASE) blockedKeys.remove(key);
        else if (action == GLFW.GLFW_PRESS && !allowPress) blockedKeys.add(key);
        for (Module module : ModuleManager.getInstance().getModules()) {
            Integer previousKey = downKeys.get(module);
            if (action == GLFW.GLFW_RELEASE && previousKey != null && previousKey == key) {
                downKeys.remove(module);
                module.onBindReleased();
            } else if (action == GLFW.GLFW_PRESS && module.getKey() == key) {
                if (previousKey != null && previousKey != key) {
                    downKeys.remove(module);
                    module.onBindReleased();
                }
                boolean freshPress = downKeys.putIfAbsent(module, key) == null;
                if (allowPress && !blockedKeys.contains(key) && eligible(module, clickGui) && freshPress) {
                    module.onBindPressed();
                }
            }
        }
        if (!allowPress) releaseHeld();
    }

    /** Polling also releases holds after focus loss, menu opening, rebinding or world exit. */
    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClickGUI clickGui = ModuleManager.getInstance().getModule(ClickGUI.class);
        boolean allowPress = canHandle(mc);
        long window = mc.getWindow().getWindow();
        blockedKeys.removeIf(key -> !InputConstants.isKeyDown(window, key));
        for (Module module : ModuleManager.getInstance().getModules()) {
            int key = module.getKey();
            Integer previousKey = downKeys.get(module);
            if (previousKey != null && previousKey != key) {
                downKeys.remove(module);
                module.onBindReleased();
            }
            boolean down = key != GLFW.GLFW_KEY_UNKNOWN && InputConstants.isKeyDown(window, key);
            if (down) {
                if (!allowPress) blockedKeys.add(key);
                boolean freshPress = downKeys.putIfAbsent(module, key) == null;
                if (!allowPress || !eligible(module, clickGui)) module.onBindReleased();
                else if (freshPress && !blockedKeys.contains(key)) module.onBindPressed();
            } else {
                downKeys.remove(module);
                module.onBindReleased();
            }
        }
    }

    static void clear() {
        releaseHeld();
        downKeys.clear();
        blockedKeys.clear();
    }

    private static void releaseHeld() {
        for (Module module : ModuleManager.getInstance().getModules()) module.onBindReleased();
    }

    private static boolean canHandle(Minecraft mc) {
        return mc.player != null && mc.level != null && mc.screen == null && mc.getOverlay() == null
                && mc.isWindowActive();
    }

    private static boolean eligible(Module module, ClickGUI clickGui) {
        return module != clickGui && (clickGui == null || module.getKey() != clickGui.getKey());
    }
}
