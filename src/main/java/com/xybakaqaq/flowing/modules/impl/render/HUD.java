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
import com.xybakaqaq.flowing.utils.RenderUtils;
import com.xybakaqaq.flowing.render.gui.notifications.NotificationOverlay;

/**
 * HUD overlay module. Renders the list of enabled modules in the top-right
 * corner of the screen. Driven from ClientEvents via RenderGuiEvent.Post so
 * it works both when loaded as a mod and when hot-injected at runtime.
 */
public class HUD extends Module {
    private static final int MARGIN = 4;
    private static final int LINE_SPACING = 2;
    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final int BACKGROUND_COLOR = 0x90000000;

    private final BooleanSetting background = addSetting(new BooleanSetting("Background", true));
    private final BooleanSetting notifications = addSetting(new BooleanSetting("Notifications", true));

    public HUD() {
        super("HUD", "Shows the enabled module list on screen", Category.RENDER);
        setEnabled(true); // enabled by default
    }

    public void render(GuiGraphics guiGraphics) {
        if (!isEnabled() || mc.options.hideGui || mc.player == null) {
            return;
        }

        if (notifications.isEnabled()) NotificationOverlay.render(guiGraphics);
        else NotificationOverlay.clear();

        Font font = mc.font;
        List<Module> enabled = new ArrayList<>();
        for (Module module : ModuleManager.getInstance().getModules()) {
            if (module.isEnabled()) {
                enabled.add(module);
            }
        }
        if (enabled.isEmpty()) {
            return;
        }
        // Longest name on top, like a typical arraylist HUD
        enabled.sort(Comparator.comparingInt(module -> -font.width(module.getName())));

        int rightEdge = mc.getWindow().getGuiScaledWidth() - MARGIN;
        int y = MARGIN;
        for (Module module : enabled) {
            if (background.isEnabled()) {
                guiGraphics.fill(rightEdge - font.width(module.getName()) - 2, y - 1, rightEdge + 2,
                        y + font.lineHeight + 1, BACKGROUND_COLOR);
            }
            RenderUtils.drawRightAlignedString(guiGraphics, font, module.getName(), rightEdge, y, TEXT_COLOR);
            y += font.lineHeight + LINE_SPACING;
        }
    }

    public boolean showsNotifications() {
        return notifications.isEnabled();
    }

    @Override
    protected void onDisable() {
        NotificationOverlay.clear();
    }
}
