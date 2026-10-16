package com.xybakaqaq.flowing.utils.input;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.neoforge.client.settings.KeyConflictContext;

import com.xybakaqaq.flowing.Flowing;

/**
 * Physical polling and temporary logical movement-key overrides.
 */
public final class KeyUtil {
    private static final Map<Integer, Integer> SCAN_CODE_KEYS = new HashMap<>();
    private static final Set<Object> AUTO_SNEAK_OWNERS = Collections.newSetFromMap(new IdentityHashMap<>());
    private static LocalPlayer sneakPlayer;
    private static ClientLevel sneakLevel;
    private static KeyMapping sneakMapping;
    private static boolean sneakBaseline;
    private static boolean sneakWasToggle;
    private static Field keyDownField;
    private static boolean keyDownFieldResolved;
    private static boolean keyDownFailureLogged;

    private KeyUtil() {
    }

    public static boolean isToggleKey(Minecraft mc, KeyMapping mapping) {
        return mc != null && mc.options != null && mapping instanceof ToggleKeyMapping
                && (mapping == mc.options.keyShift && mc.options.toggleCrouch().get()
                || mapping == mc.options.keySprint && mc.options.toggleSprint().get());
    }

    /** Sets an input state once, bypassing ToggleKeyMapping's press-to-flip behavior. */
    public static void setLogicalKeyDown(Minecraft mc, KeyMapping mapping, boolean held) {
        if (!isToggleKey(mc, mapping)) {
            mapping.setDown(held);
            return;
        }
        if (!keyDownFieldResolved) {
            keyDownFieldResolved = true;
            try {
                keyDownField = KeyMapping.class.getDeclaredField("isDown");
                keyDownField.setAccessible(true);
            } catch (ReflectiveOperationException | RuntimeException failure) {
                keyDownField = null;
                logKeyDownFailure(failure);
            }
        }
        if (keyDownField != null) {
            try {
                keyDownField.setBoolean(mapping, held);
                return;
            } catch (IllegalAccessException | RuntimeException failure) {
                keyDownField = null;
                logKeyDownFailure(failure);
            }
        }
        // Limited fallback: vanilla accepts a flip only while context and modifiers are active.
        if (mapping.isDown() != held) mapping.setDown(true);
    }

    private static void logKeyDownFailure(Throwable failure) {
        if (keyDownFailureLogged) return;
        keyDownFailureLogged = true;
        Flowing.LOGGER.warn("Cannot set toggle-key state directly; fallback cannot release it in inactive key contexts", failure);
    }

    /** Reads the user's crouch state without mistaking an automatic press for a manual toggle. */
    public static boolean manualSneakState(Minecraft mc) {
        synchronizeAutomaticSneak(mc);
        return AUTO_SNEAK_OWNERS.isEmpty() ? mc.options.keyShift.isDown() : sneakBaseline;
    }

    /** Eagle and Scaffold share one original crouch state until both release their override. */
    public static void forceAutomaticSneak(Minecraft mc, Object owner) {
        synchronizeAutomaticSneak(mc);
        if (mc.player == null || mc.level == null || !mc.isWindowActive() || mc.getOverlay() != null) return;
        if (AUTO_SNEAK_OWNERS.isEmpty()) {
            sneakPlayer = mc.player;
            sneakLevel = mc.level;
            sneakMapping = mc.options.keyShift;
            sneakBaseline = sneakMapping.isDown();
            sneakWasToggle = isToggleKey(mc, sneakMapping);
        }
        AUTO_SNEAK_OWNERS.add(owner);
        setLogicalKeyDown(mc, sneakMapping, true);
    }

    public static void releaseAutomaticSneak(Minecraft mc, Object owner) {
        synchronizeAutomaticSneak(mc);
        if (!AUTO_SNEAK_OWNERS.remove(owner)) return;
        if (!AUTO_SNEAK_OWNERS.isEmpty()) {
            setLogicalKeyDown(mc, sneakMapping, true);
            return;
        }
        boolean restored = sneakWasToggle && isToggleKey(mc, sneakMapping)
                ? sneakBaseline : isPhysicalKeyPressed(mc, sneakMapping);
        setLogicalKeyDown(mc, sneakMapping, restored);
        clearAutomaticSneak();
    }

    private static void synchronizeAutomaticSneak(Minecraft mc) {
        if (AUTO_SNEAK_OWNERS.isEmpty()) return;
        if (sneakPlayer != mc.player || sneakLevel != mc.level || sneakMapping != mc.options.keyShift
                || !mc.isWindowActive() || mc.getOverlay() != null) {
            // A previous world's or inactive window's automatic press must not become a manual toggle.
            setLogicalKeyDown(mc, sneakMapping, false);
            clearAutomaticSneak();
        }
    }

    private static void clearAutomaticSneak() {
        AUTO_SNEAK_OWNERS.clear();
        sneakPlayer = null;
        sneakLevel = null;
        sneakMapping = null;
        sneakBaseline = false;
        sneakWasToggle = false;
    }

    /** @return whether the physical key bound to the mapping is held right now. */
    public static boolean isPhysicalKeyPressed(Minecraft mc, KeyMapping mapping) {
        if (mc == null || mapping == null || mc.getWindow() == null || !mc.isWindowActive()
                || mapping.isUnbound() || !mapping.getKeyModifier().isActive(KeyConflictContext.IN_GAME)) {
            return false;
        }
        InputConstants.Key key = mapping.getKey();
        int code = key.getValue();
        if (code < 0) return false;
        long window = mc.getWindow().getWindow();
        return switch (key.getType()) {
            case KEYSYM -> isKnownKey(code) && InputConstants.isKeyDown(window, code);
            case MOUSE -> code <= GLFW.GLFW_MOUSE_BUTTON_LAST
                    && GLFW.glfwGetMouseButton(window, code) == GLFW.GLFW_PRESS;
            case SCANCODE -> {
                int keyCode = SCAN_CODE_KEYS.computeIfAbsent(code, KeyUtil::keyForScanCode);
                yield isKnownKey(keyCode) && InputConstants.isKeyDown(window, keyCode);
            }
        };
    }

    private static int keyForScanCode(int scanCode) {
        for (int key = GLFW.GLFW_KEY_SPACE; key <= GLFW.GLFW_KEY_LAST; key++) {
            if (isKnownKey(key) && GLFW.glfwGetKeyScancode(key) == scanCode) return key;
        }
        return GLFW.GLFW_KEY_UNKNOWN;
    }

    /** GLFW has gaps between its constants; polling a value in a gap reports an error. */
    public static boolean isKnownKey(int key) {
        return key == GLFW.GLFW_KEY_SPACE || key == GLFW.GLFW_KEY_APOSTROPHE
                || key >= GLFW.GLFW_KEY_COMMA && key <= GLFW.GLFW_KEY_9
                || key == GLFW.GLFW_KEY_SEMICOLON || key == GLFW.GLFW_KEY_EQUAL
                || key >= GLFW.GLFW_KEY_A && key <= GLFW.GLFW_KEY_RIGHT_BRACKET
                || key == GLFW.GLFW_KEY_GRAVE_ACCENT
                || key >= GLFW.GLFW_KEY_WORLD_1 && key <= GLFW.GLFW_KEY_WORLD_2
                || key >= GLFW.GLFW_KEY_ESCAPE && key <= GLFW.GLFW_KEY_END
                || key >= GLFW.GLFW_KEY_CAPS_LOCK && key <= GLFW.GLFW_KEY_PAUSE
                || key >= GLFW.GLFW_KEY_F1 && key <= GLFW.GLFW_KEY_F25
                || key >= GLFW.GLFW_KEY_KP_0 && key <= GLFW.GLFW_KEY_KP_EQUAL
                || key >= GLFW.GLFW_KEY_LEFT_SHIFT && key <= GLFW.GLFW_KEY_MENU;
    }
}
