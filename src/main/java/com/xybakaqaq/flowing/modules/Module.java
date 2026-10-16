package com.xybakaqaq.flowing.modules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;

import com.xybakaqaq.flowing.asm.PatchController;
import com.xybakaqaq.flowing.config.ConfigManager;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.input.KeyUtil;
import com.xybakaqaq.flowing.render.hud.Notification;

public abstract class Module {
    public enum BindMode { TOGGLE, HOLD }

    protected static final Minecraft mc = Minecraft.getInstance();

    private final String name;
    private final String description;
    private final Category category;
    private final List<Setting<?>> settings = new ArrayList<>();
    private boolean enabled;
    private int key = GLFW.GLFW_KEY_UNKNOWN;
    private BindMode bindMode;
    private final BindMode defaultBindMode;
    private boolean bindHeld;
    private boolean enabledBeforeHold;

    protected Module(String name, String description, Category category) {
        this(name, description, category, GLFW.GLFW_KEY_UNKNOWN);
    }

    protected Module(String name, String description, Category category, int key) {
        this(name, description, category, key, BindMode.TOGGLE);
    }

    protected Module(String name, String description, Category category, int key, BindMode bindMode) {
        this.name = name;
        this.description = description;
        this.category = category;
        this.key = key;
        this.bindMode = Objects.requireNonNull(bindMode);
        this.defaultBindMode = this.bindMode;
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
        if (key != GLFW.GLFW_KEY_UNKNOWN && !KeyUtil.isKnownKey(key)) {
            throw new IllegalArgumentException("Invalid module key: " + key);
        }
        if (this.key == key) return;
        onBindReleased();
        this.key = key;
        ConfigManager.requestSave();
    }

    public BindMode getBindMode() {
        return bindMode;
    }

    public BindMode getDefaultBindMode() {
        return defaultBindMode;
    }

    public boolean supportsHoldBinding() {
        return true;
    }

    public void setBindMode(BindMode mode) {
        Objects.requireNonNull(mode);
        if (!supportsHoldBinding()) mode = BindMode.TOGGLE;
        if (bindMode == mode) return;
        onBindReleased();
        bindMode = mode;
        ConfigManager.requestSave();
    }

    /** A held activation is temporary and must not become a startup enabled state. */
    public boolean isPersistentlyEnabled() {
        return bindHeld ? enabledBeforeHold : enabled;
    }

    /** Called once per physical press; key repeats never retrigger a binding. */
    public void onBindPressed() {
        if (bindMode == BindMode.TOGGLE || !supportsHoldBinding()) {
            toggle();
            return;
        }
        if (bindHeld) return;
        enabledBeforeHold = enabled;
        bindHeld = true;
        try {
            setEnabledState(true, false, false);
        } catch (RuntimeException | Error failure) {
            bindHeld = false;
            throw failure;
        }
    }

    public void onBindReleased() {
        if (!bindHeld) return;
        bindHeld = false;
        try {
            setEnabledState(enabledBeforeHold, false, false);
        } catch (RuntimeException | Error failure) {
            bindHeld = true;
            throw failure;
        }
        enabledBeforeHold = false;
    }

    /**
     * The ASM patch class backing this module, or null if it has none. When
     * set, toggling the module automatically applies/reverts the patch.
     */
    public String getPatchClass() {
        return null;
    }

    public void setEnabled(boolean enabled) {
        boolean held = bindHeld;
        bindHeld = false;
        try {
            setEnabledState(enabled, true, true);
            if (held) ConfigManager.requestSave();
        } catch (RuntimeException | Error failure) {
            bindHeld = held;
            throw failure;
        }
    }

    private void setEnabledState(boolean enabled, boolean persist, boolean notify) {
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
        if (persist) ConfigManager.requestSave();
        if (notify) Notification.moduleChanged(this, enabled);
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
