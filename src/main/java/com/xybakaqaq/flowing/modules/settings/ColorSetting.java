package com.xybakaqaq.flowing.modules.settings;

/**
 * An ARGB color setting. Rendered as a swatch with an expandable HSV picker in the ClickGUI.
 */
public class ColorSetting extends Setting<Integer> {

    public ColorSetting(String name, int defaultColor) {
        super(name, defaultColor);
    }

    public int getColor() {
        return getValue();
    }

    public void setColor(int argb) {
        setValue(argb);
    }
}
