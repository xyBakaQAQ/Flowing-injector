package com.xybakaqaq.flowing.config;

import java.util.Locale;

/** Keeps server profiles independent of changing lobby, map and instance suffixes. */
final class ConfigProfileName {
    private ConfigProfileName() {
    }

    static String fromTitle(String title) {
        String name = title == null ? "" : title.strip();
        String[] fields = name.split("\\s+\u00b7\\s+", 3);
        if (fields.length >= 2 && !fields[0].isBlank() && !fields[1].isBlank()) {
            name = fields[0].strip() + " \u00b7 " + fields[1].strip();
        }
        return safeFileName(name);
    }

    private static String safeFileName(String title) {
        String name = title.replaceAll("[<>:\"/\\\\|?*\\x00-\\x1F]", "_").strip();
        // Leave room for the directory and extension, without cutting a surrogate pair.
        if (name.length() > 160) {
            int end = Character.isHighSurrogate(name.charAt(159)) ? 159 : 160;
            name = name.substring(0, end);
        }
        name = name.replaceAll("[. ]+$", "");
        if (name.isEmpty()) {
            return "Minecraft";
        }
        String device = name.split("\\.", 2)[0].toUpperCase(Locale.ROOT);
        if (device.matches("CON|PRN|AUX|NUL|COM[1-9\u00b9\u00b2\u00b3]|LPT[1-9\u00b9\u00b2\u00b3]")) {
            name = "_" + name;
        }
        return name;
    }
}
