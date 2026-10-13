package com.xybakaqaq.flowing.config;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;

import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.render.ui.UiFont;
import com.xybakaqaq.flowing.render.ui.UiShapes;

/** Client appearance preferences, independent of the HUD component switches. */
public final class ClientSettings {
    private static final ClientSettings INSTANCE = new ClientSettings();

    private final BooleanSetting smoothFont = new BooleanSetting("SmoothFont", true);
    private final BooleanSetting background = new BooleanSetting("Background", true);
    private final BooleanSetting blur = new BooleanSetting("Blur", true);
    private final NumberSetting blurStrength = new NumberSetting("BlurStrength", 2.0, 0.0, 10.0, 0.5);
    private final ColorSetting accentColor = new ColorSetting("AccentColor", 0xFF00A7E8);
    private final ColorSetting windowColor = new ColorSetting("WindowColor", 0xFF0B1017);
    private final BooleanSetting hideScores = new BooleanSetting("HideScores", true);
    private final NumberSetting scoreboardOpacity = new NumberSetting("ScoreboardOpacity", 60, 0, 100, 1);
    private final List<Setting<?>> settings = List.of(smoothFont, background, blur, blurStrength,
            accentColor, windowColor, hideScores, scoreboardOpacity);

    private ClientSettings() {
        smoothFont.inGroup("Font");
        background.inGroup("HUD appearance");
        blur.inGroup("HUD appearance").visibleWhen(background::isEnabled);
        blurStrength.inGroup("HUD appearance").visibleWhen(() -> background.isEnabled() && blur.isEnabled());
        accentColor.inGroup("ClickGUI");
        windowColor.inGroup("ClickGUI");
        hideScores.inGroup("Scoreboard");
        scoreboardOpacity.inGroup("Scoreboard").visibleWhen(background::isEnabled);
    }

    public static ClientSettings getInstance() {
        return INSTANCE;
    }

    public List<Setting<?>> getSettings() {
        return settings;
    }

    /** The same font is used to measure and draw all of the client's UI. */
    public Font font() {
        return smoothFont.isEnabled() ? UiFont.get() : Minecraft.getInstance().font;
    }

    public boolean background() {
        return background.isEnabled();
    }

    public float blurStrength() {
        return blur.isEnabled() ? blurStrength.getValue().floatValue() : 0.0f;
    }

    public boolean hidesScoreNumbers() {
        return hideScores.isEnabled();
    }

    public float scoreboardOpacity() {
        return scoreboardOpacity.getValue().floatValue() / 100f;
    }

    public int accentColor() {
        return 0xFF000000 | accentColor.getColor() & 0xFFFFFF;
    }

    public int windowColor() {
        return 0xFF000000 | windowColor.getColor() & 0xFFFFFF;
    }

    /** Preserve the original surface spacing while tinting the entire window. */
    public int surfaceColor(int original) {
        int window = windowColor();
        int red = (original >>> 16 & 255) - 11;
        int green = (original >>> 8 & 255) - 16;
        int blue = (original & 255) - 23;
        if (isLight(window)) {
            red = green = blue = -Math.round((red + green + blue) / 3f);
        }
        return shift(window, red, green, blue);
    }

    public int highlightColor(int original) {
        int surface = surfaceColor(original);
        int accent = accentColor();
        if (isLight(windowColor())) return UiShapes.lerp(surface, accent, 0.18f);
        return shift(surface, Math.round((accent >>> 16 & 255) * 0.18f),
                Math.round(((accent >>> 8 & 255) - 167) * 0.18f),
                Math.round(((accent & 255) - 232) * 0.18f));
    }

    /** Maintain the same text hierarchy for both dark and user-selected light backgrounds. */
    public int textColor(int original) {
        if (!isLight(windowColor())) return original;
        int gray = 255 - Math.round((original >>> 16 & 255) * 0.2126f
                + (original >>> 8 & 255) * 0.7152f + (original & 255) * 0.0722f);
        return 0xFF000000 | gray << 16 | gray << 8 | gray;
    }

    public int accentTextColor() {
        return luminance(accentColor()) > 0.45 ? 0xFF14202A : 0xFFF0F6FB;
    }

    private static int shift(int color, int red, int green, int blue) {
        return 0xFF000000 | Math.clamp((color >>> 16 & 255) + red, 0, 255) << 16
                | Math.clamp((color >>> 8 & 255) + green, 0, 255) << 8
                | Math.clamp((color & 255) + blue, 0, 255);
    }

    private static boolean isLight(int color) {
        return luminance(color) > 0.18;
    }

    private static double luminance(int color) {
        return linear(color >>> 16 & 255) * 0.2126 + linear(color >>> 8 & 255) * 0.7152
                + linear(color & 255) * 0.0722;
    }

    private static double linear(int channel) {
        double value = channel / 255.0;
        return value <= 0.04045 ? value / 12.92 : Math.pow((value + 0.055) / 1.055, 2.4);
    }
}
