package com.xybakaqaq.flowing.utils.inventory;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;

/** Core inventory predicates, equipment slots and block-specific AutoTool selection. */
public final class InventoryUtils {
    private static final Set<Item> CLEANER_WHITELIST = new HashSet<>(Arrays.asList(
            Items.ENDER_PEARL, Items.ENDER_EYE, Items.TRIDENT, Items.MACE, Items.TNT,
            Items.BOW, Items.CROSSBOW, Items.ARROW,
            Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE, Items.APPLE,
            Items.MUSHROOM_STEW, Items.BREAD, Items.PORKCHOP, Items.COOKED_PORKCHOP,
            Items.GOLDEN_CARROT, Items.CARROT, Items.POTATO, Items.BAKED_POTATO,
            Items.COOKED_BEEF, Items.BEEF, Items.COOKED_CHICKEN, Items.CHICKEN,
            Items.COOKED_MUTTON, Items.MUTTON, Items.COOKED_RABBIT, Items.RABBIT,
            Items.RABBIT_STEW, Items.BEETROOT, Items.BEETROOT_SOUP, Items.MELON_SLICE,
            Items.PUMPKIN_PIE, Items.COOKIE, Items.SWEET_BERRIES, Items.COD,
            Items.COOKED_COD, Items.SALMON, Items.COOKED_SALMON, Items.HONEY_BOTTLE,
            Items.DRIED_KELP, Items.COMPASS, Items.RECOVERY_COMPASS,
            Items.WATER_BUCKET, Items.ELYTRA, Items.FLINT_AND_STEEL,
            Items.SHIELD, Items.TOTEM_OF_UNDYING, Items.WIND_CHARGE,
            Items.IRON_INGOT, Items.GOLD_INGOT, Items.DIAMOND,
            Items.EMERALD, Items.NETHERITE_INGOT
    ));
    private static final Set<Item> BLOCK_BLACKLIST = new HashSet<>(Arrays.asList(
            Items.TNT,
            Items.SAND, Items.RED_SAND,
            Items.GRAVEL,
            Items.CHEST, Items.TRAPPED_CHEST, Items.ENDER_CHEST, Items.BARREL,
            Items.HOPPER, Items.DISPENSER, Items.DROPPER,
            Items.CRAFTING_TABLE, Items.FURNACE, Items.BLAST_FURNACE, Items.SMOKER,
            Items.ENCHANTING_TABLE, Items.BREWING_STAND,
            Items.GRINDSTONE, Items.SMITHING_TABLE, Items.CARTOGRAPHY_TABLE,
            Items.FLETCHING_TABLE, Items.LOOM, Items.STONECUTTER,
            Items.ANVIL, Items.CHIPPED_ANVIL, Items.DAMAGED_ANVIL,
            Items.DRAGON_EGG,
            Items.SUSPICIOUS_SAND, Items.SUSPICIOUS_GRAVEL
    ));

    private InventoryUtils() {
    }

    /** AutoPlace and Eagle retain their existing block blacklist behavior. */
    public static boolean isBlock(ItemStack stack) {
        return stack.getItem() instanceof BlockItem && !BLOCK_BLACKLIST.contains(stack.getItem());
    }

    public static boolean isMiningToolCategory(String category) {
        return "tool_pickaxe".equals(category)
                || "tool_shovel".equals(category)
                || "tool_axe".equals(category)
                || "tool_hoe".equals(category);
    }

    public static boolean isArmor(ItemStack stack) {
        if (!stack.has(DataComponents.EQUIPPABLE)) {
            return false;
        }

        EquipmentSlot slot = stack.get(DataComponents.EQUIPPABLE).slot();
        if (!isArmorSlot(slot)) {
            return false;
        }

        return getAttributeValue(stack, Attributes.ARMOR) > 0.0D
                || getAttributeValue(stack, Attributes.ARMOR_TOUGHNESS) > 0.0D;
    }

    public static boolean isArmorSlot(EquipmentSlot slot) {
        return slot == EquipmentSlot.HEAD
                || slot == EquipmentSlot.CHEST
                || slot == EquipmentSlot.LEGS
                || slot == EquipmentSlot.FEET;
    }

    public static int getArmorScreenSlot(EquipmentSlot slot) {
        return switch (slot) {
            case HEAD -> 5;
            case CHEST -> 6;
            case LEGS -> 7;
            case FEET -> 8;
            default -> -1;
        };
    }

    public static boolean isCleanerWhitelisted(Item item) {
        return CLEANER_WHITELIST.contains(item);
    }

    public static int getBestToolSlot(Player player, BlockState state, boolean includeSword) {
        int bestSlot = player.getInventory().getSelectedSlot();
        ItemStack selected = player.getInventory().getItem(bestSlot);
        boolean bestCanHarvest = canHarvest(selected, state, includeSword);
        double bestScore = getToolScore(player, selected, state, includeSword);

        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            boolean canHarvest = canHarvest(stack, state, includeSword);
            double score = getToolScore(player, stack, state, includeSword);
            if (canHarvest && !bestCanHarvest || canHarvest == bestCanHarvest && score > bestScore) {
                bestCanHarvest = canHarvest;
                bestScore = score;
                bestSlot = slot;
            }
        }

        return bestSlot;
    }

    private static boolean canHarvest(ItemStack stack, BlockState state, boolean includeSword) {
        return (includeSword || !stack.is(ItemTags.SWORDS))
                && (!state.requiresCorrectToolForDrops() || stack.isCorrectToolForDrops(state));
    }

    public static int getEnchantmentLevel(Player player, ItemStack stack, ResourceKey<Enchantment> enchantmentKey) {
        Optional<Holder.Reference<Enchantment>> holder =
                player.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).get(enchantmentKey);
        return holder.map(enchantment -> EnchantmentHelper.getItemEnchantmentLevel(enchantment, stack)).orElse(0);
    }

    public static double getAttributeValue(ItemStack stack, Holder<Attribute> attribute) {
        ItemAttributeModifiers component = stack.getOrDefault(
                DataComponents.ATTRIBUTE_MODIFIERS,
                ItemAttributeModifiers.EMPTY
        );

        double total = 0.0D;
        for (ItemAttributeModifiers.Entry entry : component.modifiers()) {
            if (entry.attribute().equals(attribute)) {
                total += entry.modifier().amount();
            }
        }
        return total;
    }

    private static double getToolScore(Player player, ItemStack stack, BlockState state, boolean includeSword) {
        if (stack.isEmpty()) {
            return state.requiresCorrectToolForDrops() ? 0.3D : 1.0D;
        }

        if (!includeSword && stack.is(ItemTags.SWORDS)) {
            return 0.0D;
        }

        double speed = stack.getDestroySpeed(state);
        if (speed > 1.0D) {
            int efficiencyLevel = getEnchantmentLevel(player, stack, Enchantments.EFFICIENCY);
            if (efficiencyLevel > 0) speed += (efficiencyLevel * efficiencyLevel) + 1.0D;
        }

        // Vanilla divides progress by 100 for an unsuitable tool, versus 30 when harvestable.
        return state.requiresCorrectToolForDrops() && !stack.isCorrectToolForDrops(state) ? speed * 0.3D : speed;
    }
}
