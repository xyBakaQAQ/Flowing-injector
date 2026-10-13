package com.xybakaqaq.flowing.render.hud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.render.ui.Draggable;
import com.xybakaqaq.flowing.render.ui.GlassPanel;

/** Equipped armor and remaining durability, with empty-slot previews while arranging the HUD. */
public final class ArmorHUD {
    private static final int PADDING = 4;
    private static final int GAP = 2;
    private static final int ICON = 16;
    private static final EquipmentSlot[] SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    private static final ResourceLocation[] EMPTY_SLOTS = {
            InventoryMenu.EMPTY_ARMOR_SLOT_HELMET, InventoryMenu.EMPTY_ARMOR_SLOT_CHESTPLATE,
            InventoryMenu.EMPTY_ARMOR_SLOT_LEGGINGS, InventoryMenu.EMPTY_ARMOR_SLOT_BOOTS
    };
    private static final Draggable drag = Draggable.bottomLeft("ArmorHUD", 82, 36);

    private ArmorHUD() {
    }

    public static Draggable position() {
        return drag;
    }

    public static void render(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        HUD hud = ModuleManager.getInstance().getModule(HUD.class);
        if (hud == null || !hud.isEnabled() || !hud.showsArmorHud()
                || mc.player == null || mc.level == null || mc.options.hideGui) {
            return;
        }
        boolean preview = mc.screen instanceof ChatScreen;
        ItemStack[] armor = new ItemStack[SLOTS.length];
        boolean equipped = false;
        for (int i = 0; i < SLOTS.length; i++) {
            armor[i] = mc.player.getItemBySlot(SLOTS[i]);
            equipped |= !armor[i].isEmpty();
        }
        if (!equipped && !preview) return;

        Font font = ClientSettings.getInstance().font();
        int cellWidth = Math.max(22, font.width("100%") + 2);
        int width = PADDING * 2 + cellWidth * SLOTS.length + GAP * (SLOTS.length - 1);
        int height = PADDING * 2 + ICON + GAP + font.lineHeight;
        if (g.guiWidth() < width || g.guiHeight() < height) return;
        drag.update(g, width, height);
        int x = drag.x();
        int y = drag.y();
        GlassPanel.draw(g, x, y, width, height, 4, 1f, hud.blurStrength());

        int iconY = y + PADDING;
        int textY = iconY + ICON + GAP;
        for (int i = 0; i < armor.length; i++) {
            ItemStack stack = armor[i];
            int cellX = x + PADDING + i * (cellWidth + GAP);
            int iconX = cellX + (cellWidth - ICON) / 2;
            if (stack.isEmpty()) {
                if (preview) {
                    g.blitSprite(RenderPipelines.GUI_TEXTURED, EMPTY_SLOTS[i], iconX, iconY, ICON, ICON, 0xFF718399);
                }
                continue;
            }
            g.renderItem(stack, iconX, iconY);
            if (stack.isDamageableItem() && stack.getMaxDamage() > 0) {
                float remaining = Math.clamp(1f - stack.getDamageValue() / (float) stack.getMaxDamage(), 0f, 1f);
                String durability = (int) Math.ceil(remaining * 100f) + "%";
                int color = remaining > 0.5f ? 0xFF8AD5AF : remaining > 0.2f ? 0xFFE4B878 : 0xFFE48B94;
                g.drawString(font, durability, cellX + (cellWidth - font.width(durability)) / 2, textY, color, false);
            }
        }
    }
}
