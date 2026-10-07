package com.xybakaqaq.flowing.render.ui;

import java.util.function.IntConsumer;

import net.minecraft.client.gui.GuiGraphics;

/**
 * A clickable container with an animated hover overlay. Holds child components (e.g. a {@link Text}
 * label). The click handler receives the mouse button (0 = left, 1 = right).
 */
public final class Button extends Component {

    private final IntConsumer onClick;
    private final Anim hover = new Anim(0);
    private int hoverColor = 0x22FFFFFF;

    public Button(IntConsumer onClick) {
        this.onClick = onClick;
    }

    public Button hoverColor(int argb) {
        this.hoverColor = argb;
        return this;
    }

    @Override
    protected void onUpdate(float dt, double mouseX, double mouseY) {
        hover.set(contains(mouseX, mouseY) ? 1f : 0f);
        hover.update(dt);
    }

    @Override
    protected void drawSelf(GuiGraphics g) {
        super.drawSelf(g);
        float hv = hover.value();
        int baseAlpha = hoverColor >>> 24;
        if (hv > 0.01f && baseAlpha != 0) {
            int x0 = Math.round(x);
            int y0 = Math.round(y);
            UiShapes.roundedRect(g, x0, y0, Math.round(x + w) - x0, Math.round(y + h) - y0,
                    Math.max(0, Math.round(radius)), UiShapes.alpha(hoverColor, hv));
        }
    }

    @Override
    protected boolean onClick(double mouseX, double mouseY, int button) {
        if (onClick != null) {
            onClick.accept(button);
        }
        return true;
    }
}
