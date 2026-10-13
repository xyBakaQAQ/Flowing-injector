package com.xybakaqaq.flowing.modules.settings;

/** A bounded single-line text value, editable in the ClickGUI. */
public class StringSetting extends Setting<String> {
    private final int maxLength;

    public StringSetting(String name, String defaultValue) {
        this(name, defaultValue, 128);
    }

    public StringSetting(String name, String defaultValue, int maxLength) {
        super(name, sanitize(defaultValue, maxLength));
        this.maxLength = Math.max(1, maxLength);
    }

    public int getMaxLength() {
        return maxLength;
    }

    /** Configuration imports can reject invalid values instead of silently normalizing them. */
    public boolean isValid(String value) {
        return value != null && value.equals(sanitize(value, maxLength));
    }

    @Override
    public void setValue(String value) {
        super.setValue(sanitize(value, maxLength));
    }

    private static String sanitize(String value, int maxLength) {
        if (value == null || value.isEmpty()) return "";
        StringBuilder text = new StringBuilder();
        int count = 0;
        for (int offset = 0; offset < value.length() && count < Math.max(1, maxLength);) {
            int codePoint = value.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (codePoint == 0xA7 || Character.isISOControl(codePoint)
                    || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) continue;
            text.appendCodePoint(codePoint);
            count++;
        }
        return text.toString();
    }
}
