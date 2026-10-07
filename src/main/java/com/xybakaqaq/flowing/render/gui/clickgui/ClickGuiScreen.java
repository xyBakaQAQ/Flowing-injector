package com.xybakaqaq.flowing.render.gui.clickgui;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import com.xybakaqaq.flowing.render.gui.ui.Anim;
import com.xybakaqaq.flowing.render.gui.ui.Text;
import com.xybakaqaq.flowing.render.gui.ui.UiScreen;
import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;

/**
 * The ClickGUI, built on the {@link com.xybakaqaq.flowing.render.gui.ui} framework: one draggable,
 * flexbox-laid-out panel per {@link Category}. Left-click a module to toggle it, right-click to
 * expand its settings and keybind row. Right-click a mode setting to choose from its full list.
 * Panel positions and expanded modules are remembered for the rest of the run.
 */
public class ClickGuiScreen extends UiScreen {
    private static final int PANEL_W = 120;
    private static final int HEADER_H = 18;
    private static final int ROW_H = 14;

    private static final int PANEL_BG = 0xE014141A;
    private static final int HEADER_BG = 0xFF22222C;
    private static final int ACCENT = 0xFFC20C0C;
    private static final int ENABLED_BG = 0x55C20C0C;
    private static final int TEXT_COLOR = 0xFFE8E8EA;
    private static final int SUBTEXT = 0xFF9A9AA2;

    /** Panel positions and expanded modules, remembered for the rest of the run. */
    private static final Map<Category, float[]> PANEL_POS = new EnumMap<>(Category.class);
    private static final Map<Category, Float> PANEL_SCROLL = new EnumMap<>(Category.class);
    private static final Set<Module> EXPANDED = new HashSet<>();

    private final Map<Category, CategoryPanel> panels = new EnumMap<>(Category.class);
    private final Map<Category, com.xybakaqaq.flowing.render.gui.ui.Component> headers = new EnumMap<>(Category.class);

    private Category dragCat;
    private double dragOffX;
    private double dragOffY;
    private NumberRow activeSlider;
    private ColorPickerRow activeColor;
    private Module binding;
    private ModeSetting expandedMode;
    private int activeModeIndex;
    private CategoryPanel modePanel;
    private final List<ModeOptionRow> modeOptions = new ArrayList<>();

    private static final Set<ColorSetting> OPEN_COLORS = new HashSet<>();
    private static final Map<Module, Set<String>> OPEN_GROUPS = new java.util.HashMap<>();

    public ClickGuiScreen() {
        super(Component.literal("ClickGUI"));
    }

    @Override
    protected com.xybakaqaq.flowing.render.gui.ui.Component build() {
        modePanel = null;
        modeOptions.clear();
        panels.clear();
        headers.clear();
        com.xybakaqaq.flowing.render.gui.ui.Component root =
                new com.xybakaqaq.flowing.render.gui.ui.Component().free().size(width, height);

        int index = 0;
        for (Category category : Category.values()) {
            List<Module> modules = ModuleManager.getInstance().getModules(category);
            if (modules.isEmpty()) {
                continue;
            }
            float[] pos = PANEL_POS.get(category);
            if (pos == null) {
                pos = new float[]{8 + index * (PANEL_W + 8), 8};
                PANEL_POS.put(category, pos);
            }
            index++;

            CategoryPanel panel = new CategoryPanel(category);
            panel.pos(pos[0], pos[1]);

            com.xybakaqaq.flowing.render.gui.ui.Component header = new Text(category.name(), TEXT_COLOR)
                    .height(HEADER_H)
                    .padding(6, 0, 0, 0);
            header.bg(HEADER_BG);
            panel.add(header);
            panel.add(panel.body);

            for (Module module : modules) {
                panel.body.add(new ModuleRow(module));
                if (EXPANDED.contains(module)) {
                    Map<String, List<Setting<?>>> groups = new LinkedHashMap<>();
                    for (Setting<?> setting : module.getSettings()) {
                        if (setting.isVisible()) {
                            groups.computeIfAbsent(setting.getGroup(), key -> new ArrayList<>()).add(setting);
                        }
                    }
                    for (var group : groups.entrySet()) {
                        if (!group.getKey().isEmpty()) {
                            panel.body.add(new GroupRow(module, group.getKey()));
                            if (!OPEN_GROUPS.getOrDefault(module, Set.of()).contains(group.getKey())) {
                                continue;
                            }
                        }
                        for (Setting<?> setting : group.getValue()) {
                            panel.body.add(rowFor(setting));
                            if (setting == expandedMode && setting instanceof ModeSetting modeSetting) {
                                modePanel = panel;
                                int modeIndex = 0;
                                for (String mode : modeSetting.getModes()) {
                                    ModeOptionRow option = new ModeOptionRow(modeSetting, mode, modeIndex++);
                                    modeOptions.add(option);
                                    panel.body.add(option);
                                }
                            }
                            if (setting instanceof ColorSetting colorSetting && OPEN_COLORS.contains(colorSetting)) {
                                panel.body.add(new ColorPickerRow(colorSetting));
                            }
                        }
                    }
                    panel.body.add(new BindRow(module));
                }
            }
            panels.put(category, panel);
            headers.put(category, header);
            root.add(panel);
        }
        if (modePanel == null) {
            expandedMode = null;
        }
        return root;
    }

    private com.xybakaqaq.flowing.render.gui.ui.Component rowFor(Setting<?> setting) {
        if (setting instanceof BooleanSetting booleanSetting) {
            return new BooleanRow(booleanSetting);
        }
        if (setting instanceof NumberSetting numberSetting) {
            return new NumberRow(numberSetting);
        }
        if (setting instanceof ModeSetting modeSetting) {
            return new ModeRow(modeSetting);
        }
        if (setting instanceof ColorSetting colorSetting) {
            return new ColorRow(colorSetting);
        }
        throw new IllegalArgumentException("No row type for " + setting.getClass());
    }

    private void rebuild() {
        root = build();
        root.measure();
        root.arrange(0, 0, width, height);
    }

    @Override
    protected int dim() {
        return 0; // keep the game visible behind the panels
    }

    @Override
    public void removed() {
        expandedMode = null;
        modePanel = null;
        modeOptions.clear();
        activeSlider = null;
        activeColor = null;
        dragCat = null;
        binding = null;
        super.removed();
    }

    // ---------- input ----------

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0) {
            for (Map.Entry<Category, com.xybakaqaq.flowing.render.gui.ui.Component> entry : headers.entrySet()) {
                if (entry.getValue().contains(mouseX, mouseY)) {
                    dragCat = entry.getKey();
                    com.xybakaqaq.flowing.render.gui.ui.Component panel = panels.get(dragCat);
                    dragOffX = mouseX - panel.posX();
                    dragOffY = mouseY - panel.posY();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (activeSlider != null) {
            activeSlider.applyAt(mouseX);
            return true;
        }
        if (activeColor != null) {
            activeColor.applyAt(mouseX, mouseY);
            return true;
        }
        if (dragCat != null) {
            float[] pos = PANEL_POS.get(dragCat);
            pos[0] = (float) (mouseX - dragOffX);
            pos[1] = (float) (mouseY - dragOffY);
            panels.get(dragCat).pos(pos[0], pos[1]);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (activeSlider != null) {
            activeSlider = null;
            rebuild();
            return true;
        }
        if (activeColor != null) {
            activeColor = null;
            return true;
        }
        if (dragCat != null) {
            dragCat = null;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        Category[] categories = Category.values();
        for (int i = categories.length - 1; i >= 0; i--) {
            CategoryPanel panel = panels.get(categories[i]);
            if (panel != null && panel.contains(mouseX, mouseY)) {
                panel.scrollBy((float) (-scrollY * ROW_H * 3));
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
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
                    if (activeModeIndex >= 0 && activeModeIndex < modeOptions.size()) {
                        modeOptions.get(activeModeIndex).select();
                    }
                    return true;
                }
                default -> { return super.keyPressed(keyCode, scanCode, modifiers); }
            }
            revealModeChoice();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    public boolean isBindingKey() {
        return binding != null;
    }

    private void revealModeChoice() {
        if (modePanel != null && activeModeIndex >= 0 && activeModeIndex < modeOptions.size()) {
            ModeOptionRow option = modeOptions.get(activeModeIndex);
            modePanel.reveal(option.top(), option.bottom());
        }
    }

    /** Settings and expanded choices share the same clipped, scrollable panel body. */
    private final class CategoryPanel extends com.xybakaqaq.flowing.render.gui.ui.Component {
        private final Category category;
        private final ScrollBody body = new ScrollBody();
        private float scroll;

        CategoryPanel(Category category) {
            this.category = category;
            dir(Axis.COLUMN);
            align(Align.STRETCH);
            width(PANEL_W);
            bg(PANEL_BG);
        }

        @Override
        public void measure() {
            super.measure();
            float availableHeight = Math.max(HEADER_H, height - Math.max(0, posY) - 8);
            measuredH = Math.min(measuredH, availableHeight);
            scroll = Math.clamp(PANEL_SCROLL.getOrDefault(category, 0f), 0f, maxScroll());
            PANEL_SCROLL.put(category, scroll);
        }

        private float maxScroll() {
            return Math.max(0f, body.contentHeight() - (measuredH - HEADER_H));
        }

        void scrollBy(float amount) {
            scroll = Math.clamp(scroll + amount, 0f, maxScroll());
            PANEL_SCROLL.put(category, scroll);
            arrange(x, y, w, h);
        }

        void reveal(float rowTop, float rowBottom) {
            float viewTop = y + HEADER_H;
            float viewBottom = y + h;
            if (rowTop < viewTop) {
                scrollBy(rowTop - viewTop);
            } else if (rowBottom > viewBottom) {
                scrollBy(rowBottom - viewBottom);
            }
        }

        @Override
        public void update(float dt, double mouseX, double mouseY) {
            children.get(0).update(dt, mouseX, mouseY);
            boolean insideBody = contains(mouseX, mouseY) && mouseY >= y + HEADER_H;
            body.update(dt, insideBody ? mouseX : -1, insideBody ? mouseY : -1);
        }

        @Override
        public void draw(GuiGraphics g) {
            drawSelf(g);
            children.get(0).draw(g);
            if (h > HEADER_H) {
                g.enableScissor(Math.round(x), Math.round(y + HEADER_H), Math.round(x + w), Math.round(y + h));
                body.draw(g);
                g.disableScissor();
            }
        }

        @Override
        public boolean dispatchClick(double mouseX, double mouseY, int button) {
            return contains(mouseX, mouseY) && mouseY >= y + HEADER_H
                    && body.dispatchClick(mouseX, mouseY, button);
        }

        private final class ScrollBody extends com.xybakaqaq.flowing.render.gui.ui.Component {
            ScrollBody() {
                dir(Axis.COLUMN);
                align(Align.STRETCH);
            }

            float contentHeight() {
                return measuredH;
            }

            @Override
            public void arrange(float x, float y, float w, float h) {
                super.arrange(x, y - scroll, w, h);
            }
        }
    }

    // ---------- rows ----------

    private abstract class Row extends com.xybakaqaq.flowing.render.gui.ui.Component {
        final Anim hover = new Anim(0);

        Row(float height) {
            height(height);
        }

        @Override
        protected void onUpdate(float dt, double mouseX, double mouseY) {
            hover.set(contains(mouseX, mouseY) ? 1f : 0f);
            hover.update(dt);
        }

        void drawHover(GuiGraphics g) {
            if (hover.value() > 0.01f) {
                g.fill(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h),
                        alpha(0x22FFFFFF, hover.value()));
            }
        }
    }

    private final class ModuleRow extends Row {
        private final Module module;
        private final Anim on;

        ModuleRow(Module module) {
            super(ROW_H);
            this.module = module;
            this.on = new Anim(module.isEnabled() ? 1f : 0f);
        }

        @Override
        protected void onUpdate(float dt, double mouseX, double mouseY) {
            super.onUpdate(dt, mouseX, mouseY);
            on.set(module.isEnabled() ? 1f : 0f);
            on.update(dt);
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            if (on.value() > 0.01f) {
                g.fill(Math.round(x), Math.round(y), Math.round(x + w), Math.round(y + h),
                        alpha(ENABLED_BG, on.value()));
                g.fill(Math.round(x), Math.round(y), Math.round(x + 2), Math.round(y + h),
                        alpha(ACCENT, on.value()));
            }
            drawText(g, module.getName(), x + 6, y, h, lerp(SUBTEXT, TEXT_COLOR, on.value()));
            if (!module.getSettings().isEmpty()) {
                drawTextRight(g, EXPANDED.contains(module) ? "-" : "+", x + w - 6, y, h, SUBTEXT);
            }
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button == 0) {
                module.toggle();
                if (module.getSettings().contains(expandedMode)) {
                    expandedMode = null;
                }
                rebuild();
            } else if (button == 1) {
                if (!EXPANDED.remove(module)) {
                    EXPANDED.add(module);
                }
                rebuild();
            } else {
                return false;
            }
            return true;
        }
    }

    private final class GroupRow extends Row {
        private final Module module;
        private final String group;

        GroupRow(Module module, String group) {
            super(ROW_H);
            this.module = module;
            this.group = group;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            boolean open = OPEN_GROUPS.getOrDefault(module, Set.of()).contains(group);
            drawText(g, (open ? "- " : "+ ") + group, x + 6, y, h, TEXT_COLOR);
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            Set<String> open = OPEN_GROUPS.computeIfAbsent(module, key -> new HashSet<>());
            if (!open.remove(group)) {
                open.add(group);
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
            drawText(g, setting.getName(), x + 12, y, h, SUBTEXT);
            drawTextRight(g, setting.isEnabled() ? "ON" : "OFF", x + w - 6, y, h,
                    setting.isEnabled() ? ACCENT : SUBTEXT);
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
            net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
            String value = fitText(setting.getValue(), Math.round(w / 2f - 12));
            float valueRight = x + w - 6;
            int labelWidth = Math.round(valueRight - font.width(value) - (x + 12) - 6);
            drawText(g, fitText(setting.getName(), labelWidth), x + 12, y, h, SUBTEXT);
            drawTextRight(g, value, valueRight, y, h, ACCENT);
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button == 1) {
                if (!setting.getModes().isEmpty()) {
                    activeSlider = null;
                    activeColor = null;
                    dragCat = null;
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
            if (selected) {
                g.fill(Math.round(x + 8), Math.round(y), Math.round(x + w), Math.round(y + h), ENABLED_BG);
                g.fill(Math.round(x + 8), Math.round(y), Math.round(x + 10), Math.round(y + h), ACCENT);
            }
            drawHover(g);
            if (index == activeModeIndex && hover.value() <= 0.01f) {
                g.fill(Math.round(x + 10), Math.round(y), Math.round(x + w), Math.round(y + h), 0x11FFFFFF);
            }
            drawText(g, fitText(mode, Math.round(w - 24)), x + 18, y, h, selected ? ACCENT : TEXT_COLOR);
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
            super(ROW_H + 5);
            this.setting = setting;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            drawHover(g);
            String value = String.format(Locale.ROOT, "%.2f", setting.getValue());
            drawText(g, setting.getName(), x + 12, y, h - 4, SUBTEXT);
            drawTextRight(g, value, x + w - 6, y, h - 4, ACCENT);

            double range = setting.getMax() - setting.getMin();
            float frac = range == 0 ? 0f : (float) ((setting.getValue() - setting.getMin()) / range);
            frac = Math.clamp(frac, 0f, 1f);
            int tx = Math.round(x) + 8;
            int tw = Math.round(w) - 16;
            int ty = Math.round(y + h) - 4;
            g.fill(tx, ty, tx + tw, ty + 2, 0x33FFFFFF);
            g.fill(tx, ty, tx + Math.max(1, Math.round(tw * frac)), ty + 2, ACCENT);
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
            double frac = (mx - (x + 8)) / (w - 16.0);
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
            drawText(g, setting.getName(), x + 12, y, h, SUBTEXT);
            int sw = 16;
            int sh = 8;
            int sx = Math.round(x + w) - 8 - sw;
            int sy = Math.round(y) + (Math.round(h) - sh) / 2;
            g.fill(sx - 1, sy - 1, sx + sw + 1, sy + sh + 1, 0xFF101014);
            g.fill(sx, sy, sx + sw, sy + sh, 0xFF000000 | (setting.getColor() & 0xFFFFFF));
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            if (!OPEN_COLORS.remove(setting)) {
                OPEN_COLORS.add(setting);
            }
            rebuild();
            return true;
        }
    }

    /** The expanded color picker: a saturation/value square + a hue strip, both drag-to-pick. */
    private final class ColorPickerRow extends Row {
        private static final int CELL = 4;

        private final ColorSetting setting;
        private boolean dragHue;

        ColorPickerRow(ColorSetting setting) {
            super(64);
            this.setting = setting;
        }

        private float sqX() {
            return x + 8;
        }

        private float sqY() {
            return y + 4;
        }

        private float sqW() {
            return w - 16;
        }

        private float sqH() {
            return 40;
        }

        private float hueY() {
            return sqY() + sqH() + 6;
        }

        @Override
        protected void drawSelf(GuiGraphics g) {
            float[] hsv = rgbToHsv(setting.getColor());
            // saturation/value square, approximated with small solid cells
            for (int cx = 0; cx < sqW(); cx += CELL) {
                for (int cy = 0; cy < sqH(); cy += CELL) {
                    int color = hsvToRgb(hsv[0], cx / sqW(), 1f - cy / sqH());
                    g.fill(Math.round(sqX() + cx), Math.round(sqY() + cy),
                            Math.round(sqX() + cx + CELL), Math.round(sqY() + cy + CELL), 0xFF000000 | color);
                }
            }
            // hue strip, one solid column per 2 px
            for (int i = 0; i < sqW(); i += 2) {
                int color = hsvToRgb(i / sqW(), 1f, 1f);
                g.fill(Math.round(sqX() + i), Math.round(hueY()), Math.round(sqX() + i + 2),
                        Math.round(hueY() + 8), 0xFF000000 | color);
            }
            // markers
            int mx = Math.round(sqX() + hsv[1] * sqW());
            int my = Math.round(sqY() + (1f - hsv[2]) * sqH());
            g.fill(mx - 2, my - 1, mx + 2, my + 1, 0xFFFFFFFF);
            g.fill(mx - 1, my - 2, mx + 1, my + 2, 0xFFFFFFFF);
            int hx = Math.round(sqX() + hsv[0] * sqW());
            g.fill(hx - 1, Math.round(hueY()) - 1, hx + 1, Math.round(hueY() + 8) + 1, 0xFFFFFFFF);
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
            float[] hsv = rgbToHsv(setting.getColor());
            if (dragHue) {
                hsv[0] = clamp01((float) ((mx - sqX()) / sqW()));
            } else {
                hsv[1] = clamp01((float) ((mx - sqX()) / sqW()));
                hsv[2] = 1f - clamp01((float) ((my - sqY()) / sqH()));
            }
            setting.setColor(0xFF000000 | hsvToRgb(hsv[0], hsv[1], hsv[2]));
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
            drawText(g, "Bind", x + 12, y, h, SUBTEXT);
            String key = binding == module ? "..." : keyName(module.getKey());
            drawTextRight(g, key, x + w - 6, y, h, TEXT_COLOR);
        }

        @Override
        protected boolean onClick(double mouseX, double mouseY, int button) {
            if (button != 0) {
                return false;
            }
            binding = module;
            return true;
        }
    }

    // ---------- helpers ----------

    private static String fitText(String text, int maxWidth) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        if (font.width(text) <= maxWidth) {
            return text;
        }
        int ellipsisWidth = font.width("...");
        return maxWidth < ellipsisWidth ? "" : font.plainSubstrByWidth(text, maxWidth - ellipsisWidth) + "...";
    }

    private static void drawText(GuiGraphics g, String text, float x, float y, float h, int color) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        g.drawString(font, text, Math.round(x), Math.round(y + (h - font.lineHeight) / 2f), color);
    }

    private static void drawTextRight(GuiGraphics g, String text, float right, float y, float h, int color) {
        net.minecraft.client.gui.Font font = Minecraft.getInstance().font;
        drawText(g, text, right - font.width(text), y, h, color);
    }

    private static int alpha(int color, float factor) {
        int a = Math.round((color >>> 24) * Math.clamp(factor, 0f, 1f));
        return (a << 24) | (color & 0xFFFFFF);
    }

    private static int lerp(int from, int to, float t) {
        t = Math.clamp(t, 0f, 1f);
        int a = lerpChannel(from, to, t, 24);
        int r = lerpChannel(from, to, t, 16);
        int g = lerpChannel(from, to, t, 8);
        int b = lerpChannel(from, to, t, 0);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int lerpChannel(int from, int to, float t, int shift) {
        int f = (from >>> shift) & 0xFF;
        int tt = (to >>> shift) & 0xFF;
        return Math.round(f + (tt - f) * t);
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
