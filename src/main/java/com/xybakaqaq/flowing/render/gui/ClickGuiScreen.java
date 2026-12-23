package com.xybakaqaq.flowing.render.gui;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

import com.xybakaqaq.flowing.config.ClientSettings;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.misc.Nickname;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.modules.settings.StringSetting;
import com.xybakaqaq.flowing.render.ui.Anim;
import com.xybakaqaq.flowing.render.ui.UiScreen;
import com.xybakaqaq.flowing.render.ui.UiShapes;

/** Compact category navigation and vertically listed modules with their settings. */
public class ClickGuiScreen extends UiScreen {
    private enum Page { MODULES, SETTINGS, CONFIGS }
    private static final int ROW_H = 20;
    private int windowColor, sidebarColor, cardColor, hoverColor, edgeColor, accentColor, selectedColor;
    private int textColor, subtextColor, mutedColor;

    private static Category lastCategory = Category.COMBAT;
    private static final Map<Category, Module> SELECTED_MODULES = new EnumMap<>(Category.class);
    private static final Map<Object, Integer> SETTINGS_SCROLL = new java.util.IdentityHashMap<>();
    private static final Set<ColorSetting> OPEN_COLORS = new HashSet<>();
    private final Map<ColorSetting, PickerColor> pickerColors = new java.util.IdentityHashMap<>();
    private final Map<Module, ModuleFeedback> moduleFeedback = new java.util.IdentityHashMap<>();
    private static final Map<Object, Set<String>> COLLAPSED_GROUPS = new java.util.IdentityHashMap<>();

    private Category selectedCategory = lastCategory;
    private Module selectedModule;
    private Page page = Page.MODULES;
    private boolean dualPane;
    private boolean shortScreen;
    private int windowX, windowY, windowWidth, windowHeight;
    private int sidebarWidth, titleHeight, navRowHeight;
    private int contentX, contentY, contentWidth, contentHeight;
    private boolean draggingWindow;
    private int dragOffsetX, dragOffsetY;
    private int savedWindowX = -1, savedWindowY = -1;
    private ScrollPane settingsPane;
    private ConfigPage configPage;
    private NumberRow activeSlider;
    private ColorPickerRow activeColor;
    private StringRow activeText;
    private Module binding;
    private ModeSetting expandedMode;
    private int activeModeIndex;
    private ScrollPane modePanel;
    private final List<ModeOptionRow> modeOptions = new ArrayList<>();
    private int renderMouseX;
    private int renderMouseY;
    private float renderPartialTick;

    /** Keep switch motion and click feedback alive when setting changes rebuild the rows. */
    private static final class ModuleFeedback {
        private final Anim enabled;
        private final Anim pulse = new Anim(0).speed(7f);
        private boolean lastEnabled;

        ModuleFeedback(Module module) {
            lastEnabled = module.isEnabled();
            enabled = new Anim(lastEnabled ? 1f : 0f).speed(18f);
        }

        void changed(boolean value) {
            lastEnabled = value;
            enabled.set(value ? 1f : 0f);
            pulse.snap(1f);
            pulse.set(0f);
        }

        void update(Module module, float dt) {
            if (lastEnabled != module.isEnabled()) changed(module.isEnabled());
            enabled.update(dt);
            pulse.update(dt);
        }
    }

    /** HSV is UI state: RGB alone cannot retain a chosen hue on white, gray or black. */
    private static final class PickerColor {
        private final float[] hsv;
        private int rgb;

        PickerColor(int color) {
            rgb = color;
            hsv = rgbToHsv(color);
        }

        void sync(int color) {
            if (rgb == color) return;
            float[] incoming = rgbToHsv(color);
            if (incoming[1] > 0) hsv[0] = incoming[0];
            if (incoming[2] > 0) hsv[1] = incoming[1];
            hsv[2] = incoming[2];
            rgb = color;
        }
    }

    public ClickGuiScreen() {
        super(Component.literal("Flowing"));
    }

    @Override
    protected void init() {
        font = ClientSettings.getInstance().font();
        refreshTheme();
        cancelInteraction();
        layoutWindow();
        if (configPage == null) configPage = new ConfigPage(font);
        else Nickname.renderOriginalText(() -> configPage.setFont(font));
        layoutConfig();
        super.init();
    }

    private void layoutWindow() {
        windowWidth = Math.max(1, Math.min(width - 12, Math.min(424, Math.max(260, Math.round(width * 0.76f)))));
        windowHeight = Math.max(1, Math.min(height - 12, Math.min(272, Math.max(146, Math.round(height * 0.76f)))));
        shortScreen = windowHeight < 220;
        windowX = savedWindowX < 0 ? (width - windowWidth) / 2 : Math.clamp(savedWindowX, 0, Math.max(0, width - windowWidth));
        windowY = savedWindowY < 0 ? (height - windowHeight) / 2 : Math.clamp(savedWindowY, 0, Math.max(0, height - windowHeight));
        sidebarWidth = windowWidth < 360 ? 32 : 98;
        titleHeight = shortScreen ? 26 : 34;
        navRowHeight = Math.max(1, Math.min(shortScreen ? 14 : 22,
                (windowHeight - titleHeight - (shortScreen ? 6 : 23) - 10) / (Category.values().length + 2)));
        contentX = windowX + sidebarWidth + 6;
        contentY = windowY + titleHeight + 6;
        contentWidth = Math.max(1, windowWidth - sidebarWidth - 12);
        contentHeight = Math.max(1, windowY + windowHeight - 6 - contentY);
        dualPane = contentWidth >= 300;
    }

    private void layoutConfig() {
        if (configPage != null) Nickname.renderOriginalText(
                () -> configPage.layoutInBounds(contentX, contentY, contentWidth, contentHeight));
    }

    @Override
    protected com.xybakaqaq.flowing.render.ui.Component build() {
        layoutWindow();
        layoutConfig();
        settingsPane = null;
        modePanel = null;
        modeOptions.clear();
        com.xybakaqaq.flowing.render.ui.Component tree =
                new com.xybakaqaq.flowing.render.ui.Component().free().size(width, height);
        if (page == Page.CONFIGS) {
            expandedMode = null;
            return tree;
        }
        if (page == Page.SETTINGS) {
            ClientSettings client = ClientSettings.getInstance();
            tree.add(settingsContent(client, client.getSettings(), null));
            if (modePanel == null) expandedMode = null;
            return tree;
        }
        List<Module> modules = ModuleManager.getInstance().getModules(selectedCategory);
        Module remembered = SELECTED_MODULES.get(selectedCategory);
        if (selectedModule == null || !modules.contains(selectedModule)) {
            selectedModule = remembered != null && modules.contains(remembered)
                    ? remembered : modules.isEmpty() ? null : modules.getFirst();
        }
        if (selectedModule != null) SELECTED_MODULES.put(selectedCategory, selectedModule);
        tree.add(moduleContent(modules));
        if (modePanel == null) expandedMode = null;
        return tree;
    }

    private com.xybakaqaq.flowing.render.ui.Component settingsContent(Object owner,
            List<Setting<?>> settings, Module module) {
        settingsPane = new ScrollPane(owner);
        settingsPane.pos(contentX, contentY);
        settingsPane.size(contentWidth, contentHeight);
        settingsPane.body.add(settingsLayout(owner, settings, module));
        return settingsPane;
    }

    private com.xybakaqaq.flowing.render.ui.Component moduleContent(List<Module> modules) {
        // One viewport and one saved scroll per category; every module stays in the list.
        settingsPane = new ScrollPane(selectedCategory);
        settingsPane.pos(contentX, contentY);
        settingsPane.size(contentWidth, contentHeight);
        com.xybakaqaq.flowing.render.ui.Component column = settingsColumn(contentWidth).gap(10);
        settingsPane.body.add(column);
        for (Module module : modules) {
            com.xybakaqaq.flowing.render.ui.Component section = settingsColumn(contentWidth).gap(4);
            section.add(new ModuleRow(module), settingsLayout(module, module.getSettings(), module));
            column.add(section);
        }
        return settingsPane;
    }

    private com.xybakaqaq.flowing.render.ui.Component settingsLayout(Object owner,
            List<Setting<?>> settings, Module module) {
        com.xybakaqaq.flowing.render.ui.Component layout = new com.xybakaqaq.flowing.render.ui.Component()
                .width(contentWidth).dir(com.xybakaqaq.flowing.render.ui.Component.Axis.ROW)
                .align(com.xybakaqaq.flowing.render.ui.Component.Align.START).gap(6);
        int columnWidth = dualPane ? (contentWidth - 6) / 2 : contentWidth;
        com.xybakaqaq.flowing.render.ui.Component left = settingsColumn(columnWidth);
        com.xybakaqaq.flowing.render.ui.Component right = dualPane
                ? settingsColumn(contentWidth - columnWidth - 6) : left;
        layout.add(left);
        if (dualPane) layout.add(right);
        if (module != null) {
            com.xybakaqaq.flowing.render.ui.Component bindingCard = settingsCard();
            bindingCard.add(new BindRow(module));
            left.add(bindingCard);
        }
        Map<String, List<Setting<?>>> groups = new LinkedHashMap<>();
        for (Setting<?> setting : settings) {
            if (setting.isVisible()) groups.computeIfAbsent(setting.getGroup(), key -> new ArrayList<>()).add(setting);
        }
        COLLAPSED_GROUPS.computeIfAbsent(owner, key -> new HashSet<>());
        int leftHeight = module == null ? 0 : 28;
        int rightHeight = 0;
        for (var group : groups.entrySet()) {
            List<Setting<?>> values = group.getValue();
            if (dualPane && group.getKey().isEmpty() && values.size() > 6) {
                int split = (values.size() + 1) / 2;
                addSettingsCard(left, owner, "", "MAIN", values.subList(0, split));
                addSettingsCard(right, owner, "", "OTHER", values.subList(split, values.size()));
                leftHeight += settingHeight(values.subList(0, split));
                rightHeight += settingHeight(values.subList(split, values.size()));
            } else {
                boolean useRight = dualPane && rightHeight < leftHeight;
                addSettingsCard(useRight ? right : left, owner, group.getKey(), "MAIN", values);
                if (useRight) rightHeight += settingHeight(values);
                else leftHeight += settingHeight(values);
            }
        }
        return layout;
    }

    private com.xybakaqaq.flowing.render.ui.Component settingsColumn(int columnWidth) {
        return new com.xybakaqaq.flowing.render.ui.Component().width(columnWidth)
                .dir(com.xybakaqaq.flowing.render.ui.Component.Axis.COLUMN)
                .align(com.xybakaqaq.flowing.render.ui.Component.Align.STRETCH).gap(6);
    }

    private com.xybakaqaq.flowing.render.ui.Component settingsCard() {
        return new com.xybakaqaq.flowing.render.ui.Component() {
            @Override
            protected void drawSelf(GuiGraphics g) {
                bg = cardColor;
                borderColor = edgeColor;
                super.drawSelf(g);
            }
        }
                .dir(com.xybakaqaq.flowing.render.ui.Component.Axis.COLUMN)
                .align(com.xybakaqaq.flowing.render.ui.Component.Align.STRETCH)
                .padding(4).bg(cardColor).radius(3).border(edgeColor,
                        1f / Math.max(1f, Minecraft.getInstance().getWindow().getGuiScale()));
    }

    private void addSettingsCard(com.xybakaqaq.flowing.render.ui.Component column, Object owner, String group,
                                 String ungroupedTitle, List<Setting<?>> values) {
        com.xybakaqaq.flowing.render.ui.Component card = settingsCard();
        card.add(group.isEmpty() ? new SectionRow(ungroupedTitle) : new GroupRow(owner, group));
        column.add(card);
        if (!group.isEmpty() && COLLAPSED_GROUPS.get(owner).contains(group)) return;
        for (Setting<?> setting : values) {
            card.add(rowFor(setting));
            if (setting == expandedMode && setting instanceof ModeSetting mode) {
                modePanel = settingsPane;
                int index = 0;
                for (String choice : mode.getModes()) {
                    ModeOptionRow option = new ModeOptionRow(mode, choice, index++);
                    modeOptions.add(option);
                    card.add(option);
                }
            }
            if (setting instanceof ColorSetting color && OPEN_COLORS.contains(color)) card.add(new ColorPickerRow(color));
        }
    }

    private int settingHeight(List<Setting<?>> settings) {
        int result = 26;
        for (Setting<?> setting : settings) result += setting instanceof NumberSetting ? 28
                : setting instanceof StringSetting ? 36 : ROW_H;
        return result;
    }

    private boolean isSettingsHover(Row row) {
        return settingsPane != null && settingsPane.contains(renderMouseX, renderMouseY)
                && row.contains(renderMouseX, renderMouseY);
    }

    private com.xybakaqaq.flowing.render.ui.Component rowFor(Setting<?> setting) {
        if (setting instanceof BooleanSetting value) return new BooleanRow(value);
        if (setting instanceof NumberSetting value) return new NumberRow(value);
        if (setting instanceof ModeSetting value) return new ModeRow(value);
        if (setting instanceof ColorSetting value) return new ColorRow(value);
        if (setting instanceof StringSetting value) return new StringRow(value);
        throw new IllegalArgumentException("No row type for " + setting.getClass());
    }

    private void rebuild() {
        refreshFont();
        clearTextEdit();
        activeSlider = null;
        activeColor = null;
        root = build();
        root.measure();
        root.arrange(0, 0, width, height);
    }

    private void refreshFont() {
        font = ClientSettings.getInstance().font();
        if (configPage != null) Nickname.renderOriginalText(() -> configPage.setFont(font));
    }

    private void refreshTheme() {
        ClientSettings client = ClientSettings.getInstance();
        windowColor = client.windowColor();
        sidebarColor = client.surfaceColor(0xFF0D141D);
        cardColor = client.surfaceColor(0xFF111A25);
        hoverColor = client.surfaceColor(0xFF162535);
        edgeColor = client.surfaceColor(0xFF1C2B3A);
        accentColor = client.accentColor();
        selectedColor = client.highlightColor(0xFF0C2A3E);
        textColor = client.textColor(0xFFDCE6EE);
        subtextColor = client.textColor(0xFF93A4B5);
        mutedColor = client.textColor(0xFF526577);
    }

    private void clearTextEdit() {
        if (activeText != null) activeText.editor.setFocused(false);
        activeText = null;
    }

    private void cancelInteraction() {
        draggingWindow = false;
        clearTextEdit();
        binding = null;
        activeSlider = null;
        activeColor = null;
        expandedMode = null;
        if (configPage != null) configPage.blur();
    }

    private void selectPage(Page page, Category category) {
        cancelInteraction();
        this.page = page;
        if (page == Page.MODULES) {
            selectedCategory = category;
            lastCategory = category;
            selectedModule = SELECTED_MODULES.get(category);
        } else if (page == Page.CONFIGS) configPage.enter();
        rebuild();
    }

    private void selectModule(Module module) {
        cancelInteraction();
        selectedModule = module;
        SELECTED_MODULES.put(selectedCategory, module);
        rebuild();
    }

    private void toggleModule(Module module) {
        clearTextEdit();
        binding = null;
        module.toggle();
        moduleFeedback.computeIfAbsent(module, ModuleFeedback::new).changed(module.isEnabled());
        rebuild();
    }

    @Override
    protected int dim() {
        return 0;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        cancelInteraction();
        ClickGUI.finishMovementSession();
        modePanel = null;
        modeOptions.clear();
        super.removed();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        refreshTheme();
        if (font != ClientSettings.getInstance().font()) {
            rebuild();
        }
        renderMouseX = mouseX;
        renderMouseY = mouseY;
        renderPartialTick = partialTick;
        drawWindow(g, mouseX, mouseY);
        super.render(g, mouseX, mouseY, partialTick);
        if (page == Page.CONFIGS && configPage != null) {
            g.enableScissor(contentX, contentY, contentX + contentWidth, contentY + contentHeight);
            try {
                Nickname.renderOriginalText(() -> configPage.render(g, mouseX, mouseY, partialTick));
            } finally {
                g.disableScissor();
            }
        }
    }

    private void drawWindow(GuiGraphics g, int mouseX, int mouseY) {
        g.fill(0, 0, width, height, 0x3303060A);
        UiShapes.roundedShadow(g, windowX, windowY + 2, windowWidth, windowHeight, 4, 3, 0x50000000);
        UiShapes.roundedGradient(g, windowX, windowY, windowWidth, windowHeight, 4,
                ClientSettings.getInstance().surfaceColor(0xFF101923), windowColor);
        UiShapes.roundedRect(g, windowX + 1, windowY + 1, sidebarWidth, windowHeight - 2, 3, sidebarColor);
        g.fill(windowX + sidebarWidth - 3, windowY + 1, windowX + sidebarWidth, windowY + windowHeight - 1, sidebarColor);
        UiShapes.line(g, windowX + sidebarWidth, windowY + 1, windowX + sidebarWidth,
                windowY + windowHeight - 1, UiShapes.lineThickness(g), edgeColor);
        UiShapes.line(g, windowX + sidebarWidth + 1, windowY + titleHeight, windowX + windowWidth - 1,
                windowY + titleHeight, UiShapes.lineThickness(g), edgeColor);
        UiShapes.thinOutline(g, windowX, windowY, windowWidth, windowHeight, 4, edgeColor);

        int logoX = windowX + (sidebarWidth == 32 ? 11 : 10);
        int logoY = windowY + (titleHeight - 11) / 2;
        UiShapes.roundedRect(g, logoX, logoY, 2, 11, 1, accentColor);
        UiShapes.roundedRect(g, logoX + 2, logoY, 8, 2, 1, accentColor);
        UiShapes.roundedRect(g, logoX + 2, logoY + 5, 5, 2, 1, accentColor);
        if (sidebarWidth > 32) drawText(g, "FLOWING", windowX + 26, windowY, titleHeight, textColor);

        int closeX = windowX + windowWidth - 21;
        boolean closeHover = inside(mouseX, mouseY, closeX, windowY + (titleHeight - 16) / 2, 16, 16);
        if (closeHover) UiShapes.roundedRect(g, closeX, windowY + (titleHeight - 16) / 2, 16, 16, 2, hoverColor);
        float closeY = windowY + titleHeight / 2f;
        float closeStroke = Math.max(0.65f, UiShapes.lineThickness(g));
        UiShapes.line(g, closeX + 5, closeY - 3, closeX + 11, closeY + 3,
                closeStroke, closeHover ? textColor : mutedColor);
        UiShapes.line(g, closeX + 11, closeY - 3, closeX + 5, closeY + 3,
                closeStroke, closeHover ? textColor : mutedColor);
        int titleSpace = contentWidth - 22;
        String title = switch (page) {
            case MODULES -> categoryTitle(selectedCategory).toUpperCase(Locale.ROOT);
            case SETTINGS -> "SETTINGS";
            case CONFIGS -> "CONFIGS";
        };
        drawText(g, fitText(title,
                titleSpace), contentX + 2, windowY, titleHeight, subtextColor);
        drawSidebar(g, mouseX, mouseY);
    }

    private int navigationY() {
        return windowY + titleHeight + (shortScreen ? 6 : 23);
    }

    private int configNavigationY() {
        return windowY + windowHeight - navRowHeight - 6;
    }

    private int settingsNavigationY() {
        return configNavigationY() - navRowHeight;
    }

    private void drawSidebar(GuiGraphics g, int mouseX, int mouseY) {
        if (!shortScreen && sidebarWidth > 32) drawText(g, "MODULES", windowX + 10,
                windowY + titleHeight + 5, 16, mutedColor);
        Category[] categories = Category.values();
        for (int index = 0; index < categories.length; index++) {
            drawNavigation(g, Page.MODULES, categories[index], navigationY() + index * navRowHeight, mouseX, mouseY);
        }
        int settingsY = settingsNavigationY();
        UiShapes.line(g, windowX + 7, settingsY - 3, windowX + sidebarWidth - 7,
                settingsY - 3, UiShapes.lineThickness(g), edgeColor);
        drawNavigation(g, Page.SETTINGS, null, settingsY, mouseX, mouseY);
        drawNavigation(g, Page.CONFIGS, null, configNavigationY(), mouseX, mouseY);
    }

    private void drawNavigation(GuiGraphics g, Page target, Category category, int rowY, int mouseX, int mouseY) {
        boolean selected = page == target && (target != Page.MODULES || selectedCategory == category);
        boolean hovered = inside(mouseX, mouseY, windowX + 4, rowY, sidebarWidth - 8, navRowHeight);
        if (selected || hovered) UiShapes.roundedRect(g, windowX + 4, rowY,
                sidebarWidth - 8, navRowHeight - 1, 2, selected ? selectedColor : hoverColor);
        int color = selected ? accentColor : hovered ? textColor : subtextColor;
        int iconX = windowX + (sidebarWidth == 32 ? 11 : 10);
        drawCategoryIcon(g, iconX, rowY + (navRowHeight - 10) / 2, category, target, color);
        String label = switch (target) {
            case MODULES -> categoryTitle(category);
            case SETTINGS -> "Settings";
            case CONFIGS -> "Configs";
        };
        if (sidebarWidth > 32) drawText(g, label, windowX + 27, rowY, navRowHeight - 1, color);
        if (hovered && sidebarWidth == 32) tooltip(g, label, mouseX, mouseY);
    }

    private void drawCategoryIcon(GuiGraphics g, int x, int y, Category category, Page target, int color) {
        float stroke = Math.max(0.65f, UiShapes.lineThickness(g));
        if (target == Page.SETTINGS) {
            UiShapes.thinOutline(g, x + 1.5f, y + 1.5f, 7, 7, 3.5f, color);
            UiShapes.thinOutline(g, x + 3.5f, y + 3.5f, 3, 3, 1.5f, color);
            for (int index = 0; index < 8; index++) {
                double angle = index * Math.PI / 4;
                float dx = (float) Math.cos(angle);
                float dy = (float) Math.sin(angle);
                UiShapes.line(g, x + 5 + dx * 3.5f, y + 5 + dy * 3.5f,
                        x + 5 + dx * 5, y + 5 + dy * 5, stroke, color);
            }
            return;
        }
        if (target == Page.CONFIGS) {
            UiShapes.thinOutline(g, x + 1, y, 8, 10, 1.5f, color);
            UiShapes.line(g, x + 3, y + 3.5f, x + 7, y + 3.5f, stroke, color);
            UiShapes.line(g, x + 3, y + 6.5f, x + 6, y + 6.5f, stroke, color);
            return;
        }
        switch (category) {
            case COMBAT -> {
                UiShapes.thinOutline(g, x + 1, y + 1, 8, 8, 4, color);
                UiShapes.line(g, x + 5, y - 0.5f, x + 5, y + 2.5f, stroke, color);
                UiShapes.line(g, x + 5, y + 7.5f, x + 5, y + 10.5f, stroke, color);
                UiShapes.line(g, x - 0.5f, y + 5, x + 2.5f, y + 5, stroke, color);
                UiShapes.line(g, x + 7.5f, y + 5, x + 10.5f, y + 5, stroke, color);
            }
            case MOVEMENT -> {
                UiShapes.roundedRect(g, x + 5.5f, y - 0.5f, 2.5f, 2.5f, 1.25f, color);
                UiShapes.line(g, x + 5.5f, y + 3, x + 4, y + 6.5f, stroke, color);
                UiShapes.line(g, x + 5.5f, y + 3, x + 8.5f, y + 5, stroke, color);
                UiShapes.line(g, x + 5.5f, y + 3, x + 2.5f, y + 3.5f, stroke, color);
                UiShapes.line(g, x + 4, y + 6.5f, x + 7, y + 8, stroke, color);
                UiShapes.line(g, x + 7, y + 8, x + 7.5f, y + 10.5f, stroke, color);
                UiShapes.line(g, x + 4, y + 6.5f, x + 1, y + 10, stroke, color);
            }
            case PLAYER -> {
                UiShapes.thinOutline(g, x + 3, y - 0.5f, 4, 4, 2, color);
                UiShapes.thinOutline(g, x + 0.5f, y + 5, 9, 5.5f, 2.5f, color);
            }
            case RENDER -> {
                UiShapes.thinOutline(g, x - 1, y + 2, 12, 6, 3, color);
                UiShapes.roundedRect(g, x + 3.25f, y + 3.25f, 3.5f, 3.5f, 1.75f, color);
            }
            case MISC -> {
                for (int row = 0; row < 3; row++) {
                    float lineY = y + 1.5f + row * 3.5f;
                    UiShapes.line(g, x, lineY, x + 10, lineY, stroke, color);
                    float knobX = x + (row == 1 ? 7 : 3);
                    UiShapes.roundedRect(g, knobX - 1, lineY - 1.5f, 2, 3, 0.8f, color);
                }
            }
        }
    }

    private void drawCheckbox(GuiGraphics g, int x, int y, boolean enabled) {
        UiShapes.roundedGradient(g, x, y, 10, 10, 2,
                enabled ? UiShapes.lerp(accentColor, 0xFFFFFFFF, 0.06f)
                        : ClientSettings.getInstance().surfaceColor(0xFF16212D),
                enabled ? UiShapes.lerp(accentColor, 0xFF000000, 0.18f)
                        : ClientSettings.getInstance().surfaceColor(0xFF0D1620));
        UiShapes.thinOutline(g, x, y, 10, 10, 2,
                enabled ? UiShapes.lerp(accentColor, 0xFFFFFFFF, 0.28f) : edgeColor);
        if (enabled) {
            int markColor = ClientSettings.getInstance().accentTextColor();
            UiShapes.line(g, x + 2.4f, y + 5.1f, x + 4.3f, y + 7.1f, 0.9f, markColor);
            UiShapes.line(g, x + 4.3f, y + 7.1f, x + 7.8f, y + 2.9f, 0.9f, markColor);
        }
    }

    private static String categoryTitle(Category category) {
        String name = category.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    private void tooltip(GuiGraphics g, String value, int mouseX, int mouseY) {
        g.setTooltipForNextFrame(font, font.split(Component.literal(value), Math.max(80, Math.min(240, width - 16))),
                mouseX, mouseY);
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private boolean clickChrome(double mouseX, double mouseY, int button) {
        if (button != 0 && button != 1) return false;
        if (button == 0 && inside(mouseX, mouseY, windowX + windowWidth - 21,
                windowY + (titleHeight - 16) / 2, 16, 16)) {
            onClose();
            return true;
        }
        Category[] categories = Category.values();
        if (button == 0) {
            for (int index = 0; index < categories.length; index++) {
                if (inside(mouseX, mouseY, windowX + 4, navigationY() + index * navRowHeight,
                        sidebarWidth - 8, navRowHeight)) {
                    selectPage(Page.MODULES, categories[index]);
                    return true;
                }
            }
            if (inside(mouseX, mouseY, windowX + 4, settingsNavigationY(), sidebarWidth - 8, navRowHeight)) {
                selectPage(Page.SETTINGS, null);
                return true;
            }
            if (inside(mouseX, mouseY, windowX + 4, configNavigationY(), sidebarWidth - 8, navRowHeight)) {
                selectPage(Page.CONFIGS, null);
                return true;
            }
        }
        if (button == 0 && inside(mouseX, mouseY, windowX + 1, windowY + 1, windowWidth - 2, titleHeight - 1)) {
            cancelInteraction();
            draggingWindow = true;
            dragOffsetX = (int) mouseX - windowX;
            dragOffsetY = (int) mouseY - windowY;
            return true;
        }
        return false;
    }

    /** Both the global GUI binding and inventory movement must leave editors alone. */
    public boolean isTextInputFocused() {
        return activeText != null && activeText.editor.isFocused()
                || page == Page.CONFIGS && configPage != null && configPage.isEditing();
    }

    public boolean isBindingKey() {
        return binding != null;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (clickChrome(mouseX, mouseY, button)) return true;
        if (page == Page.CONFIGS) return Nickname.withOriginalText(() -> configPage.mouseClicked(mouseX, mouseY, button));
        if (activeText != null && (!activeText.contains(mouseX, mouseY)
                || settingsPane == null || !settingsPane.contains(mouseX, mouseY))) clearTextEdit();
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        return inside(mouseX, mouseY, windowX, windowY, windowWidth, windowHeight);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingWindow && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            savedWindowX = Math.clamp((int) mouseX - dragOffsetX, 0, Math.max(0, width - windowWidth));
            savedWindowY = Math.clamp((int) mouseY - dragOffsetY, 0, Math.max(0, height - windowHeight));
            rebuild();
            return true;
        }
        if (page == Page.CONFIGS) return Nickname.withOriginalText(() -> configPage.mouseDragged(mouseX, mouseY, button, dragX, dragY));
        if (activeSlider != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            activeSlider.applyAt(mouseX);
            return true;
        }
        if (activeColor != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            activeColor.applyAt(mouseX, mouseY);
            return true;
        }
        if (activeText != null) return Nickname.withOriginalText(
                () -> activeText.editor.mouseDragged(mouseX, mouseY, button, dragX, dragY));
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingWindow && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            draggingWindow = false;
            return true;
        }
        if (page == Page.CONFIGS) return Nickname.withOriginalText(() -> configPage.mouseReleased(mouseX, mouseY, button));
        if (activeSlider != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            activeSlider = null;
            rebuild();
            return true;
        }
        if (activeColor != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            activeColor = null;
            return true;
        }
        if (activeText != null) return Nickname.withOriginalText(() -> activeText.editor.mouseReleased(mouseX, mouseY, button));
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (page == Page.CONFIGS) return Nickname.withOriginalText(() -> configPage.mouseScrolled(mouseX, mouseY, scrollY));
        ScrollPane pane = settingsPane != null && settingsPane.contains(mouseX, mouseY) ? settingsPane : null;
        if (pane != null) {
            if (pane == settingsPane) clearTextEdit();
            pane.scrollBy((int) Math.round(-scrollY * ROW_H * 2));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (page == Page.CONFIGS) {
            if (Nickname.withOriginalText(() -> configPage.keyPressed(keyCode, scanCode, modifiers))) return true;
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        if (activeText != null) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE || keyCode == GLFW.GLFW_KEY_ENTER
                    || keyCode == GLFW.GLFW_KEY_KP_ENTER || keyCode == GLFW.GLFW_KEY_TAB) {
                clearTextEdit();
                rebuild();
            } else Nickname.withOriginalText(() -> activeText.editor.keyPressed(keyCode, scanCode, modifiers));
            return true;
        }
        if (binding != null) {
            binding.setKey(keyCode == GLFW.GLFW_KEY_ESCAPE ? GLFW.GLFW_KEY_UNKNOWN : keyCode);
            binding = null;
            return true;
        }
        if (expandedMode != null) {
            switch (keyCode) {
                case GLFW.GLFW_KEY_ESCAPE -> {
                    expandedMode = null;
                    rebuild();
                    return true;
                }
                case GLFW.GLFW_KEY_UP -> activeModeIndex = Math.max(0, activeModeIndex - 1);
                case GLFW.GLFW_KEY_DOWN -> activeModeIndex = Math.min(modeOptions.size() - 1, activeModeIndex + 1);
                case GLFW.GLFW_KEY_HOME -> activeModeIndex = 0;
                case GLFW.GLFW_KEY_END -> activeModeIndex = modeOptions.size() - 1;
                case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> {
                    if (activeModeIndex >= 0 && activeModeIndex < modeOptions.size()) modeOptions.get(activeModeIndex).select();
                    return true;
                }
                default -> { return super.keyPressed(keyCode, scanCode, modifiers); }
            }
            revealModeChoice();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (page == Page.CONFIGS) return Nickname.withOriginalText(() -> configPage.charTyped(character, modifiers));
        if (activeText != null) return Nickname.withOriginalText(() -> activeText.editor.charTyped(character, modifiers));
        return super.charTyped(character, modifiers);
    }

    private void revealModeChoice() {
        if (modePanel != null && activeModeIndex >= 0 && activeModeIndex < modeOptions.size()) {
            ModeOptionRow option = modeOptions.get(activeModeIndex);
            modePanel.reveal(option.top(), option.bottom());
        }
    }

    /** Fixed viewport; only its body scrolls, and all row input is clipped to the viewport. */
    private final class ScrollPane extends com.xybakaqaq.flowing.render.ui.Component {
        private final ScrollBody body = new ScrollBody();
        private final Object owner;
        private int scroll;

        ScrollPane(Object owner) {
            this.owner = owner;
            dir(Axis.COLUMN);
            align(Align.STRETCH);
            add(body);
        }

        private int savedScroll() {
            return SETTINGS_SCROLL.getOrDefault(owner, 0);
        }

        private void saveScroll() {
            SETTINGS_SCROLL.put(owner, scroll);
        }

        @Override
        public void measure() {
            super.measure();
            scroll = Math.clamp(savedScroll(), 0, maxScroll());
            saveScroll();
        }

        private int maxScroll() {
            return Math.max(0, Math.round(body.contentHeight() - measuredH));
        }

        void scrollBy(int amount) {
            scroll = Math.clamp(scroll + amount, 0, maxScroll());
            saveScroll();
            arrange(x, y, w, h);
        }

        void reveal(float rowTop, float rowBottom) {
            if (rowTop < y + 4) scrollBy(Math.round(rowTop - y - 4));
            else if (rowBottom > y + h - 4) scrollBy(Math.round(rowBottom - y - h + 4));
        }

        boolean intersects(float top, float bottom) {
            return bottom > y && top < y + h;
        }

        @Override
        public void update(float dt, double mouseX, double mouseY) {
            boolean inside = contains(mouseX, mouseY);
            body.update(dt, inside ? mouseX : -1, inside ? mouseY : -1);
        }

        @Override
        public void draw(GuiGraphics g) {
            g.enableScissor(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h));
            try {
                body.draw(g);
            } finally {
                g.disableScissor();
            }
            if (maxScroll() > 0) {
                int trackHeight = Math.max(1, Math.round(h) - 8);
                int thumbHeight = Math.min(trackHeight, Math.max(16,
                        Math.round(trackHeight * h / body.contentHeight())));
                int thumbY = Math.round(y) + 4 + Math.round((trackHeight - thumbHeight) * scroll / (float) maxScroll());
                UiShapes.roundedRect(g, Math.round(x + w) + 2, thumbY, 2, thumbHeight, 1, mutedColor);
            }
        }

        @Override
        public boolean dispatchClick(double mouseX, double mouseY, int button) {
            return contains(mouseX, mouseY) && body.dispatchClick(mouseX, mouseY, button);
        }

        private final class ScrollBody extends com.xybakaqaq.flowing.render.ui.Component {
            ScrollBody() {
                dir(Axis.ROW);
                align(Align.START);
                gap(6);
            }

            float contentHeight() {
                return measuredH;
            }

            @Override
            public void arrange(float x, float y, float w, float h) {
                super.arrange(Math.round(x), Math.round(y) - scroll, Math.round(w), Math.round(h));
            }
        }
    }

    // ---------- rows ----------

    private abstract class Row extends com.xybakaqaq.flowing.render.ui.Component {
        final Anim hover = new Anim(0);
        private float hoverTime;

        Row(float height) {
            height(height);
        }

        @Override
        public void arrange(float x, float y, float w, float h) {
            super.arrange(Math.round(x), Math.round(y), Math.round(w), Math.round(h));
        }

        @Override
        public void draw(GuiGraphics g) {
            if (settingsPane == null || settingsPane.intersects(y, y + h)) super.draw(g);
        }

        @Override
        protected void onUpdate(float dt, double mouseX, double mouseY) {
            boolean inside = contains(mouseX, mouseY);
            hoverTime = inside ? hoverTime + dt : 0;
            hover.set(inside ? 1f : 0f);
            hover.update(dt);
        }

        void hint(GuiGraphics g, String text) {
            if (hoverTime >= 0.4f && isSettingsHover(this) && activeSlider == null && activeColor == null) {
                tooltip(g, text, renderMouseX, renderMouseY);
            }
        }

        void drawHover(GuiGraphics g) {
            if (hover.value() > 0.01f) {
                UiShapes.roundedRect(g, x, y + 1, w, h - 2, 2f,
                        alpha(hoverColor, hover.value()));
            }
        }
    }

    private final class ModuleRow extends Row {
        private static final int SWITCH_WIDTH = 22;
        private final Module module;
        private final ModuleFeedback feedback;

        ModuleRow(Module module) {
            super(24);
            this.module = module;
            feedback = moduleFeedback.computeIfAbsent(module, ModuleFeedback::new);
        }

        @Override
        protected void onUpdate(float dt, double mouseX, double mouseY) {
            super.onUpdate(dt, mouseX, mouseY);
            feedback.update(module, dt);
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            boolean enabled = module.isEnabled();
            boolean selected = selectedModule == module;
            float progress = feedback.enabled.value();
            float pulse = feedback.pulse.value();
            int changedColor = enabled ? accentColor : 0xFFE0AB7D;
            int surface = selected ? selectedColor : cardColor;
            UiShapes.roundedRect(g, x, y, w, h, 3,
                    UiShapes.lerp(surface, hoverColor, hover.value() * 0.45f));
            if (pulse > 0.01f) {
                UiShapes.roundedRect(g, x, y, w, h, 3, alpha(changedColor, pulse * 0.24f));
            }
            UiShapes.thinOutline(g, x, y, w, h, 3, UiShapes.lerp(edgeColor, changedColor, pulse));
            if (selected) UiShapes.roundedRect(g, x + 2, y + 6, 2, h - 12, 1, accentColor);

            int switchX = Math.round(x + w - SWITCH_WIDTH - 7);
            int switchY = Math.round(y + (h - 10) / 2);
            int statusWidth = Math.max(font.width("On"), font.width("Off"));
            float nameWidth = switchX - 6 - statusWidth - (x + 10) - 8;
            drawText(g, fitText(module.getName(), Math.max(0, Math.round(nameWidth))),
                    x + 10, y, h, enabled ? textColor : subtextColor);
            drawTextRight(g, enabled ? "On" : "Off", switchX - 6, y, h,
                    UiShapes.lerp(enabled ? accentColor : mutedColor, changedColor, pulse));
            int track = UiShapes.lerp(ClientSettings.getInstance().surfaceColor(0xFF1C2B3A),
                    accentColor, progress);
            UiShapes.roundedRect(g, switchX, switchY, SWITCH_WIDTH, 10, 5, track);
            UiShapes.thinOutline(g, switchX, switchY, SWITCH_WIDTH, 10, 5,
                    UiShapes.lerp(edgeColor, changedColor, Math.max(progress * 0.65f, pulse)));
            float knobX = switchX + 1 + (SWITCH_WIDTH - 10) * progress;
            UiShapes.roundedRect(g, knobX, switchY + 1, 8, 8, 4,
                    UiShapes.lerp(subtextColor, ClientSettings.getInstance().accentTextColor(), progress));
            hint(g, module.getDescription() + "\nRight click to " + (enabled ? "disable." : "enable."));
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button == GLFW.GLFW_MOUSE_BUTTON_RIGHT
                    || button == GLFW.GLFW_MOUSE_BUTTON_LEFT && mouseX >= x + w - SWITCH_WIDTH - 9) {
                toggleModule(module);
                return true;
            }
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
                selectModule(module);
                return true;
            }
            return false;
        }
    }

    private final class SectionRow extends Row {
        private final String label;

        SectionRow(String label) {
            super(18);
            this.label = label;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawText(g, fitText(label.toUpperCase(Locale.ROOT), Math.round(w - 12)), x + 6, y, h, mutedColor);
        }
    }

    private final class GroupRow extends Row {
        private final Object owner;
        private final String group;

        GroupRow(Object owner, String group) {
            super(18);
            this.owner = owner;
            this.group = group;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            boolean open = !COLLAPSED_GROUPS.getOrDefault(owner, Set.of()).contains(group);
            drawText(g, fitText(group.toUpperCase(Locale.ROOT), Math.round(w - 26)), x + 6, y, h, subtextColor);
            drawTextRight(g, open ? "-" : "+", x + w - 6, y, h, mutedColor);
            hint(g, group + (open ? "\nClick to collapse." : "\nClick to expand."));
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            Set<String> collapsed = COLLAPSED_GROUPS.computeIfAbsent(owner, key -> new HashSet<>());
            if (!collapsed.remove(group)) {
                collapsed.add(group);
            }
            rebuild();
            return true;
        }
    }

    private final class BooleanRow extends Row {
        private final BooleanSetting setting;

        BooleanRow(BooleanSetting setting) {
            super(ROW_H);
            this.setting = setting;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            drawText(g, fitText(setting.getName(), Math.round(w - 28)), x + 6, y, h, subtextColor);
            int sx = Math.round(x + w - 16);
            int sy = Math.round(y + (h - 10) / 2f);
            drawCheckbox(g, sx, sy, setting.isEnabled());
            hint(g, setting.getName() + (setting.isEnabled() ? ": On" : ": Off"));
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            setting.toggle();
            rebuild();
            return true;
        }
    }

    private final class ModeRow extends Row {
        private final ModeSetting setting;

        ModeRow(ModeSetting setting) {
            super(ROW_H);
            this.setting = setting;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            int boxWidth = Math.max(38, Math.min(84, Math.round(w * 0.46f)));
            int boxX = Math.round(x + w - boxWidth - 6);
            int boxY = Math.round(y + (h - 16) / 2f);
            boolean open = expandedMode == setting;
            UiShapes.roundedRect(g, boxX, boxY, boxWidth, 16, 2, open ? selectedColor : sidebarColor);
            UiShapes.thinOutline(g, boxX, boxY, boxWidth, 16, 2, open ? accentColor : edgeColor);
            drawText(g, fitText(setting.getName(), Math.round(boxX - x - 10)), x + 6, y, h, subtextColor);
            drawText(g, fitText(setting.getDisplayName(setting.getValue()), boxWidth - 18), boxX + 5, y, h, textColor);
            int cx = boxX + boxWidth - 9;
            int cy = Math.round(y + h / 2f);
            float edgeY = cy + (open ? 1 : -1);
            float tipY = cy + (open ? -1 : 1);
            float stroke = Math.max(0.65f, UiShapes.lineThickness(g));
            UiShapes.line(g, cx - 0.5f, edgeY, cx + 1.5f, tipY, stroke, mutedColor);
            UiShapes.line(g, cx + 1.5f, tipY, cx + 3.5f, edgeY, stroke, mutedColor);
            hint(g, setting.getName() + ": " + setting.getDisplayName(setting.getValue())
                    + "\nLeft click to cycle. Right click to choose from the list.");
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button == 1) {
                if (!setting.getModes().isEmpty()) {
                    activeSlider = null;
                    activeColor = null;
                    binding = null;
                    expandedMode = expandedMode == setting ? null : setting;
                    activeModeIndex = Math.max(0, setting.getModes().indexOf(setting.getValue()));
                    rebuild();
                    revealModeChoice();
                }
                return true;
            }
            if (button != 0 || setting.getModes().isEmpty()) {
                return false;
            }
            setting.cycle();
            expandedMode = null;
            rebuild();
            return true;
        }
    }

    private final class ModeOptionRow extends Row {
        private final ModeSetting setting;
        private final String mode;
        private final int index;

        ModeOptionRow(ModeSetting setting, String mode, int index) {
            super(ROW_H);
            this.setting = setting;
            this.mode = mode;
            this.index = index;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            boolean selected = setting.is(mode);
            drawHover(g);
            if (selected) {
                UiShapes.roundedRect(g, x + 4, y + 1, w - 8, h - 2, 2f, selectedColor);
                UiShapes.line(g, x + 7, y + 6, x + 7, y + h - 6, 0.7f, accentColor);
            }
            if (!selected && index == activeModeIndex && hover.value() <= 0.01f) {
                UiShapes.roundedRect(g, x + 4, y + 1, w - 8, h - 2, 2f, hoverColor);
            }
            drawText(g, fitText(setting.getDisplayName(mode), Math.round(w - 24)), x + 14, y, h, selected ? accentColor : subtextColor);
            hint(g, setting.getDisplayName(mode).equals(mode) ? mode : setting.getDisplayName(mode) + "\n" + mode);
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button == 0) {
                select();
            } else if (button == 1) {
                expandedMode = null;
                rebuild();
            } else {
                return false;
            }
            return true;
        }

        float top() {
            return y;
        }

        float bottom() {
            return y + h;
        }

        void select() {
            setting.setValue(mode);
            expandedMode = null;
            rebuild();
        }
    }

    private final class NumberRow extends Row {
        private final NumberSetting setting;

        NumberRow(NumberSetting setting) {
            super(28);
            this.setting = setting;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            String value = String.format(Locale.ROOT, "%.2f", setting.getValue()).replaceAll("\\.?0+$", "");
            int labelWidth = Math.round(w - 18) - font.width(value);
            drawText(g, fitText(setting.getName(), labelWidth), x + 6, y, 18, subtextColor);
            drawTextRight(g, value, x + w - 6, y, 18, textColor);

            double range = setting.getMax() - setting.getMin();
            float frac = range == 0 ? 0f : (float) ((setting.getValue() - setting.getMin()) / range);
            frac = Math.clamp(frac, 0f, 1f);
            int tx = Math.round(x + 6);
            int tw = Math.max(1, Math.round(w - 12));
            int ty = Math.round(y + h - 7);
            UiShapes.line(g, tx, ty + 1, tx + tw, ty + 1, 0.8f, edgeColor);
            if (frac > 0f) {
                UiShapes.line(g, tx, ty + 1, tx + tw * frac, ty + 1, 0.8f, accentColor);
            }
            int knobX = tx + Math.round(tw * frac);
            UiShapes.roundedShadow(g, knobX - 2.5f, ty - 1.5f, 5, 5, 2.5f, 1.5f, alpha(accentColor, 0.31f));
            UiShapes.roundedRect(g, knobX - 2.5f, ty - 1.5f, 5, 5, 2.5f, accentColor);
            UiShapes.thinOutline(g, knobX - 2.5f, ty - 1.5f, 5, 5, 2.5f,
                    UiShapes.lerp(accentColor, 0xFFFFFFFF, 0.3f));
            hint(g, setting.getName() + ": " + value);
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            activeSlider = this;
            applyAt(mouseX);
            return true;
        }

        void applyAt(double mx) {
            double frac = (mx - (x + 6)) / Math.max(1.0, w - 12.0);
            frac = Math.clamp(frac, 0.0, 1.0);
            setting.setNumber(setting.getMin() + frac * (setting.getMax() - setting.getMin()));
        }
    }

    /** A color setting: name + a swatch on the right; click toggles the picker below it. */
    private final class ColorRow extends Row {
        private final ColorSetting setting;

        ColorRow(ColorSetting setting) {
            super(ROW_H);
            this.setting = setting;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            drawText(g, fitText(setting.getName(), Math.round(w - 30)), x + 6, y, h, subtextColor);
            int sx = Math.round(x + w - 18);
            int sy = Math.round(y + (h - 12) / 2f);
            UiShapes.roundedRect(g, sx, sy, 12, 12, 2, edgeColor);
            UiShapes.roundedRect(g, sx + 1, sy + 1, 10, 10, 1,
                    0xFF000000 | (setting.getColor() & 0xFFFFFF));
            hint(g, setting.getName() + "\nClick to edit the color.");
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            boolean opening = !OPEN_COLORS.remove(setting);
            if (opening) {
                OPEN_COLORS.add(setting);
            }
            rebuild();
            if (opening && settingsPane != null) settingsPane.reveal(y + h, y + h + 72);
            return true;
        }
    }

    /** The expanded color picker: a saturation/value square + a hue strip, both drag-to-pick. */
    private final class ColorPickerRow extends Row {
        private final ColorSetting setting;
        private final PickerColor color;
        private boolean dragHue;

        ColorPickerRow(ColorSetting setting) {
            super(72);
            this.setting = setting;
            color = pickerColors.computeIfAbsent(setting, value -> new PickerColor(value.getColor()));
            color.sync(setting.getColor());
        }

        private float sqX() {
            return x + 6;
        }

        private float sqY() {
            return y + 5;
        }

        private float sqW() {
            return Math.max(1, w - 12);
        }

        private float sqH() {
            return 44;
        }

        private float hueY() {
            return sqY() + sqH() + 8;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            color.sync(setting.getColor());
            float[] hsv = color.hsv;
            int left = Math.round(sqX());
            int top = Math.round(sqY());
            int right = Math.round(sqX() + sqW());
            int bottom = Math.round(sqY() + sqH());
            UiShapes.colorSquare(g, left, top, right - left, bottom - top, 1, hsv[0]);
            UiShapes.thinOutline(g, left, top, right - left, bottom - top, 1, 0x40FFFFFF);
            UiShapes.hueStrip(g, left, hueY(), right - left, 7, 1);
            float inset = Math.min(4f, sqW() * 0.5f);
            int mx = Math.round(Math.clamp(sqX() + hsv[1] * sqW(), sqX() + inset, sqX() + sqW() - inset));
            int my = Math.round(Math.clamp(sqY() + (1f - hsv[2]) * sqH(), sqY() + 4, sqY() + sqH() - 4));
            UiShapes.thinOutline(g, mx - 4, my - 4, 8f, 8f, 4f, 0xB0000000);
            UiShapes.thinOutline(g, mx - 3, my - 3, 6f, 6f, 3f, textColor);
            float hueInset = Math.min(2f, sqW() * 0.5f);
            int hx = Math.round(Math.clamp(sqX() + hsv[0] * sqW(), sqX() + hueInset, sqX() + sqW() - hueInset));
            int hueTop = Math.round(hueY()) - 1;
            UiShapes.roundedRect(g, hx - 2, hueTop, 4, 9, 2, sidebarColor);
            UiShapes.thinOutline(g, hx - 2, hueTop, 4, 9, 2, textColor);
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            dragHue = mouseY >= hueY() - 2;
            activeColor = this;
            applyAt(mouseX, mouseY);
            return true;
        }

        void applyAt(double mx, double my) {
            color.sync(setting.getColor());
            float[] hsv = color.hsv;
            if (dragHue) {
                hsv[0] = clamp01((float) ((mx - sqX()) / sqW()));
            } else {
                hsv[1] = clamp01((float) ((mx - sqX()) / sqW()));
                hsv[2] = 1f - clamp01((float) ((my - sqY()) / sqH()));
            }
            setting.setColor(0xFF000000 | hsvToRgb(hsv[0], hsv[1], hsv[2]));
            color.rgb = setting.getColor();
        }
    }

    private final class StringRow extends Row {
        private final StringSetting setting;
        private final EditBox editor;

        StringRow(StringSetting setting) {
            super(36);
            this.setting = setting;
            editor = new EditBox(font, 0, 0, 80, 12,
                    Component.literal(setting.getName()));
            editor.setBordered(false);
            editor.setTextShadow(false);
            editor.setTextColor(textColor);
            editor.setFormatter((value, cursor) -> Nickname.originalSequence(
                    FormattedCharSequence.forward(value, Style.EMPTY)));
            editor.setMaxLength(setting.getMaxLength() * 2);
            editor.setFilter(setting::isValid);
            Nickname.renderOriginalText(() -> editor.setValue(setting.getValue()));
            editor.setResponder(setting::setValue);
            editor.setHint(Component.literal("Enter text"));
        }

        @Override
        protected void onUpdate(float dt, double mouseX, double mouseY) {
            super.onUpdate(dt, mouseX, mouseY);
            if (!editor.isFocused() && !editor.getValue().equals(setting.getValue())) {
                Nickname.renderOriginalText(() -> editor.setValue(setting.getValue()));
            }
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            drawText(g, fitText(setting.getName(), Math.round(w - 12)), x + 6, y, 14, subtextColor);
            UiShapes.roundedRect(g, x + 6, y + 16, w - 12, 18f, 2f, sidebarColor);
            UiShapes.thinOutline(g, x + 6, y + 16, w - 12, 18f, 2f,
                    editor.isFocused() ? accentColor : edgeColor);
            Nickname.renderOriginalText(() -> {
                editor.setTextColor(textColor);
                editor.setX(Math.round(x + 10));
                editor.setY(Math.round(y + 21));
                editor.setWidth(Math.max(1, Math.round(w - 20)));
                editor.render(g, renderMouseX, renderMouseY, renderPartialTick);
            });
            if (!editor.isFocused()) hint(g, setting.getName());
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            clearTextEdit();
            binding = null;
            activeSlider = null;
            activeColor = null;
            activeText = this;
            Nickname.withOriginalText(() -> editor.mouseClicked(mouseX, mouseY, button));
            editor.setFocused(true);
            return true;
        }
    }

    private final class BindRow extends Row {
        private final Module module;

        BindRow(Module module) {
            super(ROW_H);
            this.module = module;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            drawText(g, "Bind", x + 6, y, h, mutedColor);
            int modeWidth = modeChipWidth();
            int available = Math.max(18, Math.round(w) - 42 - modeWidth - (modeWidth > 0 ? 4 : 0));
            String key = fitText(binding == module ? "Press key" : keyName(module.getKey()), available - 10);
            int chipWidth = Math.max(18, font.width(key) + 10);
            int chipX = Math.round(x + w - 6) - modeWidth - (modeWidth > 0 ? 4 : 0) - chipWidth;
            int chipY = Math.round(y + (h - 16) / 2f);
            UiShapes.roundedRect(g, chipX, chipY, chipWidth, 16, 2,
                    binding == module ? selectedColor : sidebarColor);
            UiShapes.thinOutline(g, chipX, chipY, chipWidth, 16, 2,
                    binding == module ? accentColor : edgeColor);
            drawText(g, key, chipX + 5, y, h, binding == module ? accentColor : subtextColor);
            if (module.supportsHoldBinding()) {
                int modeX = modeChipX();
                UiShapes.roundedRect(g, modeX, chipY, modeWidth, 16, 2, sidebarColor);
                UiShapes.thinOutline(g, modeX, chipY, modeWidth, 16, 2, edgeColor);
                String mode = module.getBindMode() == Module.BindMode.HOLD ? "Hold" : "Toggle";
                drawText(g, fitText(mode, modeWidth - 10), modeX + 5, y, h, accentColor);
            }
            if (module.supportsHoldBinding() && renderMouseX >= modeChipX()) {
                hint(g, (module.getBindMode() == Module.BindMode.HOLD
                        ? "Hold: active while held; release to disable."
                        : "Toggle: press once to enable, again to disable.")
                        + "\nClick this box to switch the binding mode.");
            } else {
                hint(g, "Key: " + keyName(module.getKey())
                        + "\nClick to bind a key. Press Escape to clear it."
                        + (module.supportsHoldBinding() ? "" : "\nThis action supports Toggle only."));
            }
        }

        private int modeChipWidth() {
            return module.supportsHoldBinding() ? font.width("Toggle") + 10 : 0;
        }

        private int modeChipX() {
            return Math.round(x + w - 6) - modeChipWidth();
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) return false;
            if (module.supportsHoldBinding() && mouseX >= modeChipX()
                    && mouseX < x + w - 6 && mouseY >= y + 2 && mouseY < y + h - 2) {
                binding = null;
                module.setBindMode(module.getBindMode() == Module.BindMode.TOGGLE
                        ? Module.BindMode.HOLD : Module.BindMode.TOGGLE);
            } else {
                activeSlider = null;
                activeColor = null;
                binding = module;
            }
            return true;
        }
    }

    // ---------- helpers ----------

    private String fitText(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }
        int ellipsisWidth = font.width("…");
        return maxWidth < ellipsisWidth ? "" : font.plainSubstrByWidth(text, maxWidth - ellipsisWidth) + "…";
    }

    private void drawText(GuiGraphics g, String text, float x, float y, float h, int color) {
        g.drawString(font, text, Math.round(x), Math.round(y + (h - font.lineHeight) / 2f), color, false);
    }

    private void drawTextRight(GuiGraphics g, String text, float right, float y, float h, int color) {
        drawText(g, text, right - font.width(text), y, h, color);
    }

    private static int alpha(int color, float factor) {
        int a = Math.round((color >>> 24) * Math.clamp(factor, 0f, 1f));
        return (a << 24) | (color & 0xFFFFFF);
    }

    private static float clamp01(float v) {
        return Math.clamp(v, 0f, 1f);
    }

    /** HSV (each 0..1) to packed RGB (0xRRGGBB). */
    private static int hsvToRgb(float h, float s, float v) {
        h = (h % 1f + 1f) % 1f;
        int i = (int) (h * 6f) % 6;
        float f = h * 6f - (int) (h * 6f);
        float p = v * (1f - s);
        float q = v * (1f - f * s);
        float t = v * (1f - (1f - f) * s);
        float r;
        float g;
        float b;
        switch (i) {
            case 0 -> { r = v; g = t; b = p; }
            case 1 -> { r = q; g = v; b = p; }
            case 2 -> { r = p; g = v; b = t; }
            case 3 -> { r = p; g = q; b = v; }
            case 4 -> { r = t; g = p; b = v; }
            default -> { r = v; g = p; b = q; }
        }
        return (Math.round(r * 255f) << 16) | (Math.round(g * 255f) << 8) | Math.round(b * 255f);
    }

    /** Packed ARGB to HSV components {h, s, v}, each 0..1. */
    private static float[] rgbToHsv(int argb) {
        float r = ((argb >> 16) & 0xFF) / 255f;
        float g = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float d = max - min;
        float h = 0f;
        if (d != 0f) {
            if (max == r) {
                h = ((g - b) / d) % 6f;
            } else if (max == g) {
                h = (b - r) / d + 2f;
            } else {
                h = (r - g) / d + 4f;
            }
            h /= 6f;
            if (h < 0f) {
                h += 1f;
            }
        }
        return new float[] {h, max == 0f ? 0f : d / max, max};
    }

    private static String keyName(int key) {
        if (key == GLFW.GLFW_KEY_UNKNOWN) {
            return "None";
        }
        String name = GLFW.glfwGetKeyName(key, 0);
        if (name != null) {
            return name.toUpperCase(Locale.ROOT);
        }
        return switch (key) {
            case GLFW.GLFW_KEY_RIGHT_SHIFT -> "RSHIFT";
            case GLFW.GLFW_KEY_LEFT_SHIFT -> "LSHIFT";
            case GLFW.GLFW_KEY_RIGHT_CONTROL -> "RCTRL";
            case GLFW.GLFW_KEY_LEFT_CONTROL -> "LCTRL";
            case GLFW.GLFW_KEY_RIGHT_ALT -> "RALT";
            case GLFW.GLFW_KEY_LEFT_ALT -> "LALT";
            case GLFW.GLFW_KEY_SPACE -> "SPACE";
            case GLFW.GLFW_KEY_TAB -> "TAB";
            default -> "KEY" + key;
        };
    }
}
