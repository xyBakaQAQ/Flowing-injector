package com.xybakaqaq.flowing.render.hud;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.config.ConfigManager;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.render.ui.GlassPanel;
import com.xybakaqaq.flowing.render.ui.UiShapes;

/** Single-line notices, controlled by HUD's Notifications setting. */
public final class Notification {
    private static final long DURATION = 3_000_000_000L;
    private static final long FADE = 200_000_000L;
    private static final int MAX_CARDS = 4;
    private static final int HEIGHT = 30;
    private static final int MARGIN = 10;
    private static final int PADDING = 10;
    private static final int GAP = 6;
    private static final int STATUS_GAP = 10;
    private static final int INDICATOR_SPACE = 9;
    private static final int MAX_WIDTH = 240;
    private static final List<Notice> notices = new ArrayList<>();
    private static ClientLevel noticeLevel;
    private static boolean ready;

    private Notification() {
    }

    public static synchronized void start() {
        clear();
        ready = true;
    }

    public static synchronized void stop() {
        ready = false;
        clear();
    }

    public static synchronized void moduleChanged(Module module, boolean enabled) {
        if (!ready || ConfigManager.isLoading()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!visible(mc)) {
            clear();
            return;
        }
        if (noticeLevel != mc.level) {
            clear();
            noticeLevel = mc.level;
        }
        long now = System.nanoTime();
        notices.removeIf(notice -> notice.name.equals(module.getName()) || now - notice.created >= DURATION);
        notices.add(new Notice(module.getName(), enabled, now));
        if (notices.size() > MAX_CARDS) {
            notices.removeFirst();
        }
    }

    public static synchronized void clear() {
        notices.clear();
        noticeLevel = null;
    }

    public static synchronized void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (!visible(mc) || noticeLevel != mc.level) {
            clear();
            return;
        }
        long now = System.nanoTime();
        notices.removeIf(notice -> now - notice.created >= DURATION);
        if (notices.isEmpty()) {
            return;
        }
        int availableWidth = g.guiWidth() - MARGIN * 2;
        if (availableWidth < 64) {
            return;
        }
        int bottom = g.guiHeight() - MARGIN;
        Font font = ClientSettings.getInstance().font();
        float blurStrength = ModuleManager.getInstance().getModule(HUD.class).blurStrength();
        for (int i = notices.size() - 1; i >= 0 && bottom - HEIGHT >= MARGIN; i--) {
            Notice notice = notices.get(i);
            long elapsed = now - notice.created;
            float fade = Math.clamp(Math.min((float) elapsed / FADE, (float) (DURATION - elapsed) / FADE), 0f, 1f);
            float opacity = fade * fade * (3f - 2f * fade);
            if (opacity < 0.01f) {
                continue;
            }
            String status = notice.enabled ? "Enabled" : "Disabled";
            int desiredWidth = Math.min(MAX_WIDTH,
                    font.width(notice.name) + font.width(status)
                            + PADDING * 2 + STATUS_GAP + INDICATOR_SPACE);
            int width = Math.min(desiredWidth, availableWidth);
            int left = g.guiWidth() - MARGIN - width;
            int top = bottom - HEIGHT;
            draw(g, font, notice, status, left, top, width, elapsed, opacity, blurStrength);
            bottom = top - GAP;
        }
    }

    private static boolean visible(Minecraft mc) {
        HUD hud = ModuleManager.getInstance().getModule(HUD.class);
        return hud != null && hud.isEnabled() && hud.showsNotifications()
                && !mc.options.hideGui && mc.player != null && mc.level != null;
    }

    private static void draw(GuiGraphics g, Font font, Notice notice, String status, int x, int y,
                             int width, long elapsed, float opacity, float blurStrength) {
        GlassPanel.draw(g, x, y, width, HEIGHT, opacity, blurStrength);
        int accent = notice.enabled ? 0xFFC1D9E9 : 0xFF82909D;
        String shownStatus = trim(font, status, Math.max(0, width - PADDING * 2 - INDICATOR_SPACE));
        int statusX = x + width - PADDING - font.width(shownStatus);
        int textX = x + PADDING + INDICATOR_SPACE;
        int textY = y + (HEIGHT - font.lineHeight) / 2 - 2;
        int dotY = textY + (font.lineHeight - 4) / 2;
        UiShapes.roundedRect(g, x + PADDING, dotY, 4, 4, 2, UiShapes.alpha(accent, opacity));
        g.drawString(font, trim(font, notice.name, Math.max(0, statusX - STATUS_GAP - textX)),
                textX, textY, UiShapes.alpha(0xFFEAF0F6, opacity), false);
        g.drawString(font, shownStatus, statusX, textY, UiShapes.alpha(0xFF9DADBC, opacity), false);

        int barX = x + PADDING;
        int barY = y + HEIGHT - 6;
        int barWidth = width - PADDING * 2;
        float remaining = Math.clamp(1f - (float) elapsed / DURATION, 0f, 1f);
        UiShapes.roundedRect(g, barX, barY, barWidth, 2, 1, UiShapes.alpha(0x1CD5E2EE, opacity));
        float filledWidth = barWidth * remaining;
        if (filledWidth > 0) {
            UiShapes.roundedRect(g, barX, barY, filledWidth, 2, 1, UiShapes.alpha(accent, opacity * 0.8f));
        }
    }

    private static String trim(Font font, String text, int width) {
        if (width <= 0) {
            return "";
        }
        if (font.width(text) <= width) {
            return text;
        }
        String suffix = "...";
        if (font.width(suffix) > width) {
            return font.plainSubstrByWidth(suffix, width);
        }
        return font.plainSubstrByWidth(text, Math.max(0, width - font.width(suffix))) + suffix;
    }

    private record Notice(String name, boolean enabled, long created) {
    }
}
