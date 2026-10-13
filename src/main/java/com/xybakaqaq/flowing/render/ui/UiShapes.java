package com.xybakaqaq.flowing.render.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.Minecraft;

/** Small shape and color primitives shared by screens and HUD widgets. */
public final class UiShapes {
    private UiShapes() {
    }

    public static void roundedRect(GuiGraphics g, int x, int y, int width, int height, int radius, int argb) {
        roundedRect(g, (float) x, y, width, height, radius, argb);
    }

    public static void roundedRect(GuiGraphics g, float x, float y, float width, float height, float radius, int argb) {
        if (width <= 0 || height <= 0 || (argb >>> 24) == 0) {
            return;
        }
        if (!RoundedUiRenderer.fill(g, x, y, width, height, radius, argb, argb)) {
            rasterRect(g, Math.round(x), Math.round(y), Math.round(width), Math.round(height),
                    Math.round(radius), argb);
        }
    }

    private static void rasterRect(GuiGraphics g, int x, int y, int width, int height, int radius, int argb) {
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
        roundedGradient(g, (float) x, y, width, height, radius, top, bottom);
    }

    public static void roundedGradient(GuiGraphics g, float x, float y, float width, float height, float radius,
                                       int top, int bottom) {
        if (width <= 0 || height <= 0 || ((top | bottom) >>> 24) == 0) {
            return;
        }
        if (!RoundedUiRenderer.fill(g, x, y, width, height, radius, top, bottom)) {
            rasterGradient(g, Math.round(x), Math.round(y), Math.round(width), Math.round(height),
                    Math.round(radius), top, bottom);
        }
    }

    private static void rasterGradient(GuiGraphics g, int x, int y, int width, int height, int radius,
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

    /** Continuous saturation/value shading evaluated per framebuffer pixel at a fixed hue. */
    public static void colorSquare(GuiGraphics g, float x, float y, float width, float height,
                                   float radius, float hue) {
        if (!(width > 0f && height > 0f) || !Float.isFinite(width) || !Float.isFinite(height)
                || !Float.isFinite(hue)) return;
        float normalizedHue = hue - (float) Math.floor(hue);
        if (!RoundedUiRenderer.colorSquare(g, x, y, width, height, radius, normalizedHue)) {
            rasterHsv(g, Math.round(x), Math.round(y), Math.round(width), Math.round(height),
                    Math.round(radius), normalizedHue, false);
        }
    }

    /** A continuous horizontal rainbow with the same rounded, antialiased coverage as other shapes. */
    public static void hueStrip(GuiGraphics g, float x, float y, float width, float height, float radius) {
        if (!(width > 0f && height > 0f) || !Float.isFinite(width) || !Float.isFinite(height)) return;
        if (!RoundedUiRenderer.hueStrip(g, x, y, width, height, radius)) {
            rasterHsv(g, Math.round(x), Math.round(y), Math.round(width), Math.round(height),
                    Math.round(radius), 0f, true);
        }
    }

    private static void rasterHsv(GuiGraphics g, int x, int y, int width, int height,
                                  int radius, float hue, boolean rainbow) {
        if (width <= 0 || height <= 0) return;
        int r = clampRadius(width, height, radius);
        for (int column = 0; column < width; column++) {
            int edge = Math.min(column, width - column - 1);
            int inset = edge < r ? cornerInset(r, edge) : 0;
            float amount = column / (float) Math.max(1, width - 1);
            int color = opaqueHsv(rainbow ? amount : hue, rainbow ? 1f : amount);
            if (rainbow) {
                g.fill(x + column, y + inset, x + column + 1, y + height - inset, color);
            } else {
                g.fillGradient(x + column, y + inset, x + column + 1, y + height - inset,
                        lerp(color, 0xFF000000, inset / (float) height),
                        lerp(color, 0xFF000000, 1f - inset / (float) height));
            }
        }
    }

    private static int opaqueHsv(float hue, float saturation) {
        float sectorPosition = (hue - (float) Math.floor(hue)) * 6f;
        int sector = (int) sectorPosition;
        float fraction = sectorPosition - sector;
        float p = 1f - saturation;
        float q = 1f - fraction * saturation;
        float t = 1f - (1f - fraction) * saturation;
        float red;
        float green;
        float blue;
        switch (sector) {
            case 0 -> { red = 1f; green = t; blue = p; }
            case 1 -> { red = q; green = 1f; blue = p; }
            case 2 -> { red = p; green = 1f; blue = t; }
            case 3 -> { red = p; green = q; blue = 1f; }
            case 4 -> { red = t; green = p; blue = 1f; }
            default -> { red = 1f; green = p; blue = q; }
        }
        return 0xFF000000 | Math.round(red * 255f) << 16 | Math.round(green * 255f) << 8 | Math.round(blue * 255f);
    }

    /** Draws the ring itself, so a translucent border does not cover the panel's center. */
    public static void roundedOutline(GuiGraphics g, int x, int y, int width, int height, int radius, int argb) {
        roundedOutline(g, (float) x, y, width, height, radius, argb);
    }

    public static void roundedOutline(GuiGraphics g, float x, float y, float width, float height,
                                      float radius, int argb) {
        roundedOutline(g, x, y, width, height, radius, 1f, argb);
    }

    public static void roundedOutline(GuiGraphics g, float x, float y, float width, float height,
                                      float radius, float thickness, int argb) {
        roundedOutlineGradient(g, x, y, width, height, radius, thickness, argb, argb);
    }

    /** A fine stroke measured in framebuffer pixels, including the current GUI pose scale. */
    public static float lineThickness(GuiGraphics g) {
        var pose = g.pose();
        double a = pose.m00();
        double b = pose.m01();
        double c = pose.m10();
        double d = pose.m11();
        double xx = a * a + b * b;
        double yy = c * c + d * d;
        double xy = a * c + b * d;
        // The smallest singular scale keeps thin strokes visible after rotation or shear.
        double largestScale = Math.sqrt((xx + yy + Math.hypot(xx - yy, 2.0 * xy)) * 0.5);
        double poseScale = largestScale > 0.0 ? Math.abs(a * d - b * c) / largestScale : 0.0;
        double pixelScale = Minecraft.getInstance().getWindow().getGuiScale() * poseScale;
        return Double.isFinite(pixelScale) && pixelScale > 0.0001 ? (float) (1.25 / pixelScale) : 1f;
    }

    /** Draws a roughly one-physical-pixel border without changing normal HUD outline widths. */
    public static void thinOutline(GuiGraphics g, float x, float y, float width, float height,
                                   float radius, int argb) {
        roundedOutline(g, x, y, width, height, radius, lineThickness(g), argb);
    }

    /** An antialiased capsule whose endpoints are the centers of its round caps. */
    public static void line(GuiGraphics g, float x1, float y1, float x2, float y2,
                            float thickness, int argb) {
        if ((argb >>> 24) == 0 || thickness <= 0f || !Float.isFinite(thickness)
                || !Float.isFinite(x1) || !Float.isFinite(y1)
                || !Float.isFinite(x2) || !Float.isFinite(y2)) {
            return;
        }
        float dx = x2 - x1;
        float dy = y2 - y1;
        float length = (float) Math.hypot(dx, dy);
        if (!Float.isFinite(length)) return;
        var pose = g.pose();
        pose.pushMatrix();
        try {
            pose.translate(x1, y1);
            if (length > 0f) pose.rotate((float) Math.atan2(dy, dx));
            if (!RoundedUiRenderer.capsule(g, length, thickness, argb)) {
                // Keep fractional thickness even when the SDF renderer is unavailable.
                pose.translate(-thickness * 0.5f, -thickness * 0.5f);
                pose.scale(length + thickness, thickness);
                g.fill(0, 0, 1, 1, argb);
            }
        } finally {
            pose.popMatrix();
        }
    }

    public static void roundedOutlineGradient(GuiGraphics g, float x, float y, float width, float height,
                                              float radius, float thickness, int top, int bottom) {
        if (width <= 0 || height <= 0 || thickness <= 0 || ((top | bottom) >>> 24) == 0) {
            return;
        }
        float stroke = Math.min(thickness, Math.min(width, height) * 0.5f);
        if (!RoundedUiRenderer.outline(g, x, y, width, height, radius, stroke, top, bottom)) {
            for (int inset = 0; inset < Math.ceil(stroke); inset++) {
                rasterOutline(g, Math.round(x) + inset, Math.round(y) + inset,
                        Math.round(width) - inset * 2, Math.round(height) - inset * 2,
                        Math.max(0, Math.round(radius) - inset), top);
            }
        }
    }

    public static void roundedShadow(GuiGraphics g, float x, float y, float width, float height,
                                     float radius, float softness, int argb) {
        if (width > 0 && height > 0 && softness > 0 && (argb >>> 24) != 0) {
            RoundedUiRenderer.shadow(g, x, y, width, height, radius, softness, argb);
        }
    }

    private static void rasterOutline(GuiGraphics g, int x, int y, int width, int height, int radius, int argb) {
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
