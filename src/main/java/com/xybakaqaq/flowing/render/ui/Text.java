package com.xybakaqaq.flowing.render.ui;

import com.xybakaqaq.flowing.config.ClientSettings;
import net.minecraft.client.gui.GuiGraphics;

/**
 * A text label. Measures its own intrinsic size from the selected UI font, so it slots straight into
 * the flexbox layout. The string and color are mutable (for binding via {@link State#bind}).
 */
public final class Text extends Component {

    public enum TextAlign {
        LEFT, CENTER, RIGHT
    }

    private String text;
    private int color;
    private TextAlign textAlign = TextAlign.LEFT;

    public Text(String text, int color) {
        this.text = text == null ? "" : text;
        this.color = color;
    }

    public Text setText(String text) {
        this.text = text == null ? "" : text;
        return this;
    }

    public Text color(int color) {
        this.color = color;
        return this;
    }

    public Text textAlign(TextAlign align) {
        this.textAlign = align;
        return this;
    }

    private static net.minecraft.client.gui.Font mcFont() {
        return ClientSettings.getInstance().font();
    }

    @Override
    public void measure() {
        net.minecraft.client.gui.Font font = mcFont();
        measuredW = Float.isNaN(styleW) ? font.width(text) + padL + padR : styleW;
        measuredH = Float.isNaN(styleH) ? font.lineHeight + padT + padB : styleH;
    }

    @Override
    protected void drawSelf(GuiGraphics g) {
        super.drawSelf(g);
        net.minecraft.client.gui.Font font = mcFont();
        float tw = font.width(text);
        float tx = switch (textAlign) {
            case CENTER -> x + (w - tw) / 2f;
            case RIGHT -> x + w - padR - tw;
            default -> x + padL;
        };
        float ty = y + (h - font.lineHeight) / 2f;
        g.drawString(font, text, Math.round(tx), Math.round(ty), color);
    }
}
