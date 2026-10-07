package com.xybakaqaq.flowing.render.ui;

import net.minecraft.client.gui.GuiGraphics;

/** Small shape and color primitives shared by screens and HUD widgets. */
public final class UiShapes {
    private UiShapes() {
    }

    public static void roundedRect(GuiGraphics g, int x, int y, int width, int height, int radius, int argb) {
        if (width <= 0 || height <= 0 || (argb >>> 24) == 0) {
            return;
        }
        int r = clampRadius(width, height, radius);
        if (r == 0) {
            g.fill(x, y, x + width, y + height, argb);
            return;
        }
        if (height > r * 2) {
            g.fill(x, y + r, x + width, y + height - r, argb);
        }
        int start = 0;
        while (start < r) {
            int inset = cornerInset(r, start);
            int end = start + 1;
            while (end < r && cornerInset(r, end) == inset) {
                end++;
            }
            g.fill(x + inset, y + start, x + width - inset, y + end, argb);
            g.fill(x + inset, y + height - end, x + width - inset, y + height - start, argb);
            start = end;
        }
    }

    public static void roundedGradient(GuiGraphics g, int x, int y, int width, int height, int radius,
                                       int top, int bottom) {
        if (width <= 0 || height <= 0) {
            return;
        }
        int r = clampRadius(width, height, radius);
        if (height > 2 * r) {
            g.fillGradient(x, y + r, x + width, y + height - r,
                    lerp(top, bottom, (float) r / height), lerp(top, bottom, (float) (height - r) / height));
        }
        for (int row = 0; row < r; row++) {
            int inset = cornerInset(r, row);
            g.fill(x + inset, y + row, x + width - inset, y + row + 1,
                    lerp(top, bottom, (row + 0.5f) / height));
            g.fill(x + inset, y + height - row - 1, x + width - inset, y + height - row,
                    lerp(top, bottom, (height - row - 0.5f) / height));
        }
    }

    /** Draws the ring itself, so a translucent border does not cover the panel's center. */
    public static void roundedOutline(GuiGraphics g, int x, int y, int width, int height, int radius, int argb) {
        if (width <= 0 || height <= 0 || (argb >>> 24) == 0) {
            return;
        }
        int r = clampRadius(width, height, radius);
        if (r == 0 || width <= 2 || height <= 2) {
            g.renderOutline(x, y, width, height, argb);
            return;
        }
        int topInset = cornerInset(r, 0);
        g.fill(x + topInset, y, x + width - topInset, y + 1, argb);
        g.fill(x + topInset, y + height - 1, x + width - topInset, y + height, argb);
        for (int row = 1; row < r; row++) {
            int outer = cornerInset(r, row);
            int thickness = Math.max(1, 1 + cornerInset(r - 1, row - 1) - outer);
            g.fill(x + outer, y + row, x + outer + thickness, y + row + 1, argb);
            g.fill(x + width - outer - thickness, y + row, x + width - outer, y + row + 1, argb);
            g.fill(x + outer, y + height - row - 1, x + outer + thickness, y + height - row, argb);
            g.fill(x + width - outer - thickness, y + height - row - 1, x + width - outer, y + height - row, argb);
        }
        if (height > r * 2) {
            g.fill(x, y + r, x + 1, y + height - r, argb);
            g.fill(x + width - 1, y + r, x + width, y + height - r, argb);
        }
    }

    /** Multiplies the existing alpha, preserving translucent color semantics. */
    public static int alpha(int argb, float opacity) {
        int a = Math.round((argb >>> 24) * clamp(opacity));
        return (a << 24) | (argb & 0xFFFFFF);
    }

    public static int lerp(int from, int to, float amount) {
        float t = clamp(amount);
        int a = channel(from, to, 24, t);
        int r = channel(from, to, 16, t);
        int g = channel(from, to, 8, t);
        int b = channel(from, to, 0, t);
        return a << 24 | r << 16 | g << 8 | b;
    }

    static int clampRadius(int width, int height, int radius) {
        return Math.max(0, Math.min(radius, Math.min(width, height) / 2));
    }

    static int cornerInset(int radius, int row) {
        double offset = radius - row - 0.5;
        return Math.max(0, (int) Math.ceil(radius - Math.sqrt(radius * radius - offset * offset) - 0.5));
    }

    private static int channel(int from, int to, int shift, float amount) {
        int start = from >>> shift & 0xFF;
        return Math.round(start + ((to >>> shift & 0xFF) - start) * amount);
    }

    private static float clamp(float value) {
        return Math.max(0.0f, Math.min(1.0f, value));
    }
}
