package com.xybakaqaq.flowing.render.hud;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.ChatVisiblity;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.misc.Nickname;
import com.xybakaqaq.flowing.render.ui.Draggable;

/**
 * The replacement for the vanilla chat message list (the {@code Chat} module): the wrapped lines
 * are read from the vanilla {@link ChatComponent} (via reflection), drawn newest-at-bottom with
 * the vanilla time-based fade while unfocused, and a translucent backdrop per row. Draggable while
 * the chat screen is open, like the other HUD widgets.
 */
public final class Chat {

    private static final int ROW_H = 10;
    private static final int PAD = 4;
    private static final int MAX_PANEL_W = 320;
    private static final int MAX_ROWS = 12;
    private static final int FADE_TICKS = 200;

    private static final Draggable drag = Draggable.bottomLeft("Chat", 0, 40);
    private static Field trimmedMessagesField;
    private static Field chatScrollbarPosField;
    private static ChatComponent layoutChat;
    private static Font layoutFont;
    private static int layoutWidth;
    private static double layoutScale;
    private static ChatComponent renderedChat;
    private static int panelWidth;
    private static float renderedHeight;
    private static int rowHeight = ROW_H;
    private static float renderedScale = 1.0f;

    private Chat() {
    }

    public static Draggable position() {
        return drag;
    }

    /** Leave actual text actions to ChatScreen, using the same patched hit-test coordinates. */
    public static boolean hasTextAction(double mouseX, double mouseY) {
        if (!enabled() || renderedChat == null) return false;
        Style style = renderedChat.getClickedComponentStyleAt(mouseX, mouseY);
        return style != null && (Screen.hasShiftDown()
                ? style.getInsertion() != null : style.getClickEvent() != null);
    }

    /** Keep native history, styles and scrolling, while measuring the font drawn by this widget. */
    public static void installHooks() {
        System.getProperties().put("flowing.callback.chat.font", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return enabled() ? ClientSettings.getInstance().font() : arguments[1];
        });
        System.getProperties().put("flowing.callback.chat.width", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return enabled() ? wrappingWidth((ChatComponent) arguments[0]) : arguments[1];
        });
        System.getProperties().put("flowing.callback.chat.lines", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            if (!enabled()) return arguments[1];
            List<FormattedCharSequence> lines = new ArrayList<>();
            for (Object line : (List<?>) arguments[1]) {
                // splitLines has already protected names; retain its styles without replacing twice.
                lines.add(Nickname.originalSequence((FormattedCharSequence) line));
            }
            return lines;
        });
        System.getProperties().put("flowing.callback.chat.x", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            ChatComponent chat = (ChatComponent) arguments[0];
            double mouseX = (Double) arguments[1];
            if (!enabled() || renderedChat != chat) return mouseX;
            if (mouseX < drag.x() || mouseX >= drag.x() + panelWidth) return -1.0E6;
            return mouseX - drag.x() - PAD * renderedScale + 4.0 * chat.getScale();
        });
        System.getProperties().put("flowing.callback.chat.y", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            ChatComponent chat = (ChatComponent) arguments[0];
            double mouseY = (Double) arguments[1];
            if (!enabled() || renderedChat != chat) return mouseY;
            if (mouseY < drag.y() || mouseY >= drag.y() + renderedHeight) return 1.0E6;
            double line = (drag.y() + renderedHeight - mouseY) / (renderedScale * rowHeight);
            int nativeLineHeight = (int) (9.0 * (Minecraft.getInstance().options.chatLineSpacing().get() + 1.0));
            return Minecraft.getInstance().getWindow().getGuiScaledHeight() - 40.0
                    - line * chat.getScale() * nativeLineHeight;
        });
    }

    private static boolean enabled() {
        Module module = ModuleManager.getInstance().getModule("Chat");
        return module != null && module.isEnabled();
    }

    private static int wrappingWidth(ChatComponent chat) {
        int viewport = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        return Math.max(1, Math.min(Math.min(MAX_PANEL_W, chat.getWidth()),
                viewport - (int) Math.ceil(PAD * 2 * chat.getScale())));
    }

    /** Disabling the module must also restore the existing message history's vanilla wrapping. */
    public static void restoreVanillaLayout() {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(Chat::restoreVanillaLayout);
            return;
        }
        renderedChat = layoutChat = null;
        layoutFont = null;
        if (mc.gui != null) mc.gui.getChat().rescaleChat();
    }

    private static void refreshLayout(ChatComponent chat, Font font) {
        int width = wrappingWidth(chat);
        double scale = chat.getScale();
        if (chat == layoutChat && font == layoutFont && width == layoutWidth && scale == layoutScale) return;
        int scroll = chatScrollbarPos(chat);
        layoutChat = chat;
        layoutFont = font;
        layoutWidth = width;
        layoutScale = scale;
        chat.rescaleChat();
        if (scroll > 0) chat.scrollChat(scroll);
    }

    public static void render(GuiGraphics g) {
        renderedChat = null;
        Module module = ModuleManager.getInstance().getModule("Chat");
        if (module == null || !module.isEnabled()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui
                || mc.options.chatVisibility().get() == ChatVisiblity.HIDDEN) {
            return;
        }
        boolean chatOpen = mc.screen instanceof ChatScreen;
        ChatComponent chat = mc.gui.getChat();
        ClientSettings settings = ClientSettings.getInstance();
        Font font = settings.font();
        refreshLayout(chat, font);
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
            maxW = Math.max(maxW, font.width(row.content()));
        }
        renderedScale = (float) chat.getScale();
        rowHeight = ROW_H + (int) Math.round(9.0 * mc.options.chatLineSpacing().get());
        int logicalWidth = Math.min((int) Math.floor(layoutWidth / chat.getScale()), maxW) + PAD * 2;
        int logicalHeight = rows.size() * rowHeight;
        int panelW = (int) Math.ceil(logicalWidth * renderedScale);
        int panelH = (int) Math.ceil(logicalHeight * renderedScale);

        drag.update(g, panelW, panelH);
        int panelX = drag.x();
        int panelY = drag.y();
        panelWidth = panelW;
        renderedHeight = logicalHeight * renderedScale;
        renderedChat = chat;

        g.enableScissor(panelX, panelY, panelX + panelW, panelY + panelH);
        g.pose().pushMatrix();
        g.pose().translate(panelX, panelY);
        g.pose().scale(renderedScale, renderedScale);
        try {
            for (int i = 0; i < rows.size(); i++) {
                // rows are newest-first; the newest line sits at the bottom of the panel
                int rowY = (rows.size() - 1 - i) * rowHeight;
                float alpha = alphas.get(i);
                if (settings.background()) {
                    g.fill(0, rowY, logicalWidth, rowY + rowHeight, Math.round(alpha * 0xB0) << 24);
                }
                g.drawString(font, rows.get(i).content(), PAD, rowY + 1,
                        Math.round(alpha * 255) << 24 | 0xFFFFFF);
            }
        } finally {
            g.pose().popMatrix();
            g.disableScissor();
        }
    }

    /** Vanilla's time-based fade: fully visible for 10 s, then a quadratic ease-out. */
    private static float fade(int tickDelta) {
        double t = 1.0 - tickDelta / (double) FADE_TICKS;
        t *= 10.0;
        t = Math.clamp(t, 0.0, 1.0);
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
