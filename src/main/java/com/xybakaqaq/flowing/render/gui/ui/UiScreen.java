package com.xybakaqaq.flowing.render.gui.ui;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Base screen for the {@link com.xybakaqaq.flowing.render.gui.ui} framework. Hosts a single root component
 * tree and:
 * <ul>
 *   <li>lays it out (flexbox) every frame to the full screen,</li>
 *   <li>renders it with vanilla GuiGraphics,</li>
 *   <li>ticks animations with real delta time,</li>
 *   <li>routes clicks into the tree.</li>
 * </ul>
 * Subclasses implement {@link #build()} to construct the view.
 */
public abstract class UiScreen extends Screen {

    protected com.xybakaqaq.flowing.render.gui.ui.Component root;
    private long lastNanos;

    protected UiScreen(Component title) {
        super(title);
    }

    /** Builds the root component tree. Called on open and on resize. */
    protected abstract com.xybakaqaq.flowing.render.gui.ui.Component build();

    /** Dim backdrop colour drawn behind the UI (override to taste). */
    protected int dim() {
        return 0x90101014;
    }

    @Override
    protected void init() {
        root = build();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.1f, (now - lastNanos) / 1.0e9f);
        lastNanos = now;

        g.fill(0, 0, width, height, dim());

        if (root != null) {
            root.measure();
            root.arrange(0, 0, width, height);
            root.update(dt, mouseX, mouseY);
            root.draw(g);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (root != null && root.dispatchClick(mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }
}
