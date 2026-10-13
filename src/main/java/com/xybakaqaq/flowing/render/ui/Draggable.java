package com.xybakaqaq.flowing.render.ui;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.Window;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;

import com.xybakaqaq.flowing.config.ConfigManager;

/**
 * A named HUD position with shared chat-screen dragging. Call {@link #update} before drawing;
 * the HUD renderer owns one {@link #beginFrame}/{@link #endFrame} pair and routes mouse input once.
 * Positions use screen anchors and GUI-pixel offsets, so resizing preserves edge margins or
 * the distance from the center. Clamping a small window never changes the saved position.
 */
public final class Draggable {
    public enum Anchor {
        START, CENTER, END;

        private double origin(int range) {
            return switch (this) {
                case START -> 0.0;
                case CENTER -> range * 0.5;
                case END -> range;
            };
        }

        private static Anchor nearest(double position, int range) {
            if (position < range * 0.25) return START;
            if (position > range * 0.75) return END;
            return CENTER;
        }
    }

    private static final Map<String, Draggable> REGISTRY = new LinkedHashMap<>();
    private static final Map<String, Draggable> POSITIONS = Collections.unmodifiableMap(REGISTRY);
    private static final List<Draggable> visible = new ArrayList<>();
    private static Draggable active;
    private static Screen frameScreen;
    private static ClientLevel frameLevel;
    private static boolean frameOpen;
    private static boolean editable;
    private static int frameWidth;
    private static int frameHeight;
    private static int frameBufferWidth;
    private static int frameBufferHeight;
    private static int frameScreenWidth;
    private static int frameScreenHeight;
    private static int frameGuiScale;
    private static boolean frameFullscreen;

    private Anchor anchorX = Anchor.START;
    private Anchor anchorY;
    private double positionX;
    private double positionY;
    // Old configs only contain fractions; retain them until both layout ranges are available.
    private double fractionX = -1;
    private double fractionY = -1;
    private double offsetX;
    private double offsetY;
    private int x;
    private int y;
    private int width;
    private int height;

    public Draggable(String name, int defaultX, int defaultY) {
        this(name, Anchor.START, Anchor.START, defaultX, defaultY);
    }

    private Draggable(String name, Anchor anchorX, Anchor anchorY, int defaultX, int defaultY) {
        this.anchorX = anchorX;
        this.anchorY = anchorY;
        positionX = defaultX;
        positionY = defaultY;
        REGISTRY.put(name, this);
        ConfigManager.onComponentRegistered(name, this);
    }

    /** Starts at the bottom-left corner with the given horizontal and vertical margins. */
    public static Draggable bottomLeft(String name, int marginX, int marginY) {
        return new Draggable(name, Anchor.START, Anchor.END, marginX, -marginY);
    }

    /** Starts vertically centered against the right edge. */
    public static Draggable rightCenter(String name, int marginX, int offsetY) {
        return new Draggable(name, Anchor.END, Anchor.CENTER, -marginX, offsetY);
    }

    public static Map<String, Draggable> all() {
        return POSITIONS;
    }

    public int x() {
        return x;
    }

    public int y() {
        return y;
    }

    public double fractionX() {
        return fractionX;
    }

    public double fractionY() {
        return fractionY;
    }

    public boolean hasLegacyPosition() {
        return fractionX >= 0.0 && fractionY >= 0.0;
    }

    public Anchor anchorX() {
        return anchorX;
    }

    public Anchor anchorY() {
        return anchorY;
    }

    public double offsetX() {
        return positionX;
    }

    public double offsetY() {
        return positionY;
    }

    public void setPosition(Anchor anchorX, Anchor anchorY, double x, double y) {
        if (anchorX == null || anchorY == null || !Double.isFinite(x) || !Double.isFinite(y)) {
            throw new IllegalArgumentException("Invalid draggable position");
        }
        this.anchorX = anchorX;
        this.anchorY = anchorY;
        positionX = x;
        positionY = y;
        fractionX = fractionY = -1;
    }

    /** Restores the previous config format; conversion happens when the widget is first laid out. */
    public void setFraction(double x, double y) {
        fractionX = clamp(x);
        fractionY = clamp(y);
    }

    /** Registers the rectangle being drawn and updates its position. Hidden elements omit this call. */
    public void update(GuiGraphics graphics, int width, int height) {
        boolean sizeChanged = this.width != Math.max(0, width) || this.height != Math.max(0, height);
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
        int rangeX = Math.max(0, graphics.guiWidth() - this.width);
        int rangeY = Math.max(0, graphics.guiHeight() - this.height);
        if (hasLegacyPosition() && rangeX > 0 && rangeY > 0) {
            moveTo(fractionX * rangeX, fractionY * rangeY, rangeX, rangeY);
            fractionX = fractionY = -1;
            ConfigManager.requestSave();
        }
        if (active == this) {
            if (sizeChanged || !editable || !canEdit() || !viewportMatches() || !leftMouseDown()) {
                finishDrag();
            } else {
                Minecraft mc = Minecraft.getInstance();
                Window window = mc.getWindow();
                double mouseX = mc.mouseHandler.getScaledXPos(window) - offsetX;
                double mouseY = mc.mouseHandler.getScaledYPos(window) - offsetY;
                int movedRangeX = Math.abs(mouseX - x) > 0.5 ? rangeX : 0;
                int movedRangeY = Math.abs(mouseY - y) > 0.5 ? rangeY : 0;
                if (hasLegacyPosition()) {
                    if (movedRangeX > 0) fractionX = clamp(mouseX / rangeX);
                    if (movedRangeY > 0) fractionY = clamp(mouseY / rangeY);
                } else {
                    // A press without movement, or dragging only the other axis, must not
                    // replace a position that was merely clamped into a smaller window.
                    moveTo(mouseX, mouseY, movedRangeX, movedRangeY);
                }
            }
        }
        x = hasLegacyPosition() ? (int) Math.round(fractionX * rangeX)
                : displayPosition(anchorX, positionX, rangeX);
        y = hasLegacyPosition() ? (int) Math.round(fractionY * rangeY)
                : displayPosition(anchorY, positionY, rangeY);
        if (frameOpen && this.width > 0 && this.height > 0) {
            // A component drawn twice is hit-tested at its last, topmost position.
            visible.remove(this);
            visible.add(this);
        }
    }

    public static void beginFrame(GuiGraphics graphics) {
        onTick();
        visible.clear();
        Minecraft mc = Minecraft.getInstance();
        frameScreen = mc.screen;
        frameLevel = mc.level;
        frameWidth = graphics.guiWidth();
        frameHeight = graphics.guiHeight();
        Window window = mc.getWindow();
        frameBufferWidth = window.getWidth();
        frameBufferHeight = window.getHeight();
        frameScreenWidth = window.getScreenWidth();
        frameScreenHeight = window.getScreenHeight();
        frameGuiScale = window.getGuiScale();
        frameFullscreen = window.isFullscreen();
        editable = canEdit();
        frameOpen = true;
    }

    public static void endFrame() {
        frameOpen = false;
        if (active != null && (!editable || !canEdit() || !visible.contains(active))) {
            finishDrag();
        }
    }

    /** Also closes a drag when a world or screen disappears without another HUD render. */
    public static void onTick() {
        Minecraft mc = Minecraft.getInstance();
        if (!canEdit() || mc.screen != frameScreen || mc.level != frameLevel || !viewportMatches()) {
            finishDrag();
            editable = false;
            visible.clear();
        } else if (active != null && !leftMouseDown()) {
            finishDrag();
        }
    }

    /** Only the topmost visible component receives a left-button press. */
    public static boolean mouseClicked(double mouseX, double mouseY, int button) {
        onTick();
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || !editable || !canEdit()
                || !viewportMatches()) {
            return false;
        }
        for (int i = visible.size() - 1; i >= 0; i--) {
            Draggable drag = visible.get(i);
            if (mouseX >= drag.x && mouseX < drag.x + drag.width
                    && mouseY >= drag.y && mouseY < drag.y + drag.height) {
                finishDrag();
                active = drag;
                drag.offsetX = mouseX - drag.x;
                drag.offsetY = mouseY - drag.y;
                return true;
            }
        }
        return false;
    }

    public static boolean mouseReleased(int button) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || active == null) {
            return false;
        }
        finishDrag();
        return true;
    }

    private static boolean canEdit() {
        Minecraft mc = Minecraft.getInstance();
        return mc.screen instanceof ChatScreen && mc.player != null && mc.level != null && !mc.options.hideGui;
    }

    private static boolean leftMouseDown() {
        return GLFW.glfwGetMouseButton(Minecraft.getInstance().getWindow().getWindow(),
                GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
    }

    private static boolean viewportMatches() {
        Window window = Minecraft.getInstance().getWindow();
        return frameWidth == window.getGuiScaledWidth() && frameHeight == window.getGuiScaledHeight()
                && frameBufferWidth == window.getWidth() && frameBufferHeight == window.getHeight()
                && frameScreenWidth == window.getScreenWidth() && frameScreenHeight == window.getScreenHeight()
                && frameGuiScale == window.getGuiScale() && frameFullscreen == window.isFullscreen();
    }

    private void moveTo(double x, double y, int rangeX, int rangeY) {
        // If the panel does not fit, keep that axis's stored position for a larger viewport.
        if (rangeX > 0) {
            double position = Math.clamp(x, 0.0, (double) rangeX);
            anchorX = Anchor.nearest(position, rangeX);
            positionX = position - anchorX.origin(rangeX);
        }
        if (rangeY > 0) {
            double position = Math.clamp(y, 0.0, (double) rangeY);
            anchorY = Anchor.nearest(position, rangeY);
            positionY = position - anchorY.origin(rangeY);
        }
    }

    private static int displayPosition(Anchor anchor, double offset, int range) {
        return (int) Math.round(Math.clamp(anchor.origin(range) + offset, 0.0, (double) range));
    }

    private static void finishDrag() {
        if (active != null) {
            active = null;
            ConfigManager.requestSave();
        }
    }

    private static double clamp(double value) {
        return Double.isFinite(value) ? Math.clamp(value, 0.0, 1.0) : 0.0;
    }
}
