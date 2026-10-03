package com.xybakaqaq.flowing.utils.render;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.Window;

import net.minecraft.client.Minecraft;

import com.xybakaqaq.flowing.config.ConfigManager;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared drag-and-position state for on-screen HUD widgets. The panel is top-left anchored and
 * draggable while the chat screen is open.
 *
 * <p>The position is kept as a fraction (0..1) of the free travel range (gui size minus panel
 * size), so a widget keeps its relative spot across gui scales and window resizes. Positions are
 * remembered for the rest of the run (not written to disk).
 *
 * <p>Usage: call {@link #update} once per frame from the widget's render, and route chat-screen
 * clicks to {@link #mouseClicked}.
 */
public final class DragState {

    /** Every named drag state, in registration order. Config persistence iterates this. */
    private static final Map<String, DragState> REGISTRY = new LinkedHashMap<>();

    private final String name;
    private double fx = -1;
    private double fy;
    private boolean dragging;
    private double dragOffX;
    private double dragOffY;

    private int x;
    private int y;
    private int lastX;
    private int lastY;
    private int lastW;
    private int lastH;

    /** Creates and self-registers a drag state; pulls any persisted position from the config. */
    public DragState(String name) {
        this.name = name;
        REGISTRY.put(name, this);
        ConfigManager.onComponentRegistered(name, this);
    }

    public String name() {
        return name;
    }

    /** @return all registered drag states (name -> state), for config save/load. */
    public static Map<String, DragState> all() {
        return REGISTRY;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    /** Travel-range fraction (0..1) — the persisted, resolution-independent position. */
    public double fractionX() {
        return fx;
    }

    public double fractionY() {
        return fy;
    }

    /** Restores a persisted position. Applied on the next {@link #update}. */
    public void setFraction(double nx, double ny) {
        fx = clamp(nx);
        fy = clamp(ny);
    }

    /**
     * Per-frame housekeeping: applies the default position on first call, advances an active drag
     * while the chat screen is open, clamps the panel on-screen and records the drawn rect for
     * hit-testing.
     */
    public void update(boolean chatOpen, int panelW, int panelH, int guiW, int guiH, int defX, int defY) {
        int rangeX = Math.max(0, guiW - panelW);
        int rangeY = Math.max(0, guiH - panelH);
        if (fx < 0) {
            fx = defX / (double) Math.max(1, rangeX);
            fy = defY / (double) Math.max(1, rangeY);
        }
        if (!chatOpen) {
            endDrag();
        } else if (dragging) {
            updateDrag(rangeX, rangeY);
        }
        fx = clamp(fx);
        fy = clamp(fy);
        x = (int) Math.round(fx * rangeX);
        y = (int) Math.round(fy * rangeY);
        lastX = x;
        lastY = y;
        lastW = panelW;
        lastH = panelH;
    }

    /** Begins a drag if the left button presses inside the last drawn rect. */
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0 && mx >= lastX && mx < lastX + lastW && my >= lastY && my < lastY + lastH) {
            dragging = true;
            dragOffX = mx - x;
            dragOffY = my - y;
            return true;
        }
        return false;
    }

    private void updateDrag(int rangeX, int rangeY) {
        Minecraft mc = Minecraft.getInstance();
        Window win = mc.getWindow();
        if (GLFW.glfwGetMouseButton(win.getWindow(), GLFW.GLFW_MOUSE_BUTTON_LEFT) != GLFW.GLFW_PRESS) {
            endDrag();
            return;
        }
        double mx = mc.mouseHandler.xpos() * win.getGuiScaledWidth() / win.getScreenWidth();
        double my = mc.mouseHandler.ypos() * win.getGuiScaledHeight() / win.getScreenHeight();
        fx = (mx - dragOffX) / Math.max(1, rangeX);
        fy = (my - dragOffY) / Math.max(1, rangeY);
    }

    /** Stops an active drag and persists the new position. */
    private void endDrag() {
        if (dragging) {
            dragging = false;
            ConfigManager.requestSave();
        }
    }

    private static double clamp(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
