package com.xybakaqaq.flowing.modules.settings;

import java.util.List;

/**
 * A setting that cycles through named modes, with overridable resource-backed choices.
 */
public class ModeSetting extends Setting<String> {
    private final List<String> modes;

    public ModeSetting(String name, String defaultMode, String... modes) {
        super(name, defaultMode);
        this.modes = List.of(modes);
    }

    public List<String> getModes() {
        return modes;
    }

    /** Dynamic resource selectors may retain a saved choice while its resources are loading. */
    public boolean isValid(String mode) {
        return getModes().contains(mode);
    }

    public String getDisplayName(String mode) {
        return mode;
    }

    /** @return {@code true} if the current mode equals {@code mode}. */
    public boolean is(String mode) {
        return getValue().equals(mode);
    }

    /** Advances to the next mode, wrapping around to the first. */
    public void cycle() {
        List<String> modes = getModes();
        if (modes.isEmpty()) return;
        int index = modes.indexOf(getValue());
        setValue(modes.get((index + 1) % modes.size()));
    }
}
