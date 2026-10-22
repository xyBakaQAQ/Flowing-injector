package com.xybakaqaq.flowing.utils.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.joml.Vector2f;
import com.xybakaqaq.flowing.config.ClientSettings;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.NameTags;
import com.xybakaqaq.flowing.render.ui.UiShapes;
import com.xybakaqaq.flowing.utils.EaseCation.PlayerAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.FrameGraphSetupEvent;

/** LB-style screen-space labels and equipment, using the client's selected smooth font. */
public final class NameTagsRenderer {
    private static final Minecraft mc = Minecraft.getInstance();
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.MAINHAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND};
    private record Entry(LivingEntity entity, float x, float y, double distanceSquared, double cameraDistance) {}
    private static final List<Entry> entries = new ArrayList<>();
    private static ClientLevel capturedLevel;

    private NameTagsRenderer() {}

    public static void clear() {
        entries.clear();
        capturedLevel = null;
    }

    public static void beginFrame() {
        if (mc.level == null || mc.level != capturedLevel) clear();
    }

    public static void capture(FrameGraphSetupEvent event) {
        clear();
        NameTags module = ModuleManager.getInstance().getModule(NameTags.class);
        if (module == null || !module.isEnabled() || mc.player == null || mc.level == null || mc.options.hideGui) return;
        capturedLevel = mc.level;
        RenderUtils.ScreenProjection projection = new RenderUtils.ScreenProjection(event);
        Vector2f point = new Vector2f();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!module.shouldRender(entity)) continue;
            float partialTick = event.getDeltaTracker().getGameTimeDeltaPartialTick(!mc.level.tickRateManager().isEntityFrozen(entity));
            Vec3 position = RenderUtils.interpolatedPosition(entity, partialTick).add(0, entity.getEyeHeight() + 0.55, 0);
            if (projection.project(position.x, position.y, position.z, point)) {
                entries.add(new Entry((LivingEntity) entity, point.x, point.y, entity.distanceToSqr(mc.player),
                        position.distanceTo(event.getCamera().getPosition())));
            }
        }
        // Nearer labels remain on top where tags overlap.
        entries.sort(Comparator.comparingDouble(Entry::distanceSquared).reversed());
    }

    public static void render(GuiGraphics g) {
        NameTags module = ModuleManager.getInstance().getModule(NameTags.class);
        if (module == null || !module.isEnabled() || mc.player == null || mc.level == null
                || mc.level != capturedLevel || mc.options.hideGui) {
            clear();
            return;
        }
        Font font = ClientSettings.getInstance().font();
        for (Entry entry : entries) {
            if (!module.shouldRender(entry.entity)) continue;
            LivingEntity entity = entry.entity;
            Component text = text(module, entity, entry.distanceSquared);
            int width = font.width(text);
            float halfWidth = width * 0.5f;
            int textY = -font.lineHeight / 2;
            float scale = module.scale(entry.cameraDistance);
            // Cull in screen space while keeping partially visible labels intact.
            if (entry.x + (halfWidth + 4) * scale < 0 || entry.x - (halfWidth + 4) * scale > g.guiWidth()
                    || entry.y + (font.lineHeight + 4) * scale < 0 || entry.y - 100 * scale > g.guiHeight()) continue;
            g.pose().pushMatrix();
            try {
                g.pose().translate(entry.x, entry.y);
                g.pose().scale(scale, scale);
                UiShapes.roundedRect(g, -halfWidth - 3, textY - 2, width + 6, font.lineHeight + 4,
                        module.radius(), module.backgroundColor());
                int alpha = module.backgroundColor() >>> 24;
                if (alpha > 0) UiShapes.roundedOutline(g, -halfWidth - 3, textY - 2, width + 6, font.lineHeight + 4,
                        module.radius(), UiShapes.lineThickness(g), Math.min(255, alpha + 40) << 24);
                g.drawString(font, text, -width / 2, textY, 0xFFFFFFFF, true);
                equipment(g, font, module, entity, textY - 22);
            } finally {
                g.pose().popMatrix();
            }
        }
    }

    private static Component text(NameTags module, LivingEntity entity, double distanceSquared) {
        MutableComponent text = Component.empty();
        if (module.showDistance()) text.append(Component.literal(Math.round(Math.sqrt(distanceSquared)) + "m ").withColor(0xAAAAAA));
        PlayerInfo info = entity instanceof Player && mc.getConnection() != null
                ? mc.getConnection().getPlayerInfo(entity.getUUID()) : null;
        if (module.showPing() && info != null && info.getLatency() >= 0) {
            int ping = info.getLatency();
            text.append(Component.literal("[").withColor(0xAAAAAA));
            text.append(Component.literal(ping + "ms").withColor(ping > 200 ? 0xFF5555 : ping > 100 ? 0xFFFF55 : 0x55FF55));
            text.append(Component.literal("] ").withColor(0xAAAAAA));
        }
        // A player label contains only the username, never a server's title-bearing entity name.
        // EC's encoded profiles are decoded through the same identity resolver as vanilla getName.
        Component name = entity instanceof Player player
                ? Component.literal(PlayerAdapter.resolveName(player, player.getGameProfile().getName())) : entity.getName();
        text.append(name.copy().withColor(module.nameColor(entity) & 0xFFFFFF));
        if (module.showHealth()) {
            float health = Math.max(0, entity.getHealth()) + Math.max(0, entity.getAbsorptionAmount());
            float fraction = health / Math.max(1, entity.getMaxHealth());
            text.append(Component.literal(" " + (int) Math.ceil(health) + " HP")
                    .withColor(fraction >= 0.7f ? 0x55FF55 : fraction >= 0.4f ? 0xFFFF55 : 0xFF5555));
        }
        if (module.showGameMode() && info != null) {
            GameType mode = info.getGameMode();
            String label = switch (mode) {
                case SURVIVAL -> "S";
                case CREATIVE -> "C";
                case ADVENTURE -> "A";
                case SPECTATOR -> "SP";
            };
            text.append(Component.literal(" [" + label + "]").withColor(mode == GameType.CREATIVE ? 0xFF5555 : 0xAAAAAA));
        }
        return text;
    }

    private static void equipment(GuiGraphics g, Font font, NameTags module, LivingEntity entity, int y) {
        List<ItemStack> equipment = new ArrayList<>(6);
        for (EquipmentSlot slot : SLOTS) {
            boolean hand = slot == EquipmentSlot.MAINHAND || slot == EquipmentSlot.OFFHAND;
            if (hand ? !module.showHands() : !module.showArmor()) continue;
            ItemStack stack = entity.getItemBySlot(slot);
            if (!stack.isEmpty()) equipment.add(stack);
        }
        int x = -(equipment.size() * 18 - 2) / 2;
        for (ItemStack stack : equipment) {
            g.renderItem(stack, x, y);
            if (module.showItemInfo()) {
                // Remote equipment must not inherit the local player's item cooldown.
                if (stack.isDamageableItem() && stack.getMaxDamage() > 0) {
                    float remaining = Math.clamp(1 - stack.getDamageValue() / (float) stack.getMaxDamage(), 0, 1);
                    g.fill(x + 1, y + 16, x + 15, y + 18, 0xC0000000);
                    g.fill(x + 1, y + 16, x + 1 + Math.round(14 * remaining), y + 17,
                            remaining > 0.5 ? 0xFF55FF55 : remaining > 0.2 ? 0xFFFFFF55 : 0xFFFF5555);
                }
                if (stack.getCount() > 1) {
                    String count = Integer.toString(stack.getCount());
                    g.drawString(font, count, x + 17 - font.width(count), y + 8, 0xFFFFFFFF, true);
                }
            }
            if (module.showEnchantments()) enchantments(g, font, stack, x, y);
            x += 18;
        }
    }

    private static void enchantments(GuiGraphics g, Font font, ItemStack stack, int x, int y) {
        if (stack.getEnchantments().isEmpty()) return;
        g.pose().pushMatrix();
        try {
            g.pose().translate(x + 8f, y - 2f);
            g.pose().scale(0.6f, 0.6f);
            int line = -font.lineHeight;
            for (var enchantment : stack.getEnchantments().entrySet()) {
                String id = enchantment.getKey().unwrapKey().map(key -> key.location().getPath()).orElse("enchant");
                String[] words = id.split("_");
                StringBuilder abbreviation = new StringBuilder();
                if (words.length == 1) abbreviation.append(id, 0, Math.min(3, id.length()));
                else for (String word : words) if (!word.isEmpty()) abbreviation.append(word.charAt(0));
                String label = abbreviation.toString().toUpperCase(Locale.ROOT) + enchantment.getIntValue();
                g.drawString(font, label, -font.width(label) / 2, line, 0xFFE3E3E3, true);
                line -= font.lineHeight;
            }
        } finally {
            g.pose().popMatrix();
        }
    }
}
