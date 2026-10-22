package com.xybakaqaq.flowing.modules.impl.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.render.hud.Hotbar;
import com.xybakaqaq.flowing.render.hud.Notification;

/**
 * HUD overlay module. Renders the list of enabled modules in the top-right
 * corner of the screen and controls its target card, keybind list, armor and notifications.
 * Driven from ClientEvents via RenderGuiEvent.Post after injection.
 */
public class HUD extends Module {
    private static final int MARGIN = 4;
    private static final int LINE_SPACING = 2;
    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final int BACKGROUND_COLOR = 0x90000000;

    private final BooleanSetting arrayList = addSetting(new BooleanSetting("ArrayList", true));
    private final ModeSetting hotbar = addSetting(new ModeSetting("Hotbar", "Off", "Off", "Zeroday"));
    private final BooleanSetting notifications = addSetting(new BooleanSetting("Notifications", true));
    private final BooleanSetting targetHud = addSetting(new BooleanSetting("TargetHUD", true));
    private final BooleanSetting keyList = addSetting(new BooleanSetting("KeyList", true));
    private final BooleanSetting armorHud = addSetting(new BooleanSetting("ArmorHUD", true));
    private final BooleanSetting scoreboard = addSetting(new BooleanSetting("Scoreboard", true));
    private final BooleanSetting potionHud = addSetting(new BooleanSetting("PotionHUD", true));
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
        super("HUD", "Shows module list, target card, keybinds, armor, effects, scoreboard and notifications", Category.RENDER);
        setEnabled(true); // enabled by default
    }

    public void render(GuiGraphics guiGraphics) {
        if (!isEnabled() || !showsArrayList() || mc.options.hideGui || mc.player == null) {
            return;
        }

        Font font = ClientSettings.getInstance().font();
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
            if (background()) {
                guiGraphics.fill(rightEdge - entry.width - 2, y - 1, rightEdge + 2,
                        y + font.lineHeight + 1, BACKGROUND_COLOR);
            }
            guiGraphics.drawString(font, entry.name, rightEdge - entry.width, y, TEXT_COLOR);
            y += font.lineHeight + LINE_SPACING;
        }
    }

    public boolean showsArrayList() {
        return arrayList.isEnabled();
    }

    public boolean showsNotifications() {
        return notifications.isEnabled();
    }

    public boolean showsTargetHud() {
        return targetHud.isEnabled();
    }

    public boolean showsKeyList() {
        return keyList.isEnabled();
    }

    public boolean showsArmorHud() {
        return armorHud.isEnabled();
    }

    public boolean showsScoreboard() {
        return scoreboard.isEnabled();
    }

    public boolean showsPotionHud() {
        return potionHud.isEnabled();
    }

    public boolean showsZerodayHotbar() {
        return hotbar.is("Zeroday");
    }

    public boolean background() {
        return ClientSettings.getInstance().background();
    }

    public float blurStrength() {
        return ClientSettings.getInstance().blurStrength();
    }

    @Override
    protected void onDisable() {
        Notification.clear();
        Hotbar.clear();
    }
}
