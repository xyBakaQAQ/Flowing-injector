package com.xybakaqaq.flowing.render.hud;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.render.ui.GlassPanel;
import com.xybakaqaq.flowing.render.ui.Draggable;
import com.xybakaqaq.flowing.render.ui.UiShapes;
import com.xybakaqaq.flowing.utils.combat.CombatTarget;
import com.xybakaqaq.flowing.modules.impl.misc.Nickname;

/** A draggable target card, controlled by HUD and composed from shared UI surfaces. */
public final class TargetHUD {
    private static final int W = 164;
    private static final int H = 46;
    private static final int HEAD = 30;
    private static final int CONTENT_X = 46;
    private static final int BAR_W = W - CONTENT_X - 8;
    private static final DecimalFormat HP_FORMAT = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.ROOT));

    private static final Draggable drag = new Draggable("TargetHUD", 10, 10);

    private static ClientLevel displayLevel;
    private static LivingEntity displayTarget;
    private static long lastNanos;
    private static float appear;
    private static float healthDisplay = -1f;

    // The last visible data remains available while the card fades out.
    private static String cachedName = "";
    private static String cachedHpText = "";
    private static float cachedFraction;
    private static ResourceLocation cachedSkin;

    private TargetHUD() {
    }

    public static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        boolean chatOpen = mc.screen instanceof ChatScreen;
        HUD hud = ModuleManager.getInstance().getModule(HUD.class);
        if (hud == null || !hud.isEnabled() || !hud.showsTargetHud()
                || mc.options.hideGui || mc.player == null || mc.level == null) {
            clear();
            displayLevel = null;
            return;
        }
        if (displayLevel != mc.level) {
            clear();
            displayLevel = mc.level;
        }

        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 1f / 60f : Math.min(0.1f, (now - lastNanos) / 1.0e9f);
        lastNanos = now;
        LivingEntity target = chatOpen ? mc.player : CombatTarget.resolveHud();
        boolean present = target != null;
        if (present) {
            if (target != displayTarget) {
                displayTarget = target;
                healthDisplay = -1f;
            }
            capture(target);
        } else if (displayTarget == null) {
            return;
        }

        appear = approach(appear, present ? 1f : 0f, dt, 13f);
        if (chatOpen) {
            appear = 1f;
        }
        if (!present && appear < 0.01f) {
            clear();
            return;
        }
        if (healthDisplay < 0f) {
            healthDisplay = cachedFraction;
        } else {
            healthDisplay = approach(healthDisplay, cachedFraction, dt, 16f);
        }
        drag.update(g, W, H);
        draw(g, ClientSettings.getInstance().font(), hud.blurStrength());
    }

    private static void capture(LivingEntity target) {
        cachedName = Nickname.displayName(target.getName().getString());
        float health = target.getHealth();
        float maximum = Math.max(1f, target.getMaxHealth());
        cachedFraction = Math.clamp(health / maximum, 0f, 1f);
        cachedHpText = HP_FORMAT.format(health) + " / " + HP_FORMAT.format(maximum);
        float absorption = target.getAbsorptionAmount();
        if (absorption > 0.01f) cachedHpText += " +" + HP_FORMAT.format(absorption);
        cachedSkin = target instanceof AbstractClientPlayer player ? player.getSkin().texture() : null;
    }

    private static void draw(GuiGraphics g, Font font, float blurStrength) {
        int x = drag.x();
        int y = drag.y();
        GlassPanel.draw(g, x, y, W, H, appear, blurStrength);

        int headX = x + 8;
        int headY = y + 8;
        if (cachedSkin != null) {
            drawHead(g, headX, headY, UiShapes.alpha(0xFFFFFFFF, appear));
        } else {
            UiShapes.roundedRect(g, headX, headY, HEAD, HEAD, 2, UiShapes.alpha(0xFF303030, appear));
            String initial = cachedName.isEmpty() ? "?"
                    : cachedName.substring(0, cachedName.offsetByCodePoints(0, 1));
            g.drawString(font, initial, headX + (HEAD - font.width(initial)) / 2,
                    headY + (HEAD - font.lineHeight) / 2, UiShapes.alpha(0xFFE6E6E6, appear), false);
        }

        int contentX = x + CONTENT_X;
        g.drawString(font, trim(font, cachedName, BAR_W), contentX, y + 8,
                UiShapes.alpha(0xFFE6E6E6, appear), false);
        g.drawString(font, trim(font, cachedHpText, BAR_W), contentX, y + 21,
                UiShapes.alpha(0xFFBEBEBE, appear), false);

        int barY = y + 35;
        g.fill(contentX, barY, contentX + BAR_W, barY + 2, UiShapes.alpha(0xFF393939, appear));
        int healthWidth = Math.round(BAR_W * Math.clamp(healthDisplay, 0f, 1f));
        if (healthWidth > 0) {
            g.fill(contentX, barY, contentX + healthWidth, barY + 2, UiShapes.alpha(0xFFCCCCCC, appear));
        }
    }

    private static void drawHead(GuiGraphics g, int x, int y, int tint) {
        g.blit(RenderPipelines.GUI_TEXTURED, cachedSkin, x, y, 8.0F, 8.0F,
                HEAD, HEAD, 8, 8, 64, 64, tint);
        g.blit(RenderPipelines.GUI_TEXTURED, cachedSkin, x, y, 40.0F, 8.0F,
                HEAD, HEAD, 8, 8, 64, 64, tint);
    }

    private static String trim(Font font, String value, int width) {
        if (font.width(value) <= width) {
            return value;
        }
        return font.plainSubstrByWidth(value, Math.max(0, width - font.width("..."))) + "...";
    }

    private static float approach(float value, float target, float dt, float speed) {
        return value + (target - value) * (float) (1.0 - Math.exp(-dt * speed));
    }

    private static void clear() {
        displayTarget = null;
        lastNanos = 0;
        appear = 0f;
        healthDisplay = -1f;
        cachedName = "";
        cachedHpText = "";
        cachedFraction = 0f;
        cachedSkin = null;
    }
}
