package com.xybakaqaq.flowing.modules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;

import com.xybakaqaq.flowing.asm.PatchController;
import com.xybakaqaq.flowing.config.ConfigManager;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.render.hud.Notification;

public abstract class Module {
    protected static final Minecraft mc = Minecraft.getInstance();

    private final String name;
    private final String description;
    private final Category category;
    private final List<Setting<?>> settings = new ArrayList<>();
    private boolean enabled;
    private int key = GLFW.GLFW_KEY_UNKNOWN;

    protected Module(String name, String description, Category category) {
        this(name, description, category, GLFW.GLFW_KEY_UNKNOWN);
    }

    protected Module(String name, String description, Category category, int key) {
        this.name = name;
        this.description = description;
        this.category = category;
        this.key = key;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public Category getCategory() {
        return category;
    }

    public List<Setting<?>> getSettings() {
        return Collections.unmodifiableList(settings);
    }

    /** Registers a setting on this module. @return the setting, for chaining. */
    protected <T extends Setting<?>> T addSetting(T setting) {
        settings.add(setting);
        return setting;
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** GLFW key code bound to this module, or {@code GLFW.GLFW_KEY_UNKNOWN} when unbound. */
    public int getKey() {
        return key;
    }

    public void setKey(int key) {
        this.key = key;
        ConfigManager.requestSave();
    }

    /** Called when the module's keybind is pressed. Toggles by default; override for other actions. */
    public void onBindPressed() {
        toggle();
    }

    /**
     * The ASM patch class backing this module, or null if it has none. When
     * set, toggling the module automatically applies/reverts the patch.
     */
    public String getPatchClass() {
        return null;
    }

    public void setEnabled(boolean enabled) {
        if (this.enabled == enabled) {
            return;
        }
        boolean previous = this.enabled;
        this.enabled = enabled;
        try {
            if (enabled) onEnable();
            else onDisable();
            if (getPatchClass() != null) {
                PatchController.setPatchEnabled(getPatchClass(), enabled);
            }
        } catch (RuntimeException | Error failure) {
            this.enabled = previous;
            try {
                if (previous) onEnable();
                else onDisable();
            } catch (RuntimeException | Error restoreFailure) {
                failure.addSuppressed(restoreFailure);
            }
            throw failure;
        }
        ConfigManager.requestSave();
        Notification.moduleChanged(this, enabled);
    }

    public void toggle() {
        setEnabled(!enabled);
    }

    protected void onEnable() {
    }

    protected void onDisable() {
    }

    public void onTick() {
    }

    /**
     * Modules whose packets must go out BEFORE this tick's movement packet
     * (Grim "Post" check): they run on ClientTickEvent.Pre instead of Post.
     */
    public boolean runsBeforeTick() {
        return false;
    }
}
