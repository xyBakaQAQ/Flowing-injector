package com.xybakaqaq.flowing.render.hud;

import java.util.Comparator;
import java.util.List;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.PlayerScoreEntry;
import net.minecraft.world.scores.PlayerTeam;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.misc.Nickname;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.render.ui.Draggable;
import com.xybakaqaq.flowing.render.ui.GlassPanel;

/** Draggable sidebar retaining server teams, styled names and per-entry number formats. */
public final class Scoreboard {
    private static final int PADDING = 5;
    private static final int HEADER_GAP = 3;
    private static final int SCORE_GAP = 6;
    private static final Comparator<PlayerScoreEntry> SCORE_ORDER = Comparator
            .comparingInt(PlayerScoreEntry::value).reversed()
            .thenComparing(PlayerScoreEntry::owner, String.CASE_INSENSITIVE_ORDER);
    private static final Draggable drag = Draggable.rightCenter("Scoreboard", 6, 0);

    private Scoreboard() {}

    public static Draggable position() {
        return drag;
    }

    public static boolean isActive() {
        Minecraft mc = Minecraft.getInstance();
        HUD hud = ModuleManager.getInstance().getModule(HUD.class);
        return hud != null && hud.isEnabled() && hud.showsScoreboard()
                && mc.player != null && mc.level != null;
    }

    public static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (!isActive() || mc.options.hideGui) return;
        ClientSettings appearance = ClientSettings.getInstance();
        Font font = appearance.font();
        var scoreboard = mc.level.getScoreboard();
        Objective objective = null;
        PlayerTeam team = scoreboard.getPlayersTeam(mc.player.getScoreboardName());
        if (team != null) {
            DisplaySlot slot = DisplaySlot.teamColorToSlot(team.getColor());
            if (slot != null) objective = scoreboard.getDisplayObjective(slot);
        }
        if (objective == null) objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
        Component title;
        List<Entry> entries;
        boolean hideScores = appearance.hidesScoreNumbers();
        if (objective != null) {
            title = objective.getDisplayName();
            NumberFormat format = objective.numberFormatOrDefault(StyledFormat.SIDEBAR_DEFAULT);
            entries = scoreboard.listPlayerScores(objective).stream()
                    .filter(entry -> !entry.isHidden())
                    .sorted(SCORE_ORDER).limit(15)
                    .map(entry -> new Entry(PlayerTeam.formatNameForTeam(
                            scoreboard.getPlayersTeam(entry.owner()), entry.ownerName()),
                            hideScores ? Component.empty() : entry.formatValue(format)))
                    .toList();
        } else if (mc.screen instanceof ChatScreen) {
            title = Component.literal("Scoreboard");
            entries = List.of(new Entry(Component.literal("No objective").withStyle(ChatFormatting.GRAY),
                    Component.empty()));
        } else {
            return;
        }

        int availableWidth = g.guiWidth() - 12;
        int availableHeight = g.guiHeight() - 12;
        int headerHeight = PADDING * 2 + font.lineHeight;
        if (availableWidth <= PADDING * 2 || availableHeight < headerHeight) return;
        int rowHeight = font.lineHeight + 1;
        int rowCount = Math.min(entries.size(), Math.max(0, (availableHeight - headerHeight - HEADER_GAP) / rowHeight));
        int contentWidth = font.width(title);
        for (int i = 0; i < rowCount; i++) {
            Entry entry = entries.get(i);
            int scoreWidth = font.width(entry.score);
            contentWidth = Math.max(contentWidth, font.width(entry.name) + (scoreWidth > 0 ? SCORE_GAP + scoreWidth : 0));
        }
        int width = Math.min(availableWidth, Math.max(80, contentWidth + PADDING * 2));
        int height = headerHeight + (rowCount > 0 ? HEADER_GAP + rowCount * rowHeight : 0);
        contentWidth = width - PADDING * 2;
        drag.update(g, width, height);
        int x = drag.x();
        int y = drag.y();
        GlassPanel.draw(g, x, y, width, height, 4, appearance.scoreboardOpacity(), appearance.blurStrength());
        FormattedCharSequence heading = trim(font, title, contentWidth);
        g.drawString(font, heading, x + (width - font.width(heading)) / 2, y + PADDING, 0xFFFFFFFF, false);
        for (int i = 0; i < rowCount; i++) {
            Entry entry = entries.get(i);
            int scoreWidth = Math.min(font.width(entry.score), contentWidth / 3);
            int nameWidth = contentWidth - (scoreWidth > 0 ? SCORE_GAP + scoreWidth : 0);
            int rowY = y + PADDING + font.lineHeight + HEADER_GAP + i * rowHeight;
            g.drawString(font, trim(font, entry.name, nameWidth), x + PADDING, rowY, 0xFFFFFFFF, false);
            if (scoreWidth > 0) {
                FormattedCharSequence score = trim(font, entry.score, scoreWidth);
                g.drawString(font, score, x + width - PADDING - font.width(score), rowY, 0xFFFFFFFF, false);
            }
        }
    }

    private static FormattedCharSequence trim(Font font, Component text, int width) {
        return font.width(text) <= width ? text.getVisualOrderText()
                : Nickname.originalSequence(Language.getInstance().getVisualOrder(
                        font.substrByWidth(text, Math.max(0, width))));
    }

    private record Entry(Component name, Component score) {}
}
