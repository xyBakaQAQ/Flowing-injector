package com.xybakaqaq.flowing.render.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import org.lwjgl.glfw.GLFW;

import com.xybakaqaq.flowing.config.ConfigManager;
import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.render.ui.UiShapes;
import com.xybakaqaq.flowing.modules.impl.misc.Nickname;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

/** Named configuration snapshots presented inside the ClickGUI. */
final class ConfigPage {
    private int textColor, subtextColor, mutedColor, accentColor, borderColor;
    private int cardColor, hoverColor, selectedColor, sidebarColor;
    private static final int ERROR = 0xFFE4939A;
    private static final int ROW_HEIGHT = 20;
    private static final int FIELD_HEIGHT = 18;
    private static final int BUTTON_HEIGHT = 18;
    private static final int GAP = 4;

    private Font font;
    private EditBox name;
    private final List<ActionButton> buttons = new ArrayList<>();
    private List<String> profiles = List.of();
    private String selected;
    private String loadedProfile;
    private String defaultProfile;
    private String feedback = "";
    private boolean feedbackError;
    private float scroll;
    private int x, y, width, height;
    private int padding, headingY, footerY;
    private int fieldX, fieldY, fieldWidth;
    private int listX, listY, listWidth, listHeight;
    private boolean minimal;

    ConfigPage(Font font) {
        this.font = font;
        refreshTheme();
        name = createNameField(font);
    }

    private EditBox createNameField(Font font) {
        EditBox name = new EditBox(font, 0, 0, 120, 14, Component.literal("Profile name"));
        name.setMaxLength(64);
        name.setBordered(false);
        name.setTextShadow(false);
        name.setTextColor(textColor);
        name.setFormatter((value, cursor) -> Nickname.originalSequence(
                FormattedCharSequence.forward(value, Style.EMPTY)));
        name.setHint(Component.literal("Name"));
        return name;
    }

    private void refreshTheme() {
        ClientSettings client = ClientSettings.getInstance();
        textColor = client.textColor(0xFFDCE6EE);
        subtextColor = client.textColor(0xFF93A4B5);
        mutedColor = client.textColor(0xFF526577);
        accentColor = client.accentColor();
        borderColor = client.surfaceColor(0xFF1C2B3A);
        cardColor = client.surfaceColor(0xFF111A25);
        hoverColor = client.surfaceColor(0xFF162535);
        selectedColor = client.highlightColor(0xFF0C2A3E);
        sidebarColor = client.surfaceColor(0xFF0D141D);
    }

    /** Keep profile selection, input and feedback when appearance preferences change. */
    void setFont(Font font) {
        if (this.font == font) return;
        String value = name.getValue();
        int cursor = name.getCursorPosition();
        boolean focused = name.isFocused();
        this.font = font;
        name = createNameField(font);
        name.setValue(value);
        name.setCursorPosition(cursor);
        name.setFocused(focused);
        layoutInBounds(x, y, width, height);
    }

    void layoutInBounds(int x, int y, int width, int height) {
        this.x = x;
        this.y = y;
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
        padding = Math.min(6, Math.max(2, this.width / 20));
        int contentWidth = Math.max(0, this.width - padding * 2);
        headingY = y + padding;
        fieldX = x + padding;
        fieldY = headingY + BUTTON_HEIGHT + GAP;
        int createWidth = Math.min(54, Math.max(36, contentWidth / 3));
        fieldWidth = Math.max(1, contentWidth - createWidth - GAP);
        name.setX(fieldX + 5);
        name.setY(fieldY + (FIELD_HEIGHT - font.lineHeight) / 2);
        name.setWidth(Math.max(1, fieldWidth - 10));
        listX = x + padding;
        listY = fieldY + FIELD_HEIGHT + GAP;
        listWidth = contentWidth;
        footerY = y + this.height - padding - font.lineHeight;
        minimal = contentWidth < 110 || this.height < 90;
        buttons.clear();
        if (minimal) {
            listHeight = 0;
            blur();
            return;
        }
        buttons.add(new ActionButton("Create", fieldX + fieldWidth + GAP, fieldY, createWidth, FIELD_HEIGHT,
                () -> !name.getValue().isBlank(), this::create,
                "Create a profile from current settings.", true));
        int refreshWidth = Math.min(58, contentWidth / 3);
        buttons.add(new ActionButton("Refresh", x + this.width - padding - refreshWidth, headingY, refreshWidth, BUTTON_HEIGHT,
                () -> true, this::refresh,
                "Refresh profiles.", false));

        int actionY = footerY - GAP - BUTTON_HEIGHT;
        listHeight = Math.max(0, actionY - GAP - listY);
        int buttonWidth = (contentWidth - GAP * 2) / 3;
        buttons.add(new ActionButton("Load", listX, actionY, buttonWidth, BUTTON_HEIGHT,
                () -> selected != null, this::load,
                "Load the selected profile.", true));
        buttons.add(new ActionButton("Save", listX + buttonWidth + GAP, actionY, buttonWidth, BUTTON_HEIGHT,
                () -> selected != null, this::save,
                "Save current settings to the selected profile.", false));
        int defaultX = listX + (buttonWidth + GAP) * 2;
        int defaultWidth = contentWidth - (buttonWidth + GAP) * 2;
        buttons.add(new ActionButton("Default", defaultX, actionY, defaultWidth, BUTTON_HEIGHT,
                () -> selected != null && !Objects.equals(selected, defaultProfile), this::makeDefault,
                "Load the selected profile at startup.", false));
        clampScroll();
    }

    void enter() {
        blur();
        refresh();
    }

    void blur() {
        name.setFocused(false);
    }

    boolean isEditing() {
        return name.isFocused();
    }

    void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        refreshTheme();
        name.setTextColor(textColor);
        if (width <= 0 || height <= 0) return;
        g.enableScissor(x, y, x + width, y + height);
        try {
            int headingWidth = Math.max(0, width - padding * 2 - (minimal ? 0 : Math.min(58, listWidth / 3) + GAP));
            text(g, fit("Profile name", headingWidth), x + padding,
                    headingY + (BUTTON_HEIGHT - font.lineHeight) / 2, subtextColor);
            if (minimal) {
                text(g, fit("Window too small", width - padding * 2), x + padding,
                        headingY + BUTTON_HEIGHT + GAP, mutedColor);
                return;
            }
            UiShapes.roundedRect(g, fieldX, fieldY, fieldWidth, FIELD_HEIGHT, 2, cardColor);
            UiShapes.thinOutline(g, fieldX, fieldY, fieldWidth, FIELD_HEIGHT, 2,
                    name.isFocused() ? accentColor : borderColor);
            name.render(g, mouseX, mouseY, partialTick);
            renderProfiles(g, mouseX, mouseY);
            for (ActionButton button : buttons) button.render(g, mouseX, mouseY);

            text(g, fit(feedback, width - padding * 2), x + padding, footerY,
                    feedbackError ? ERROR : mutedColor);
            if (font.width(feedback) > width - padding * 2 && inside(mouseX, mouseY,
                    x + padding, footerY - 1, width - padding * 2, font.lineHeight + 2)) {
                tooltip(g, feedback, mouseX, mouseY);
            }
        } finally {
            g.disableScissor();
        }
    }

    private void renderProfiles(GuiGraphics g, int mouseX, int mouseY) {
        if (listHeight <= 0) return;
        UiShapes.roundedRect(g, listX, listY, listWidth, listHeight, 2, sidebarColor);
        UiShapes.thinOutline(g, listX, listY, listWidth, listHeight, 2, borderColor);
        if (profiles.isEmpty()) {
            if (listHeight >= font.lineHeight + 6) {
                text(g, fit("No profiles", listWidth - 12), listX + 6,
                        listY + (listHeight - font.lineHeight) / 2, mutedColor);
            }
            return;
        }
        g.enableScissor(listX + 3, listY, listX + listWidth - 3, listY + listHeight);
        try {
            for (int index = 0; index < profiles.size(); index++) {
                String profile = profiles.get(index);
                int rowY = listY + index * ROW_HEIGHT - Math.round(scroll);
                if (rowY + ROW_HEIGHT <= listY || rowY >= listY + listHeight) continue;
                boolean hovered = inside(mouseX, mouseY, listX, rowY, listWidth, ROW_HEIGHT)
                        && inside(mouseX, mouseY, listX, listY, listWidth, listHeight);
                boolean active = Objects.equals(profile, selected);
                if (active || hovered) UiShapes.roundedRect(g, listX + 2, rowY + 1,
                        listWidth - 7, ROW_HEIGHT - 2, 2, active ? selectedColor : hoverColor);
                if (active) UiShapes.line(g, listX + 3.5f, rowY + 5, listX + 3.5f,
                        rowY + ROW_HEIGHT - 5, 0.7f, accentColor);
                int textY = rowY + (ROW_HEIGHT - font.lineHeight) / 2;
                int right = listX + listWidth - 9;
                if (Objects.equals(profile, defaultProfile)) {
                    right -= font.width("*");
                    text(g, "*", right, textY, accentColor);
                    right -= 5;
                }
                text(g, fit(profile, right - listX - 11), listX + 8, textY,
                        Objects.equals(profile, loadedProfile) ? accentColor : active ? textColor : subtextColor);
                if (hovered) {
                    String details = profile + (Objects.equals(profile, defaultProfile) ? "\nDefault" : "")
                            + (Objects.equals(profile, loadedProfile) ? "\nLoaded" : "");
                    tooltip(g, details, mouseX, mouseY);
                }
            }
        } finally {
            g.disableScissor();
        }
        float maximum = maxScroll();
        if (maximum > 0) {
            int thumbHeight = Math.round(Math.min(listHeight, Math.max(12f,
                    listHeight * listHeight / (float) (profiles.size() * ROW_HEIGHT))));
            int thumbY = Math.round(listY + (listHeight - thumbHeight) * scroll / maximum);
            UiShapes.roundedRect(g, listX + listWidth - 4, thumbY, 2, thumbHeight, 1, mutedColor);
        }
    }

    boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (minimal) return inside(mouseX, mouseY, x, y, width, height);
        if (button == 0 && inside(mouseX, mouseY, fieldX, fieldY, fieldWidth, FIELD_HEIGHT)) {
            name.mouseClicked(mouseX, mouseY, button);
            name.setFocused(true);
            return true;
        }
        blur();
        if (button == 0) {
            for (ActionButton action : buttons) {
                if (action.contains(mouseX, mouseY)) {
                    if (action.enabled.getAsBoolean()) action.action.run();
                    return true;
                }
            }
            if (inside(mouseX, mouseY, listX, listY, listWidth, listHeight)) {
                int index = (int) Math.floor((mouseY - listY + scroll) / ROW_HEIGHT);
                if (index >= 0 && index < profiles.size()) {
                    selected = profiles.get(index);
                    feedback = "Selected: " + selected;
                    feedbackError = false;
                }
                return true;
            }
        }
        return inside(mouseX, mouseY, x, y, width, height);
    }

    boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        return name.isFocused() && name.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    boolean mouseReleased(double mouseX, double mouseY, int button) {
        return name.isFocused() && name.mouseReleased(mouseX, mouseY, button);
    }

    boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (!inside(mouseX, mouseY, listX, listY, listWidth, listHeight)) return false;
        scroll -= (float) scrollY * ROW_HEIGHT * 2;
        clampScroll();
        return true;
    }

    boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (minimal) return false;
        if (name.isFocused()) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) blur();
            else if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) create();
            else if (keyCode == GLFW.GLFW_KEY_TAB) blur();
            else name.keyPressed(keyCode, scanCode, modifiers);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_TAB) {
            name.setFocused(true);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_S && Screen.hasControlDown()) {
            save();
            return true;
        }
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && selected != null) {
            load();
            return true;
        }
        if (!profiles.isEmpty()) {
            int index = selected == null ? 0 : Math.max(0, profiles.indexOf(selected));
            switch (keyCode) {
                case GLFW.GLFW_KEY_UP -> index = Math.max(0, index - 1);
                case GLFW.GLFW_KEY_DOWN -> index = Math.min(profiles.size() - 1, index + 1);
                case GLFW.GLFW_KEY_HOME -> index = 0;
                case GLFW.GLFW_KEY_END -> index = profiles.size() - 1;
                default -> { return false; }
            }
            selected = profiles.get(index);
            float top = index * ROW_HEIGHT;
            if (top < scroll) scroll = top;
            else if (top + ROW_HEIGHT > scroll + listHeight) scroll = top + ROW_HEIGHT - listHeight;
            clampScroll();
            feedback = "Selected: " + selected;
            feedbackError = false;
            return true;
        }
        return false;
    }

    boolean charTyped(char character, int modifiers) {
        return name.isFocused() && name.charTyped(character, modifiers);
    }

    private void create() {
        String requested = name.getValue();
        perform(() -> ConfigManager.createProfile(requested), () -> {
            String canonical = requested.strip();
            while (canonical.toLowerCase(Locale.ROOT).endsWith(".json")) {
                canonical = canonical.substring(0, canonical.length() - 5);
            }
            if (profiles.contains(canonical)) selected = canonical;
            name.setValue("");
            blur();
            revealSelection();
        });
    }

    private void load() {
        if (selected != null) perform(() -> ConfigManager.loadProfile(selected), () -> {});
    }

    private void save() {
        if (selected != null) perform(() -> ConfigManager.saveProfile(selected), () -> {});
    }

    private void makeDefault() {
        if (selected != null) perform(() -> ConfigManager.setDefaultProfile(selected), () -> {});
    }

    private void perform(Supplier<ConfigManager.ProfileResult> operation, Runnable onSuccess) {
        try {
            ConfigManager.ProfileResult result = operation.get();
            feedback = result.message();
            feedbackError = !result.success();
            if (result.success()) {
                if (refreshState()) onSuccess.run();
                else feedback = result.message() + " " + feedback;
            }
        } catch (RuntimeException exception) {
            feedback = "Profile operation failed: " + errorMessage(exception);
            feedbackError = true;
        }
    }

    private void refresh() {
        if (refreshState()) {
            feedback = profiles.isEmpty() ? "No profiles" : profiles.size() + " profiles";
            feedbackError = false;
        }
    }

    private boolean refreshState() {
        try {
            profiles = List.copyOf(ConfigManager.listProfiles());
            loadedProfile = ConfigManager.getLoadedProfile();
            defaultProfile = ConfigManager.getDefaultProfile();
            if (selected == null || !profiles.contains(selected)) {
                selected = loadedProfile != null && profiles.contains(loadedProfile) ? loadedProfile
                        : defaultProfile != null && profiles.contains(defaultProfile) ? defaultProfile
                        : profiles.isEmpty() ? null : profiles.getFirst();
            }
            clampScroll();
            return true;
        } catch (RuntimeException exception) {
            feedback = "Could not refresh profiles: " + errorMessage(exception);
            feedbackError = true;
            return false;
        }
    }

    private void revealSelection() {
        if (selected == null) return;
        int index = profiles.indexOf(selected);
        if (index < 0) return;
        float top = index * ROW_HEIGHT;
        if (top < scroll) scroll = top;
        else if (top + ROW_HEIGHT > scroll + listHeight) scroll = top + ROW_HEIGHT - listHeight;
        clampScroll();
    }

    private float maxScroll() {
        return Math.max(0, profiles.size() * ROW_HEIGHT - listHeight);
    }

    private void clampScroll() {
        scroll = Math.round(Math.clamp(scroll, 0f, maxScroll()));
    }

    private String fit(String value, int maximumWidth) {
        if (font.width(value) <= maximumWidth) return value;
        int suffixWidth = font.width("…");
        return maximumWidth < suffixWidth ? "" : font.plainSubstrByWidth(value, maximumWidth - suffixWidth) + "…";
    }

    private void text(GuiGraphics g, String value, int tx, int ty, int color) {
        g.drawString(font, Nickname.originalSequence(FormattedCharSequence.forward(value, Style.EMPTY)),
                tx, ty, color, false);
    }

    private void tooltip(GuiGraphics g, String value, int mouseX, int mouseY) {
        List<FormattedCharSequence> lines = new ArrayList<>();
        for (FormattedCharSequence line : font.split(Component.literal(value), Math.max(120, width - 32))) {
            lines.add(Nickname.originalSequence(line));
        }
        g.setTooltipForNextFrame(font, lines, mouseX, mouseY);
    }

    private static String errorMessage(RuntimeException exception) {
        return exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
    }

    private static boolean inside(double mx, double my, float bx, float by, float bw, float bh) {
        return mx >= bx && mx < bx + bw && my >= by && my < by + bh;
    }

    private final class ActionButton {
        private final String label;
        private final int bx, by, bw, bh;
        private final BooleanSupplier enabled;
        private final Runnable action;
        private final String hint;
        private final boolean accent;

        ActionButton(String label, int bx, int by, int bw, int bh, BooleanSupplier enabled,
                     Runnable action, String hint, boolean accent) {
            this.label = label;
            this.bx = bx;
            this.by = by;
            this.bw = bw;
            this.bh = bh;
            this.enabled = enabled;
            this.action = action;
            this.hint = hint;
            this.accent = accent;
        }

        boolean contains(double mx, double my) {
            return inside(mx, my, bx, by, bw, bh);
        }

        void render(GuiGraphics g, int mouseX, int mouseY) {
            boolean active = enabled.getAsBoolean();
            boolean hovered = contains(mouseX, mouseY);
            int background = !active ? sidebarColor : hovered ? hoverColor : accent ? selectedColor : cardColor;
            UiShapes.roundedRect(g, bx, by, bw, bh, 2, background);
            UiShapes.thinOutline(g, bx, by, bw, bh, 2, active && hovered ? accentColor : borderColor);
            String title = fit(label, bw - 8);
            text(g, title, bx + (bw - font.width(title)) / 2, by + (bh - font.lineHeight) / 2,
                    !active ? mutedColor : accent ? accentColor : textColor);
            if (hovered) tooltip(g, hint, mouseX, mouseY);
        }
    }
}
