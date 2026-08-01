package com.xybakaqaq.flowing.render.gui.targethud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.TargetHUD;
import com.xybakaqaq.flowing.utils.CombatTarget;
import com.xybakaqaq.flowing.utils.DragState;

/**
 * The target HUD widget: head (players) + name + an animated health bar. The target is the entity
 * under the crosshair or most recently attacked, kept while alive and within the module's distance;
 * with no target, your own info is shown while the chat screen is open.
 *
 * <p>Animated: smooth health bar with a ghost trail on damage, a red flash when the target loses
 * health, and a fade on appear / disappear (using cached data so the fade-out keeps working after
 * the target is gone).
 */
public final class TargetHudWidget {

    private static final int W = 180;
    private static final int H = 46;
    private static final int HEAD = 28;

    private static final DragState drag = new DragState("TargetHUD");

    private static LivingEntity displayTarget;
    private static long lastNanos;

    private static float appear;
    private static float hurt;
    private static float healthDisplay = -1f;
    private static float ghostDisplay;
    private static float prevHealth;

    // cached display data (so the fade-out keeps working after the entity is gone)
    private static String cachedName = "";
    private static String cachedHpText = "";
    private static float cachedFrac;
    private static boolean cachedHasHead;
    private static ResourceLocation cachedSkin;

    private TargetHudWidget() {
    }

    public static void render(GuiGraphics g, boolean chatOpen) {
        Module module = ModuleManager.getInstance().getModule(TargetHUD.class);
        if (module == null || !module.isEnabled()) {
            displayTarget = null;
            return;
        }
        drag.update(chatOpen, W, H, g.guiWidth(), g.guiHeight(), 10, 10);

        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.1f, (now - lastNanos) / 1.0e9f);
        lastNanos = now;

        LivingEntity target = resolveTarget(chatOpen);
        boolean present = target != null;
        if (present) {
            if (target != displayTarget) {
                displayTarget = target;
                prevHealth = target.getHealth();
                hurt = 0f;
                healthDisplay = -1f;
            }
            capture(target);
        } else if (displayTarget == null) {
            return;
        }

        appear += ((present ? 1f : 0f) - appear) * Math.min(1f, dt * 10f);
        hurt += (0f - hurt) * Math.min(1f, dt * 6f);
        if (!present && appear < 0.02f) {
            displayTarget = null;
            return;
        }
        if (healthDisplay < 0f) {
            healthDisplay = cachedFrac;
            ghostDisplay = cachedFrac;
        } else {
            healthDisplay += (cachedFrac - healthDisplay) * Math.min(1f, dt * 14f);
            if (cachedFrac > ghostDisplay) {
                ghostDisplay = cachedFrac;
            } else {
                ghostDisplay += (healthDisplay - ghostDisplay) * Math.min(1f, dt * 3f);
            }
        }

        draw(g);
    }

    private static void capture(LivingEntity target) {
        cachedName = target.getName().getString();
        float hp = target.getHealth();
        float max = Math.max(1f, target.getMaxHealth());
        if (hp < prevHealth - 0.01f) {
            hurt = 1f;
        }
        prevHealth = hp;
        cachedFrac = Math.max(0f, Math.min(1f, hp / max));
        cachedHpText = (int) Math.ceil(hp) + " / " + (int) Math.ceil(max);
        cachedHasHead = target instanceof AbstractClientPlayer;
        cachedSkin = cachedHasHead ? ((AbstractClientPlayer) target).getSkin().texture() : null;
    }

    private static void draw(GuiGraphics g) {
        int alpha = Math.round(Math.max(0f, Math.min(1f, appear)) * 255f);
        if (alpha <= 0) {
            return;
        }
        int x = drag.x();
        int y = drag.y() - Math.round((1f - appear) * 6f);
        int contentX = 12 + HEAD + 6;
        float flash = Math.max(0f, Math.min(1f, hurt));

        // panel
        g.fill(x, y, x + W, y + H, scale(0xE01D1D24, alpha));

        // head
        int boxX = x + 12;
        int boxY = y + (H - HEAD) / 2;
        if (cachedHasHead && cachedSkin != null) {
            int tint = (alpha << 24) | 0xFFFFFF;
            g.blit(RenderPipelines.GUI_TEXTURED, cachedSkin, boxX, boxY, 8.0F, 8.0F, HEAD, HEAD, 8, 8, 64, 64, tint);
            g.blit(RenderPipelines.GUI_TEXTURED, cachedSkin, boxX, boxY, 40.0F, 8.0F, HEAD, HEAD, 8, 8, 64, 64, tint);
        } else {
            g.fill(boxX, boxY, boxX + HEAD, boxY + HEAD, scale(0x33C20C0C, alpha));
            String letter = cachedName.isEmpty() ? "?" : cachedName.substring(0, 1);
            Minecraft mc = Minecraft.getInstance();
            g.drawString(mc.font, letter, boxX + (HEAD - mc.font.width(letter)) / 2,
                    boxY + (HEAD - mc.font.lineHeight) / 2, scale(0xFFE8E8EA, alpha));
        }
        if (flash > 0.01f) {
            g.fill(boxX, boxY, boxX + HEAD, boxY + HEAD, (Math.round(flash * 110f) << 24) | 0xFF3838);
        }

        // name
        Minecraft mc = Minecraft.getInstance();
        g.drawString(mc.font, trim(mc.font, cachedName, W - contentX - 8), x + contentX, y + 8,
                scale(0xFFE8E8EA, alpha));

        // health bar
        int barX = x + contentX;
        int barY = y + 24;
        int barW = W - contentX - 12;
        int barH = 7;
        g.fill(barX, barY, barX + barW, barY + barH, scale(0x55000000, alpha));
        if (ghostDisplay > healthDisplay + 0.001f) {
            g.fill(barX, barY, barX + Math.max(3, Math.round(barW * ghostDisplay)), barY + barH,
                    scale(0xAAFFFFFF, alpha));
        }
        g.fill(barX, barY, barX + Math.max(3, Math.round(barW * healthDisplay)), barY + barH,
                scale(lerp(0xFFE53935, 0xFF6FBF59, cachedFrac), alpha));
        g.drawString(mc.font, cachedHpText, barX, barY + barH + 3, scale(0xFF9A9AA2, alpha));

        // hurt flash
        if (flash > 0.01f) {
            g.fill(x, y, x + W, y + H, (Math.round(flash * 70f) << 24) | 0xFF3838);
        }
    }

    /** Begins a drag if the left button presses inside the widget. */
    public static boolean mouseClicked(double mx, double my, int button) {
        return drag.mouseClicked(mx, my, button);
    }

    private static LivingEntity resolveTarget(boolean chatOpen) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) {
            return null;
        }
        Module module = ModuleManager.getInstance().getModule(TargetHUD.class);
        double maxBlocks = module instanceof TargetHUD targetHUD ? targetHUD.distance() : 6.0;
        LivingEntity target = CombatTarget.resolve(maxBlocks);
        if (target != null) {
            return target;
        }
        return chatOpen ? mc.player : null;
    }

    private static String trim(net.minecraft.client.gui.Font font, String s, float maxWidth) {
        if (font.width(s) <= maxWidth) {
            return s;
        }
        while (s.length() > 1 && font.width(s + "...") > maxWidth) {
            s = s.substring(0, s.length() - 1);
        }
        return s + "...";
    }

    private static int scale(int argb, int alpha) {
        return (Math.round((argb >>> 24) * alpha / 255f) << 24) | (argb & 0xFFFFFF);
    }

    private static int lerp(int from, int to, float t) {
        t = Math.max(0f, Math.min(1f, t));
        int a = channel(from, to, t, 24);
        int r = channel(from, to, t, 16);
        int g = channel(from, to, t, 8);
        int b = channel(from, to, t, 0);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static int channel(int from, int to, float t, int shift) {
        int f = (from >>> shift) & 0xFF;
        int x = (to >>> shift) & 0xFF;
        return Math.round(f + (x - f) * t);
    }
}
