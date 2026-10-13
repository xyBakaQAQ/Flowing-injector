package com.xybakaqaq.flowing.render.hud;

import java.util.ArrayList;
import java.util.List;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.render.ui.Draggable;
import com.xybakaqaq.flowing.render.ui.GlassPanel;
import com.xybakaqaq.flowing.render.ui.UiShapes;

/** Active keybinds, with the full binding list available while arranging the HUD in chat. */
public final class KeyList {
    private static final int PADDING = 8;
    private static final int GAP = 8;
    private static final int INDICATOR_SPACE = 9;
    private static final String EMPTY = "No keybinds";
    private static final Draggable drag = new Draggable("KeyList", 10, 66);

    private KeyList() {
    }

    /** The shared position exposes anchor/offset and legacy fraction getters and setters. */
    public static Draggable position() {
        return drag;
    }

    public static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        HUD hud = ModuleManager.getInstance().getModule(HUD.class);
        if (hud == null || !hud.isEnabled() || !hud.showsKeyList()
                || mc.options.hideGui || mc.player == null || mc.level == null) {
            return;
        }
        boolean preview = mc.screen instanceof ChatScreen;
        Font font = ClientSettings.getInstance().font();
        List<Entry> entries = new ArrayList<>();
        int nameWidth = 0;
        int keyWidth = 18;
        for (Module module : ModuleManager.getInstance().getModules()) {
            if (module.getKey() == GLFW.GLFW_KEY_UNKNOWN || !module.supportsHoldBinding()
                    || (!preview && !module.isEnabled())) {
                continue;
            }
            String key = InputConstants.Type.KEYSYM.getOrCreate(module.getKey()).getDisplayName().getString();
            String mode = module.getBindMode() == Module.BindMode.HOLD ? "Hold" : "Toggle";
            entries.add(new Entry(module.getName(), key, mode, module.isEnabled()));
            nameWidth = Math.max(nameWidth, font.width(module.getName()));
            keyWidth = Math.max(keyWidth, font.width(key) + 10);
        }
        if (entries.isEmpty() && !preview) {
            return;
        }

        int availableWidth = g.guiWidth() - 16;
        int availableHeight = g.guiHeight() - 16;
        int rowHeight = font.lineHeight + 7;
        int headerHeight = font.lineHeight + 13;
        if (availableWidth < 120 || availableHeight < headerHeight + rowHeight + PADDING) {
            return;
        }
        int modeWidth = Math.max(font.width("Hold"), font.width("Toggle"));
        int statusWidth = Math.max(font.width("On"), font.width("Off"));
        int fixedWidth = PADDING * 2 + INDICATOR_SPACE + GAP * 3 + modeWidth + statusWidth;
        int availableKeyWidth = availableWidth - fixedWidth - font.width("...");
        if (availableKeyWidth < 18) return;
        keyWidth = Math.min(keyWidth, Math.min(availableKeyWidth, Math.max(18, availableWidth / 3)));
        int reservedWidth = PADDING * 2 + INDICATOR_SPACE + GAP * 3 + keyWidth + modeWidth + statusWidth;
        int width = Math.min(availableWidth, Math.max(140, reservedWidth + nameWidth));
        int rowCapacity = Math.max(1, (availableHeight - headerHeight - PADDING) / rowHeight);
        boolean overflow = entries.size() > rowCapacity;
        int shownRows = overflow ? Math.max(0, rowCapacity - 1) : entries.size();
        int bodyRows = Math.max(1, shownRows + (overflow ? 1 : 0));
        int height = headerHeight + bodyRows * rowHeight + PADDING;
        drag.update(g, width, height);

        int x = drag.x();
        int y = drag.y();
        GlassPanel.draw(g, x, y, width, height, 1f, hud.blurStrength());
        g.drawString(font, "KeyList", x + PADDING, y + 7, 0xFFEAF0F6, false);
        String count = Integer.toString(entries.size());
        g.drawString(font, count, x + width - PADDING - font.width(count), y + 7, 0xFF91A3B4, false);
        g.fill(x + PADDING, y + headerHeight - 3, x + width - PADDING, y + headerHeight - 2, 0x1CD5E2EE);

        int statusX = x + width - PADDING - statusWidth;
        int modeX = statusX - GAP - modeWidth;
        int keyX = modeX - GAP - keyWidth;
        int textX = x + PADDING + INDICATOR_SPACE;
        int textWidth = Math.max(0, keyX - GAP - textX);
        for (int i = 0; i < shownRows; i++) {
            Entry entry = entries.get(i);
            int rowY = y + headerHeight + i * rowHeight;
            int textY = rowY + (rowHeight - font.lineHeight) / 2;
            int accent = entry.enabled ? 0xFFC1D9E9 : 0xFF6E7C89;
            UiShapes.roundedRect(g, x + PADDING, textY + (font.lineHeight - 4) / 2, 4, 4, 2, accent);
            g.drawString(font, trim(font, entry.name, textWidth), textX, textY,
                    entry.enabled ? 0xFFEAF0F6 : 0xFF8B9AAA, false);
            UiShapes.roundedRect(g, keyX, rowY + 1, keyWidth, rowHeight - 2, 3,
                    entry.enabled ? 0x1CD5E2EE : 0x0FD5E2EE);
            String key = trim(font, entry.key, keyWidth - 8);
            g.drawString(font, key, keyX + (keyWidth - font.width(key)) / 2, textY, accent, false);
            g.drawString(font, entry.mode, modeX, textY, 0xFF91A3B4, false);
            String status = entry.enabled ? "On" : "Off";
            g.drawString(font, status, statusX + statusWidth - font.width(status), textY, accent, false);
        }
        if (entries.isEmpty() || overflow) {
            String message = entries.isEmpty() ? EMPTY : "+" + (entries.size() - shownRows) + " more";
            int textY = y + headerHeight + shownRows * rowHeight + (rowHeight - font.lineHeight) / 2;
            g.drawString(font, trim(font, message, width - PADDING * 2), x + PADDING, textY, 0xFF91A3B4, false);
        }
    }

    private static String trim(Font font, String text, int width) {
        if (width <= 0) return "";
        if (font.width(text) <= width) return text;
        String suffix = "...";
        if (font.width(suffix) > width) return font.plainSubstrByWidth(suffix, width);
        return font.plainSubstrByWidth(text, width - font.width(suffix)) + suffix;
    }

    private record Entry(String name, String key, String mode, boolean enabled) {
    }
}
