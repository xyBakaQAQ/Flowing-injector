package com.xybakaqaq.flowing.modules.impl.render;

import java.util.HashMap;
import java.util.Map;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.ToggleKeyMapping;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.neoforged.neoforge.client.settings.KeyConflictContext;

import com.xybakaqaq.flowing.render.gui.ClickGuiScreen;
import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;

/**
 * Opens the ClickGUI. Bound to Right Shift by default; pressing the bind opens
 * the screen instead of toggling the module.
 */
public class ClickGUI extends Module {
    private static final Map<Integer, Integer> SCAN_CODE_KEYS = new HashMap<>();
    private static LocalPlayer closingPlayer;
    private static ClientLevel closingLevel;
    // View state lives only in this process; reopening rebuilds layout without replacing the screen.
    private ClickGuiScreen sessionScreen;

    public ClickGUI() {
        super("ClickGUI", "Opens the module configuration GUI", Category.RENDER, GLFW.GLFW_KEY_RIGHT_SHIFT);
    }

    @Override
    public boolean supportsHoldBinding() {
        return false;
    }

    @Override
    public void onBindPressed() {
        if (sessionScreen == null) sessionScreen = new ClickGuiScreen();
        if (mc.screen != sessionScreen) mc.setScreen(sessionScreen);
    }

    /** The GUI owns its movement input independently of the InvMove module. */
    public static boolean ownsMovementInput() {
        return mc.screen instanceof ClickGuiScreen;
    }

    /** Returns the GUI/closing tick's input, or null when vanilla should own the input unchanged. */
    public static Input movementInput(ClientInput input) {
        if (!ownsMovementInput()) return resumeClosedInput(input);
        if (blocksMovementInput(input)) return Input.EMPTY;
        return new Input(physicalDown(mc.options.keyUp), physicalDown(mc.options.keyDown),
                physicalDown(mc.options.keyLeft), physicalDown(mc.options.keyRight),
                physicalDown(mc.options.keyJump), physicalDown(mc.options.keyShift),
                physicalDown(mc.options.keySprint));
    }

    /** Called from Screen.removed; Minecraft has not assigned the replacement screen there yet. */
    public static void finishMovementSession() {
        closingPlayer = mc.player;
        closingLevel = mc.level;
    }

    private static Input resumeClosedInput(ClientInput input) {
        LocalPlayer player = closingPlayer;
        ClientLevel level = closingLevel;
        closingPlayer = null;
        closingLevel = null;
        if (player == null || mc.player != player || mc.level != level || input != player.input
                || mc.screen != null || !mc.isWindowActive() || mc.getOverlay() != null) return null;
        // grabMouse/setAll already restores keyboard symbols on Windows. Only these types need help.
        for (KeyMapping mapping : new KeyMapping[] { mc.options.keyUp, mc.options.keyDown,
                mc.options.keyLeft, mc.options.keyRight, mc.options.keyJump, mc.options.keyShift, mc.options.keySprint }) {
            if (mapping.getKey().getType() == InputConstants.Type.KEYSYM) continue;
            boolean held = physicalDown(mapping);
            boolean toggle = mapping instanceof ToggleKeyMapping
                    && (mapping == mc.options.keyShift && mc.options.toggleCrouch().get()
                    || mapping == mc.options.keySprint && mc.options.toggleSprint().get());
            if (!toggle || held && !mapping.isDown()) mapping.setDown(held);
        }
        // KeyboardInput built its snapshot before this RETURN hook, so refresh this one tick too.
        return new Input(mc.options.keyUp.isDown(), mc.options.keyDown.isDown(), mc.options.keyLeft.isDown(),
                mc.options.keyRight.isDown(), mc.options.keyJump.isDown(), mc.options.keyShift.isDown(),
                mc.options.keySprint.isDown());
    }

    /** Block before movement modules can add jump/sprint to a text-editing or inactive GUI tick. */
    public static boolean blocksMovementInput(ClientInput input) {
        if (!(mc.screen instanceof ClickGuiScreen screen)) return false;
        return mc.player == null || mc.level == null || input != mc.player.input
                || !mc.player.isAlive() || !mc.isWindowActive() || mc.getOverlay() != null
                || screen.isTextInputFocused() || screen.isBindingKey();
    }

    private static boolean physicalDown(KeyMapping mapping) {
        // Keep the player's modifier rules, while bypassing only the inactive GUI conflict context.
        if (mapping.isUnbound() || !mapping.getKeyModifier().isActive(KeyConflictContext.IN_GAME)) return false;
        InputConstants.Key key = mapping.getKey();
        int code = key.getValue();
        long window = mc.getWindow().getWindow();
        return switch (key.getType()) {
            case KEYSYM -> knownKey(code) && InputConstants.isKeyDown(window, code);
            case MOUSE -> code >= GLFW.GLFW_MOUSE_BUTTON_1 && code <= GLFW.GLFW_MOUSE_BUTTON_LAST
                    && GLFW.glfwGetMouseButton(window, code) == GLFW.GLFW_PRESS;
            case SCANCODE -> {
                int keyCode = SCAN_CODE_KEYS.computeIfAbsent(code, ClickGUI::keyForScanCode);
                yield keyCode != GLFW.GLFW_KEY_UNKNOWN && InputConstants.isKeyDown(window, keyCode);
            }
        };
    }

    private static int keyForScanCode(int scanCode) {
        if (scanCode < 0) return GLFW.GLFW_KEY_UNKNOWN;
        for (int key = GLFW.GLFW_KEY_SPACE; key <= GLFW.GLFW_KEY_LAST; key++) {
            if (knownKey(key) && GLFW.glfwGetKeyScancode(key) == scanCode) return key;
        }
        return GLFW.GLFW_KEY_UNKNOWN;
    }

    /** GLFW has gaps between its key constants; avoid polling those invalid values. */
    private static boolean knownKey(int key) {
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
