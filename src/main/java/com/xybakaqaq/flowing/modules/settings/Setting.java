package com.xybakaqaq.flowing.modules.settings;

import java.util.function.BooleanSupplier;
import java.util.Objects;

import com.xybakaqaq.flowing.config.ConfigManager;

/**
 * Base class for a module setting holding a single value of type {@code T}.
 *
 * @param <T> the value type (e.g. {@link Boolean} for {@link BooleanSetting})
 */
public abstract class Setting<T> {
    private final String name;
    private T value;
    private BooleanSupplier visible = () -> true;
    private String group = "";

    public Setting<T> inGroup(String group) {
        this.group = group;
        return this;
    }

    public String getGroup() {
        return group;
    }

    protected Setting(String name, T defaultValue) {
        this.name = name;
        this.value = defaultValue;
    }

    public String getName() {
        return name;
    }

    public T getValue() {
        return value;
    }

    public void setValue(T value) {
        if (Objects.equals(this.value, value)) return;
        this.value = value;
        ConfigManager.requestSave();
    }

    /** Shows this setting in the ClickGUI only while {@code condition} holds. @return this, for chaining. */
    public Setting<T> visibleWhen(BooleanSupplier condition) {
        this.visible = condition;
        return this;
    }

    /** @return whether this setting should currently appear in the ClickGUI. */
    public boolean isVisible() {
        return visible.getAsBoolean();
    }
}
