package com.xybakaqaq.flowing.render.hud;

import java.util.Arrays;
import java.util.Locale;

import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import net.minecraft.ChatFormatting;
import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantments;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

/** ZeroDay's floating dock, adapted to the existing HUD renderer and NeoForge layers. */
public final class Hotbar {
    private static final Minecraft mc = Minecraft.getInstance();
    private static final int SLOTS = 9;
    private static final int ICON = 16;
    private static final int PITCH = 24;
    private static final int STATUS_OFFSET = 17;
    private static final float MAX_SCALE = 1.6f;
    private static final float INFLUENCE = 4;
    private static final float[] scales = new float[SLOTS];
    private static final ResourceLocation ATTACK_BACKGROUND = ResourceLocation.withDefaultNamespace("hud/hotbar_attack_indicator_background");
    private static final ResourceLocation ATTACK_PROGRESS = ResourceLocation.withDefaultNamespace("hud/hotbar_attack_indicator_progress");

    private static LocalPlayer owner;
    private static ClientLevel level;
    private static float focus;
    private static boolean initialized;
    private static Item highlightedItem;
    private static Component highlightedName;
    private static Component highlightedTip;
    private static int highlightTicks;

    private Hotbar() {}

    public static boolean active() {
        HUD hud = ModuleManager.getInstance().getModule(HUD.class);
        return hud != null && hud.isEnabled() && hud.showsZerodayHotbar() && mc.player != null && mc.level != null
                && mc.gameMode != null && !mc.player.isSpectator() && mc.getCameraEntity() == mc.player && !mc.options.hideGui;
    }

    public static int statusOffset() { return active() ? STATUS_OFFSET : 0; }

    public static void clear() {
        owner = null;
        level = null;
        initialized = false;
        highlightedItem = null;
        highlightedName = highlightedTip = null;
        highlightTicks = 0;
        Arrays.fill(scales, 1);
    }

    public static void beginFrame() {
        if (!active() || owner != mc.player || level != mc.level) clear();
    }

    private static void ensureSession() {
        if (owner != mc.player || level != mc.level) {
            clear();
            owner = mc.player;
            level = mc.level;
        }
    }

    /** Mirrors the vanilla held-item highlight timer without exposing Gui's private fields. */
    public static void tick() {
        if (!active()) {
            clear();
            return;
        }
        ensureSession();
        updateHighlight(true);
    }

    private static void updateHighlight(boolean advanceTimer) {
        ItemStack stack = selectedItem();
        if (stack.isEmpty()) {
            highlightedItem = null;
            highlightedName = highlightedTip = null;
            highlightTicks = 0;
            return;
        }
        Component name = stack.getHoverName();
        Component tip = stack.getHighlightTip(name);
        if (highlightedItem != stack.getItem() || !name.equals(highlightedName) || !tip.equals(highlightedTip)) {
            highlightedItem = stack.getItem();
            highlightedName = name.copy();
            highlightedTip = tip.copy();
            highlightTicks = Math.max(0, (int) (40 * mc.options.notificationDisplayTime().get()));
        } else if (advanceTimer && highlightTicks > 0) highlightTicks--;
    }

    private static ItemStack selectedItem() {
        // Visible selection stays independent of Scaffold/AutoTool's silent server slot.
        var inventory = mc.player.getInventory();
        return inventory.getItem(inventory.getSelectedSlot());
    }

    /** Replace only the normal player's hotbar/name layers; spectator controls retain their own rendering. */
    public static void renderLayer(RenderGuiLayerEvent.Pre event) {
        if (!active() || event.isCanceled()) return;
        if (VanillaGuiLayers.HOTBAR.equals(event.getName())) {
            ensureSession();
            // NeoForge shares these anchors across health, armor, food, air and vehicle health.
            mc.gui.leftHeight -= STATUS_OFFSET;
            mc.gui.rightHeight -= STATUS_OFFSET;
            renderDock(event.getGuiGraphics(), event.getPartialTick());
            event.setCanceled(true);
        } else if (VanillaGuiLayers.SELECTED_ITEM_NAME.equals(event.getName())) {
            ensureSession();
            updateHighlight(false);
            renderItemName(event.getGuiGraphics(), event.getPartialTick());
            event.setCanceled(true);
        }
    }

    private static void renderDock(GuiGraphics g, DeltaTracker delta) {
        int selected = mc.player.getInventory().getSelectedSlot();
        if (!initialized) {
            focus = selected;
            for (int slot = 0; slot < SLOTS; slot++) scales[slot] = targetScale(focus, slot);
            initialized = true;
        }
        float dt = Math.clamp(delta.getRealtimeDeltaTicks(), 0, 10);
        focus = approach(focus, selected, 0.7f, dt);
        int center = g.guiWidth() / 2;
        int bottom = baselineBottom(g);
        Font font = ClientSettings.getInstance().font();
        for (int slot = 0; slot < SLOTS; slot++) {
            scales[slot] = approach(scales[slot], targetScale(focus, slot), 0.6f, dt);
            drawSlot(g, font, mc.player.getInventory().getItem(slot), slot, slotCenter(center, slot), bottom, scales[slot]);
        }
        boolean offhandLeft = mc.player.getMainArm().getOpposite() == HumanoidArm.LEFT;
        ItemStack offhand = mc.player.getOffhandItem();
        if (!offhand.isEmpty()) drawSlot(g, font, offhand, -1, slotCenter(center, offhandLeft ? -1 : SLOTS), bottom, 1);
        renderAttackIndicator(g, slotCenter(center, offhandLeft ? SLOTS : -1) - 9, bottom - 18);
    }

    private static void drawSlot(GuiGraphics g, Font font, ItemStack stack, int slot, int center, int bottom, float scale) {
        g.pose().pushMatrix();
        try {
            g.pose().translate(center, bottom);
            g.pose().scale(scale, scale);
            if (!stack.isEmpty()) {
                g.renderItem(mc.player, stack, -ICON / 2, -ICON, slot + 1);
                g.renderItemDecorations(font, stack, -ICON / 2, -ICON);
            } else if (slot >= 0) {
                String label = Integer.toString(slot + 1);
                g.drawString(font, label, -font.width(label) / 2, -ICON + (ICON - font.lineHeight) / 2, 0xFFFFFFFF, true);
            }
        } finally {
            g.pose().popMatrix();
        }
    }

    private static void renderAttackIndicator(GuiGraphics g, int x, int y) {
        if (mc.options.attackIndicator().get() != AttackIndicatorStatus.HOTBAR) return;
        float strength = mc.player.getAttackStrengthScale(0);
        if (strength >= 1) return;
        int height = Math.clamp((int) (strength * 19), 0, 18);
        g.blitSprite(RenderPipelines.GUI_TEXTURED, ATTACK_BACKGROUND, x, y, 18, 18);
        if (height > 0) g.blitSprite(RenderPipelines.GUI_TEXTURED, ATTACK_PROGRESS, 18, 18,
                0, 18 - height, x, y + 18 - height, 18, height);
    }

    private static void renderItemName(GuiGraphics g, DeltaTracker delta) {
        ItemStack stack = selectedItem();
        if (stack.isEmpty() || highlightTicks <= 0) return;
        float remaining = highlightTicks - delta.getGameTimeDeltaPartialTick(false);
        int alpha = Math.clamp((int) (remaining * 256 / 10), 0, 255);
        // Font treats an almost-transparent color as opaque, so omit its final fade pixels.
        if (alpha < 4) return;
        MutableComponent name = Component.empty().append(stack.getHoverName()).withStyle(stack.getRarity().getStyleModifier());
        if (stack.has(DataComponents.CUSTOM_NAME)) name.withStyle(ChatFormatting.ITALIC);
        Component tip = stack.getHighlightTip(name);
        Font font = ClientSettings.getInstance().font();
        String detail = statLine(stack);
        int nameY = baselineBottom(g) - Mth.ceil(ICON * MAX_SCALE) - 23;
        int width = Math.max(Mth.ceil(font.width(tip) * 1.2f), detail == null ? 0 : font.width(detail));
        int left = Math.round(g.guiWidth() / 2f + (focus - 4) * PITCH) - ICON / 2;
        left = Math.clamp(left, 4, Math.max(4, g.guiWidth() - width - 4));
        if (detail != null) g.drawString(font, detail, left, nameY + 11, alpha << 24 | 0xFFFFFF, true);
        g.pose().pushMatrix();
        try {
            g.pose().translate(left, nameY);
            g.pose().scale(1.2f, 1.2f);
            g.drawString(font, tip, 0, 0, alpha << 24 | 0xFFFFFF, true);
        } finally {
            g.pose().popMatrix();
        }
    }

    private static int baselineBottom(GuiGraphics g) {
        float health = Math.max(mc.player.getMaxHealth(), mc.player.getHealth() + mc.player.getAbsorptionAmount());
        int rows = Math.max(1, Mth.ceil(health / 20));
        return Math.max(Mth.ceil(ICON * MAX_SCALE) + 28, g.guiHeight() - 43 - (rows - 1) * 9);
    }

    private static int slotCenter(int center, int slot) { return center + (slot - 4) * PITCH; }

    private static float targetScale(float selected, int slot) {
        float distance = Math.abs(selected - slot) / INFLUENCE;
        return distance >= 1 ? 1 : 1 + (MAX_SCALE - 1) * (1 - distance * distance);
    }

    private static float approach(float current, float target, float speed, float dt) {
        return current + (target - current) * (1 - (float) Math.exp(-speed * dt));
    }

    private static String statLine(ItemStack stack) {
        if (stack.has(DataComponents.FOOD)) return "Foods";
        if (stack.is(ItemTags.PICKAXES) || stack.is(ItemTags.SHOVELS) || stack.is(ItemTags.HOES)) return "Tools";
        double base = mc.player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE);
        double damage = base;
        boolean weapon = false;
        for (var entry : stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY).modifiers()) {
            if (!entry.attribute().equals(Attributes.ATTACK_DAMAGE) || !entry.slot().test(EquipmentSlot.MAINHAND)) continue;
            weapon = true;
            damage += switch (entry.modifier().operation()) {
                case ADD_VALUE -> entry.modifier().amount();
                case ADD_MULTIPLIED_BASE -> entry.modifier().amount() * base;
                case ADD_MULTIPLIED_TOTAL -> entry.modifier().amount() * damage;
            };
        }
        if (!weapon) return null;
        for (var entry : stack.getEnchantments().entrySet()) {
            if (entry.getKey().is(Enchantments.SHARPNESS) && entry.getIntValue() > 0) damage += entry.getIntValue() * 0.5 + 0.5;
        }
        return "+" + String.format(Locale.ROOT, "%.1f", damage) + " Attack Damage";
    }
}
