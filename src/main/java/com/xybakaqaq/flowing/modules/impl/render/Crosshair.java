package com.xybakaqaq.flowing.modules.impl.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;

/**
 * Colors the crosshair by whatever you are aiming at: a player (red), a hostile mob, an animal, or
 * the default color when aiming at nothing. The vanilla crosshair layer is hidden while enabled.
 */
public class Crosshair extends Module {
    private final ColorSetting playerColor = addSetting(new ColorSetting("Player", 0xFFFF4040));
    private final ColorSetting mobColor = addSetting(new ColorSetting("Mobs", 0xFFFFA030));
    private final ColorSetting animalColor = addSetting(new ColorSetting("Animals", 0xFF54C85A));
    private final ColorSetting defaultColor = addSetting(new ColorSetting("Default", 0xFFFFFFFF));

    public Crosshair() {
        super("Crosshair", "Colors the crosshair by the entity you aim at", Category.RENDER);
    }

    private int colorFor(Entity entity) {
        if (entity instanceof Player) {
            return playerColor.getColor();
        }
        if (entity instanceof Enemy) {
            return mobColor.getColor();
        }
        if (entity instanceof Animal) {
            return animalColor.getColor();
        }
        return defaultColor.getColor();
    }

    /** Draws the colored crosshair at the screen center. Called from ClientEvents. */
    public static void render(GuiGraphics g) {
        Module module = ModuleManager.getInstance().getModule(Crosshair.class);
        if (!(module instanceof Crosshair crosshair) || !module.isEnabled()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!canRender(mc)) return;
        int color = crosshair.colorFor(mc.crosshairPickEntity);
        int cx = g.guiWidth() / 2;
        int cy = g.guiHeight() / 2;
        // black outline, then the colored plus on top
        g.fill(cx - 1, cy - 7, cx + 2, cy + 8, 0xB0000000);
        g.fill(cx - 7, cy - 1, cx + 8, cy + 2, 0xB0000000);
        g.fill(cx, cy - 6, cx + 1, cy + 7, color);
        g.fill(cx - 6, cy, cx + 7, cy + 1, color);
    }

    private static boolean canRender(Minecraft mc) {
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.options.hideGui
                || !mc.options.getCameraType().isFirstPerson() || mc.player.isScoping()
                || mc.gui.shouldRenderDebugCrosshair()) return false;
        if (mc.gameMode.getPlayerMode() != GameType.SPECTATOR) return true;
        if (mc.hitResult instanceof EntityHitResult hit) return hit.getEntity() instanceof MenuProvider;
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            var pos = hit.getBlockPos();
            return mc.level.getBlockState(pos).getMenuProvider(mc.level, pos) != null;
        }
        return false;
    }
}
