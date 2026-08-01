package com.xybakaqaq.flowing.render.gui.keystrokes;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.Keystrokes;
import com.xybakaqaq.flowing.utils.DragState;

/**
 * On-screen key display (the {@code Keystrokes} module): movement keys and mouse buttons that light
 * up while pressed, with optional Space / Shift rows and a CPS counter on the mouse buttons.
 * Draggable while the chat screen is open.
 */
public final class KeystrokesWidget {

    private static final int KEY = 20;
    private static final int PAD = 2;
    private static final int TEXT = 0xFFE8E8EA;
    private static final int BG = 0x9014141A;
    private static final int BG_PRESSED = 0xCC2E2E3A;

    private static final DragState drag = new DragState("Keystrokes");
    private static final List<Long> leftClicks = new ArrayList<>();
    private static final List<Long> rightClicks = new ArrayList<>();
    private static boolean leftWasDown;
    private static boolean rightWasDown;

    private KeystrokesWidget() {
    }

    public static void render(GuiGraphics g, boolean chatOpen) {
        Module module = ModuleManager.getInstance().getModule(Keystrokes.class);
        if (!(module instanceof Keystrokes keystrokes) || !module.isEnabled()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }

        List<Cap> caps = new ArrayList<>();
        int row = 0;
        caps.add(new Cap("W", KEY + PAD, row, KEY, () -> mc.options.keyUp.isDown()));
        row += KEY + PAD;
        caps.add(new Cap("A", 0, row, KEY, () -> mc.options.keyLeft.isDown()));
        caps.add(new Cap("S", KEY + PAD, row, KEY, () -> mc.options.keyDown.isDown()));
        caps.add(new Cap("D", (KEY + PAD) * 2, row, KEY, () -> mc.options.keyRight.isDown()));
        row += KEY + PAD;
        int wide = KEY + (KEY + PAD) / 2;
        boolean leftDown = mouseDown(GLFW.GLFW_MOUSE_BUTTON_LEFT);
        boolean rightDown = mouseDown(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
        caps.add(new Cap(cpsLabel(keystrokes, "LMB", leftClicks, leftDown, leftWasDown), 0, row, wide, () -> leftDown));
        caps.add(new Cap(cpsLabel(keystrokes, "RMB", rightClicks, rightDown, rightWasDown), wide + PAD, row, wide, () -> rightDown));
        leftWasDown = leftDown;
        rightWasDown = rightDown;
        row += KEY + PAD;
        if (keystrokes.showSpace()) {
            caps.add(new Cap("SPACE", 0, row, (KEY + PAD) * 3 - PAD, () -> mc.options.keyJump.isDown()));
            row += KEY + PAD;
        }
        if (keystrokes.showShift()) {
            caps.add(new Cap("SHIFT", 0, row, (KEY + PAD) * 3 - PAD, () -> mc.options.keyShift.isDown()));
            row += KEY + PAD;
        }

        int panelW = (KEY + PAD) * 3 + PAD;
        int panelH = row + PAD;
        drag.update(chatOpen, panelW, panelH, g.guiWidth(), g.guiHeight(), 10, g.guiHeight() - panelH - 10);
        int x = drag.x();
        int y = drag.y();

        for (Cap cap : caps) {
            int cx = x + PAD + cap.x;
            int cy = y + PAD + cap.y;
            g.fill(cx, cy, cx + cap.w, cy + KEY, cap.pressed.getAsBoolean() ? BG_PRESSED : BG);
            int tw = mc.font.width(cap.label);
            g.drawString(mc.font, cap.label, cx + (cap.w - tw) / 2, cy + (KEY - mc.font.lineHeight) / 2, TEXT);
        }
    }

    /** Begins a drag if the left button presses inside the panel. */
    public static boolean mouseClicked(double mx, double my, int button) {
        return drag.mouseClicked(mx, my, button);
    }

    private static boolean mouseDown(int button) {
        return GLFW.glfwGetMouseButton(Minecraft.getInstance().getWindow().getWindow(), button) == GLFW.GLFW_PRESS;
    }

    private static String cpsLabel(Keystrokes module, String name, List<Long> clicks, boolean down, boolean wasDown) {
        if (!module.showCps()) {
            return name;
        }
        long now = System.currentTimeMillis();
        if (down && !wasDown) {
            clicks.add(now);
        }
        for (Iterator<Long> it = clicks.iterator(); it.hasNext(); ) {
            if (now - it.next() > 1000) {
                it.remove();
            }
        }
        return name + " " + clicks.size();
    }

    private record Cap(String label, int x, int y, int w, BooleanSupplier pressed) {
    }
}
