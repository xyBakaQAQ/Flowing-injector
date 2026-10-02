package com.xybakaqaq.flowing.render.gui.notifications;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import com.xybakaqaq.flowing.config.ConfigManager;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.HUD;

/** Bottom-right module toggle cards, controlled by HUD's Notifications setting. */
public final class NotificationOverlay {
    private static final long DURATION = 3_000_000_000L;
    private static final long FADE = 200_000_000L;
    private static final int MAX_CARDS = 4;
    private static final int HEIGHT = 36;
    private static final int MARGIN = 8;
    private static final int GAP = 6;
    private static final List<Notice> notices = new ArrayList<>();
    private static boolean ready;

    private NotificationOverlay() {}

    public static synchronized void start() {
        ready = true;
    }

    public static synchronized void moduleChanged(Module module, boolean enabled) {
        if (!ready || ConfigManager.isLoading()) return;
        HUD hud = (HUD) ModuleManager.getInstance().getModule(HUD.class);
        Minecraft mc = Minecraft.getInstance();
        if (hud == null || !hud.isEnabled() || !hud.showsNotifications() || mc.player == null) return;
        long now = System.nanoTime();
        notices.removeIf(notice -> notice.name.equals(module.getName()) || now - notice.created >= DURATION);
        notices.add(new Notice(module.getName(), enabled, now));
        if (notices.size() > MAX_CARDS) notices.remove(0);
    }

    public static synchronized void clear() {
        notices.clear();
    }

    public static synchronized void render(GuiGraphics graphics) {
        if (notices.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        long now = System.nanoTime();
        notices.removeIf(notice -> now - notice.created >= DURATION);
        int bottom = graphics.guiHeight() - MARGIN;
        for (int i = notices.size() - 1; i >= 0 && bottom - HEIGHT >= MARGIN; i--) {
            Notice notice = notices.get(i);
            long elapsed = now - notice.created;
            float alpha = Mth.clamp(Math.min((float) elapsed / FADE, (float) (DURATION - elapsed) / FADE), 0, 1);
            if (alpha < 0.03f) continue;
            int width = Math.min(graphics.guiWidth() - MARGIN * 2, Math.max(150, mc.font.width(notice.name) + 24));
            if (width <= 0) return;
            int slide = Math.round((1 - alpha) * 16);
            int left = graphics.guiWidth() - MARGIN - width + slide;
            int top = bottom - HEIGHT;
            int accent = notice.enabled ? 0xFF58D68D : 0xFFEB6464;
            graphics.fill(left, top, left + width, bottom, fade(0xE81A1A22, alpha));
            graphics.fill(left, top, left + 2, bottom, fade(accent, alpha));
            graphics.drawString(mc.font, mc.font.plainSubstrByWidth(notice.name, width - 20),
                    left + 10, top + 6, fade(0xFFFFFFFF, alpha), false);
            graphics.drawString(mc.font, notice.enabled ? "Enabled" : "Disabled",
                    left + 10, top + 18, fade(accent, alpha), false);
            float remaining = Mth.clamp(1f - (float) elapsed / DURATION, 0, 1);
            graphics.fill(left, bottom - 2, left + width, bottom, fade(0xFF35353F, alpha));
            graphics.fill(left, bottom - 2, left + Math.round(width * remaining), bottom, fade(accent, alpha));
            bottom = top - GAP;
        }
    }

    private static int fade(int color, float alpha) {
        return (Math.round((color >>> 24) * alpha) << 24) | (color & 0xFFFFFF);
    }

    private record Notice(String name, boolean enabled, long created) {}
}
