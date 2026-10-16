package com.xybakaqaq.flowing.render.hud;

import java.util.Comparator;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffectUtil;
import net.neoforged.neoforge.client.extensions.common.IClientMobEffectExtensions;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.misc.Nickname;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.render.ui.Draggable;
import com.xybakaqaq.flowing.render.ui.GlassPanel;

/** The local player's visible effects, using the game's icons, translations and duration format. */
public final class PotionHUD {
    private static final int PADDING = 3;
    private static final int ICON = 18;
    private static final int ICON_GAP = 4;
    private static final int TIME_GAP = 6;
    private static final int FOOTER_GAP = 2;
    private static final int MAX_WIDTH = 216;
    private static final Comparator<MobEffectInstance> EFFECT_ORDER = Comparator
            .comparing(effect -> effect.getEffect().value().getDescriptionId());
    private static final Draggable drag = new Draggable("PotionHUD", 10, 144);

    private PotionHUD() {}

    public static Draggable position() {
        return drag;
    }

    public static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        HUD hud = ModuleManager.getInstance().getModule(HUD.class);
        if (hud == null || !hud.isEnabled() || !hud.showsPotionHud()
                || mc.player == null || mc.level == null || mc.options.hideGui) return;
        if (mc.screen != null && mc.screen.showsActiveEffects()) return;

        Font font = ClientSettings.getInstance().font();
        float tickrate = mc.level.tickRateManager().tickrate();
        List<Entry> entries = mc.player.getActiveEffects().stream()
                .filter(effect -> effect.showIcon() && IClientMobEffectExtensions.of(effect).isVisibleInGui(effect))
                .sorted(EFFECT_ORDER)
                .map(effect -> new Entry(effect, effectName(effect), MobEffectUtil.formatDuration(effect, 1f, tickrate)))
                .toList();
        if (entries.isEmpty() && !(mc.screen instanceof ChatScreen)) return;

        int availableWidth = Math.min(MAX_WIDTH, g.guiWidth() - 16);
        int availableHeight = g.guiHeight() - 16;
        int rowHeight = Math.max(ICON, font.lineHeight);
        if (availableWidth <= PADDING * 2 || availableHeight < PADDING * 2 + font.lineHeight) return;
        int capacity = (availableHeight - PADDING * 2) / rowHeight;
        boolean overflow = entries.size() > capacity;
        int shownRows = overflow ? Math.max(0,
                (availableHeight - PADDING * 2 - font.lineHeight - FOOTER_GAP) / rowHeight) : entries.size();
        int fixedWidth = PADDING * 2 + ICON + ICON_GAP + TIME_GAP;
        if (shownRows > 0 && availableWidth <= fixedWidth) {
            shownRows = 0;
            overflow = true;
        }
        String message = entries.isEmpty() ? "No effects"
                : overflow ? "+" + (entries.size() - shownRows) + " more" : null;
        int timeWidth = 0;
        int nameWidth = 0;
        for (int i = 0; i < shownRows; i++) {
            Entry entry = entries.get(i);
            timeWidth = Math.max(timeWidth, font.width(entry.duration));
            nameWidth = Math.max(nameWidth, font.width(entry.name));
        }
        timeWidth = Math.min(timeWidth, Math.max(0, (availableWidth - fixedWidth) / 2));
        int reservedWidth = fixedWidth + timeWidth;
        int desiredWidth = shownRows > 0 ? reservedWidth + nameWidth : PADDING * 2;
        if (message != null) desiredWidth = Math.max(desiredWidth, font.width(message) + PADDING * 2);
        int width = Math.min(availableWidth, desiredWidth);
        int footerGap = message != null && shownRows > 0 ? FOOTER_GAP : 0;
        int height = PADDING * 2 + shownRows * rowHeight
                + (message == null ? 0 : footerGap + font.lineHeight);
        drag.update(g, width, height);
        int x = drag.x();
        int y = drag.y();
        GlassPanel.draw(g, x, y, width, height, 4, 1f, hud.blurStrength());
        int textX = x + PADDING + ICON + ICON_GAP;
        int textWidth = Math.max(0, width - reservedWidth);
        g.enableScissor(x, y, x + width, y + height);
        try {
            for (int i = 0; i < shownRows; i++) {
                Entry entry = entries.get(i);
                int rowY = y + PADDING + i * rowHeight;
                int iconY = rowY + (rowHeight - ICON) / 2;
                int textY = rowY + (rowHeight - font.lineHeight) / 2;
                var extension = IClientMobEffectExtensions.of(entry.effect);
                if (!extension.renderGuiIcon(entry.effect, mc.gui, g, x + PADDING - 3, iconY - 3, 0, 1f)) {
                    g.blitSprite(RenderPipelines.GUI_TEXTURED, Gui.getMobEffectSprite(entry.effect.getEffect()),
                            x + PADDING, iconY, ICON, ICON);
                }
                g.drawString(font, trim(font, entry.name, textWidth), textX, textY, 0xFFDCE6EE, false);
                int timeColor = !entry.effect.isInfiniteDuration() && entry.effect.endsWithin(200)
                        ? 0xFFE7A0A8 : 0xFF93A4B5;
                FormattedCharSequence duration = trim(font, entry.duration, timeWidth);
                g.drawString(font, duration, x + width - PADDING - font.width(duration), textY, timeColor, false);
            }
            if (message != null) {
                int textY = y + PADDING + shownRows * rowHeight + footerGap;
                g.drawString(font, trim(font, Component.literal(message), width - PADDING * 2),
                        x + PADDING, textY, 0xFF93A4B5, false);
            }
        } finally {
            g.disableScissor();
        }
    }

    private static Component effectName(MobEffectInstance effect) {
        var name = effect.getEffect().value().getDisplayName().copy();
        if (effect.getAmplifier() > 0) {
            long level = (long) effect.getAmplifier() + 1;
            name.append(" ").append(level <= 10
                    ? Component.translatable("enchantment.level." + level)
                    : Component.literal(Long.toString(level)));
        }
        return name;
    }

    private static FormattedCharSequence trim(Font font, Component text, int width) {
        return font.width(text) <= width ? text.getVisualOrderText()
                : Nickname.originalSequence(Language.getInstance().getVisualOrder(
                        font.substrByWidth(text, Math.max(0, width))));
    }

    private record Entry(MobEffectInstance effect, Component name, Component duration) {}
}
