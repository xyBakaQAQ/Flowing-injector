package com.xybakaqaq.flowing.render.gui.chat;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;

import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.utils.DragState;

/**
 * The replacement for the vanilla chat message list (the {@code Chat} module): the wrapped lines
 * are read from the vanilla {@link ChatComponent} (via reflection), drawn newest-at-bottom with
 * the vanilla time-based fade while unfocused, and a translucent backdrop per row. Draggable while
 * the chat screen is open, like the other HUD widgets.
 */
public final class ChatWidget {

    private static final int ROW_H = 10;
    private static final int PAD = 4;
    private static final int MAX_PANEL_W = 320;
    private static final int MAX_ROWS = 12;
    private static final int FADE_TICKS = 200;

    private static final DragState drag = new DragState("Chat");
    private static Field trimmedMessagesField;
    private static Field chatScrollbarPosField;

    private ChatWidget() {
    }

    public static void render(GuiGraphics g, boolean chatOpen) {
        Module module = ModuleManager.getInstance().getModule("Chat");
        if (module == null || !module.isEnabled()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }
        ChatComponent chat = mc.gui.getChat();
        List<GuiMessage.Line> lines = trimmedMessages(chat);
        if (lines.isEmpty()) {
            return;
        }
        int scroll = chatScrollbarPos(chat);
        int now = mc.gui.getGuiTicks();

        // collect rows newest-first (index 0 is the newest line), stopping at the row cap or,
        // while unfocused, at the first fully faded line
        List<GuiMessage.Line> rows = new ArrayList<>();
        List<Float> alphas = new ArrayList<>();
        for (int i = scroll; i < lines.size() && rows.size() < MAX_ROWS; i++) {
            GuiMessage.Line line = lines.get(i);
            float alpha = chatOpen ? 1f : fade(now - line.addedTime());
            if (!chatOpen && alpha <= 0.01f) {
                break;
            }
            rows.add(line);
            alphas.add(alpha);
        }
        if (rows.isEmpty()) {
            return;
        }

        int maxW = 0;
        for (GuiMessage.Line row : rows) {
            maxW = Math.max(maxW, mc.font.width(row.content()));
        }
        int panelW = Math.min(MAX_PANEL_W, maxW) + PAD * 2;
        int panelH = rows.size() * ROW_H;

        drag.update(chatOpen, panelW, panelH, g.guiWidth(), g.guiHeight(), 0, g.guiHeight() - panelH - 40);
        int panelX = drag.x();
        int panelY = drag.y();

        for (int i = 0; i < rows.size(); i++) {
            // rows are newest-first; the newest line sits at the bottom of the panel
            int rowY = panelY + (rows.size() - 1 - i) * ROW_H;
            float alpha = alphas.get(i);
            g.fill(panelX, rowY, panelX + panelW, rowY + ROW_H, Math.round(alpha * 0xB0) << 24);
            g.drawString(mc.font, rows.get(i).content(), panelX + PAD, rowY + 1,
                    Math.round(alpha * 255) << 24 | 0xFFFFFF);
        }
    }

    /** Begins a drag if the left button presses inside the panel (uses the last drawn rect). */
    public static boolean mouseClicked(double mx, double my, int button) {
        return drag.mouseClicked(mx, my, button);
    }

    /** Vanilla's time-based fade: fully visible for 10 s, then a quadratic ease-out. */
    private static float fade(int tickDelta) {
        double t = 1.0 - tickDelta / (double) FADE_TICKS;
        t *= 10.0;
        t = Math.max(0.0, Math.min(1.0, t));
        return (float) (t * t);
    }

    @SuppressWarnings("unchecked")
    private static List<GuiMessage.Line> trimmedMessages(ChatComponent chat) {
        try {
            return (List<GuiMessage.Line>) trimmedMessagesField().get(chat);
        } catch (ReflectiveOperationException e) {
            return List.of();
        }
    }

    private static int chatScrollbarPos(ChatComponent chat) {
        try {
            return chatScrollbarPosField().getInt(chat);
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    private static Field trimmedMessagesField() {
        if (trimmedMessagesField == null) {
            trimmedMessagesField = field("trimmedMessages");
        }
        return trimmedMessagesField;
    }

    private static Field chatScrollbarPosField() {
        if (chatScrollbarPosField == null) {
            chatScrollbarPosField = field("chatScrollbarPos");
        }
        return chatScrollbarPosField;
    }

    private static Field field(String name) {
        try {
            Field field = ChatComponent.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("ChatComponent." + name + " not accessible", e);
        }
    }
}
