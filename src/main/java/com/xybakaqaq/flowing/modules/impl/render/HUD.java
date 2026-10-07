package com.xybakaqaq.flowing.modules.impl.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.render.hud.Notification;

/**
 * HUD overlay module. Renders the list of enabled modules in the top-right
 * corner of the screen and controls its target card and notifications.
 * Driven from ClientEvents via RenderGuiEvent.Post after injection.
 */
public class HUD extends Module {
    private static final int MARGIN = 4;
    private static final int LINE_SPACING = 2;
    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final int BACKGROUND_COLOR = 0x90000000;

    private final BooleanSetting background = addSetting(new BooleanSetting("Background", true));
    private final BooleanSetting notifications = addSetting(new BooleanSetting("Notifications", true));
    private final NumberSetting blurStrength = addSetting(new NumberSetting("BlurStrength", 2.0, 0.0, 10.0, 0.5));
    private final BooleanSetting targetHud = addSetting(new BooleanSetting("TargetHUD", true));
    private final NumberSetting targetDistance = addSetting(new NumberSetting("TargetDistance", 6.0, 1.0, 10.0, 1.0));
    private static final Comparator<Entry> WIDTH_ORDER = Comparator.comparingInt((Entry entry) -> entry.width).reversed();
    private final List<Entry> entries = new ArrayList<>();
    private final List<Entry> enabledEntries = new ArrayList<>();
    private static final class Entry {
        final Module module;
        final String name;
        int width;
        boolean enabled;

        Entry(Module module) {
            this.module = module;
            this.name = module.getName();
        }
    }

    public HUD() {
        super("HUD", "Shows module list, target card and notifications", Category.RENDER);
        blurStrength.visibleWhen(() -> targetHud.isEnabled() || notifications.isEnabled());
        targetDistance.inGroup("TargetHUD").visibleWhen(targetHud::isEnabled);
        setEnabled(true); // enabled by default
    }

    public void render(GuiGraphics guiGraphics) {
        if (!isEnabled() || mc.options.hideGui || mc.player == null) {
            return;
        }

        Font font = mc.font;
        if (entries.isEmpty()) {
            for (Module module : ModuleManager.getInstance().getModules()) entries.add(new Entry(module));
        }
        boolean layoutChanged = false;
        for (Entry entry : entries) {
            boolean enabled = entry.module.isEnabled();
            int width = enabled ? font.width(entry.name) : entry.width;
            if (entry.enabled != enabled || entry.width != width) {
                entry.enabled = enabled;
                entry.width = width;
                layoutChanged = true;
            }
        }
        if (layoutChanged) {
            enabledEntries.clear();
            for (Entry entry : entries) {
                if (entry.enabled) enabledEntries.add(entry);
            }
            // Remeasuring widths still catches resource-pack font changes.
            enabledEntries.sort(WIDTH_ORDER);
        }
        if (enabledEntries.isEmpty()) {
            return;
        }

        int rightEdge = mc.getWindow().getGuiScaledWidth() - MARGIN;
        int y = MARGIN;
        for (Entry entry : enabledEntries) {
            if (background.isEnabled()) {
                guiGraphics.fill(rightEdge - entry.width - 2, y - 1, rightEdge + 2,
                        y + font.lineHeight + 1, BACKGROUND_COLOR);
            }
            guiGraphics.drawString(font, entry.name, rightEdge - entry.width, y, TEXT_COLOR);
            y += font.lineHeight + LINE_SPACING;
        }
    }

    public boolean showsNotifications() {
        return notifications.isEnabled();
    }

    public boolean showsTargetHud() {
        return targetHud.isEnabled();
    }

    public double targetHudDistance() {
        return targetDistance.getValue();
    }

    public float blurStrength() {
        return blurStrength.getValue().floatValue();
    }

    @Override
    protected void onDisable() {
        Notification.clear();
    }
}
