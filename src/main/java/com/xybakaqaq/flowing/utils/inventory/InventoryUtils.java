package com.xybakaqaq.flowing.utils.inventory;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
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
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.EggItem;
import net.minecraft.world.item.EnderpearlItem;
import net.minecraft.world.item.ExperienceBottleItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.LingeringPotionItem;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SnowballItem;
import net.minecraft.world.item.SplashPotionItem;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Item categorization and scoring shared by AutoTool and InventoryHelper.
 * Ported from the Fabric Flowing's InventoryUtils to 1.21.8 Mojmap.
 */
public final class InventoryUtils {
    private static final double SCORE_EPSILON = 0.0001D;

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

    public static String getItemCategory(ItemStack stack) {
        Item item = stack.getItem();

        if (isArmor(stack)) {
            return "armor_" + stack.get(DataComponents.EQUIPPABLE).slot().getName();
        }

        if (stack.is(ItemTags.SWORDS)) {
            return "weapon_sword";
        }
        if (item instanceof BowItem) {
            return "weapon_bow";
        }
        if (item instanceof CrossbowItem) {
            return "weapon_crossbow";
        }

        if (stack.is(ItemTags.PICKAXES)) {
            return "tool_pickaxe";
        }
        if (stack.is(ItemTags.SHOVELS)) {
            return "tool_shovel";
        }
        if (stack.is(ItemTags.AXES)) {
            return "tool_axe";
        }
        if (stack.is(ItemTags.HOES)) {
            return "tool_hoe";
        }

        if (item == Items.GOLDEN_APPLE || item == Items.ENCHANTED_GOLDEN_APPLE) {
            return "golden_apple";
        }
        if (item instanceof EnderpearlItem) {
            return "pearl";
        }
        if (stack.has(DataComponents.FOOD)) {
            return "food";
        }
        if (item instanceof BlockItem) {
            return "block";
        }
        if (item instanceof ArrowItem) {
            return "arrow";
        }

        return "other";
    }

    public static String getHelperItemCategory(ItemStack stack) {
        Item item = stack.getItem();
        String category = getItemCategory(stack);
        if (item instanceof BlockItem && BLOCK_BLACKLIST.contains(item)) {
            category = "other";
        }
        if (!"other".equals(category) && !"block".equals(category)) {
            return category;
        }

        if ("block".equals(category)) {
            return "block";
        }

        if (item instanceof SnowballItem || item instanceof EggItem || item instanceof ExperienceBottleItem) {
            return "throwable";
        }
        if (item instanceof PotionItem || item instanceof SplashPotionItem || item instanceof LingeringPotionItem) {
            return "potion";
        }
        if (isCleanerWhitelisted(item)) {
            return "valuable";
        }

        return "other";
    }

    public static boolean isWeapon(ItemStack stack) {
        return stack.is(ItemTags.SWORDS)
                || stack.is(ItemTags.AXES)
                || stack.getItem() instanceof MaceItem;
    }

    public static boolean isBlock(ItemStack stack) {
        return "block".equals(getHelperItemCategory(stack));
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

    public static int toScreenSlot(int inventoryIndex) {
        return inventoryIndex < 9 ? inventoryIndex + 36 : inventoryIndex;
    }

    public static boolean isCleanerWhitelisted(Item item) {
        return CLEANER_WHITELIST.contains(item);
    }

    public static String preferenceToCategory(String preference) {
        return switch (preference) {
            case "Sword" -> "weapon_sword";
            case "Pickaxe" -> "tool_pickaxe";
            case "Axe" -> "tool_axe";
            case "Shovel" -> "tool_shovel";
            case "Bow" -> "weapon_bow";
            case "Crossbow" -> "weapon_crossbow";
            case "Block" -> "block";
            case "Arrow" -> "arrow";
            case "Throwable" -> "throwable";
            case "GoldenApple" -> "golden_apple";
            case "Pearl" -> "pearl";
            default -> null;
        };
    }

    public static boolean matchesOffHandPreference(ItemStack stack, String preference) {
        return switch (preference) {
            case "Shield" -> stack.getItem() instanceof ShieldItem;
            case "Totem" -> stack.getItem() == Items.TOTEM_OF_UNDYING;
            case "Arrow" -> stack.getItem() instanceof ArrowItem;
            case "Block" -> "block".equals(getHelperItemCategory(stack));
            case "GoldenApple" -> stack.getItem() == Items.GOLDEN_APPLE || stack.getItem() == Items.ENCHANTED_GOLDEN_APPLE;
            case "WindCharge" -> stack.getItem() == Items.WIND_CHARGE;
            default -> false;
        };
    }

    public static double getPlayerMaxScore(Player player, String category) {
        double max = -1.0D;

        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (!stack.isEmpty() && category.equals(getHelperItemCategory(stack))) {
                max = Math.max(max, calculateScore(player, stack));
            }
        }

        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            ItemStack stack = player.getItemBySlot(slot);
            if (!stack.isEmpty() && category.equals(getHelperItemCategory(stack))) {
                max = Math.max(max, calculateScore(player, stack));
            }
        }

        ItemStack offhand = player.getOffhandItem();
        if (!offhand.isEmpty() && category.equals(getHelperItemCategory(offhand))) {
            max = Math.max(max, calculateScore(player, offhand));
        }

        return max;
    }

    public static int getBestPlayerInventorySlot(Player player, String category) {
        int bestSlot = -1;
        double bestScore = -1.0D;

        for (int index = 0; index < player.getInventory().getNonEquipmentItems().size(); index++) {
            ItemStack stack = player.getInventory().getNonEquipmentItems().get(index);
            if (stack.isEmpty() || !category.equals(getHelperItemCategory(stack))) {
                continue;
            }

            double score = calculateScore(player, stack);
            if (bestSlot == -1 || score > bestScore + SCORE_EPSILON) {
                bestSlot = index;
                bestScore = score;
            }
        }

        return bestSlot;
    }

    public static void addBestScore(Player player, Map<String, Double> scores, ItemStack stack) {
        if (stack.isEmpty()) {
            return;
        }

        String category = getHelperItemCategory(stack);
        if (category.equals("other")) {
            return;
        }

        double score = calculateScore(player, stack);
        scores.merge(category, score, Math::max);
    }

    public static int getBestToolSlot(Player player, BlockState state, boolean includeSword) {
        int bestSlot = player.getInventory().getSelectedSlot();
        double bestScore = getToolScore(player, player.getInventory().getItem(bestSlot), state, includeSword);

        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            double score = getToolScore(player, stack, state, includeSword);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = slot;
            }
        }

        return bestSlot;
    }

    public static double calculateScore(Player player, ItemStack stack) {
        if (stack.isEmpty()) {
            return 0.0D;
        }

        if (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES)) {
            return getAttributeValue(stack, Attributes.ATTACK_DAMAGE)
                    + getEnchantmentLevel(player, stack, Enchantments.SHARPNESS);
        }

        if (stack.has(DataComponents.TOOL)) {
            double baseSpeed = getMaxMiningSpeed(stack);
            int efficiency = getEnchantmentLevel(player, stack, Enchantments.EFFICIENCY);
            return baseSpeed + (efficiency > 0 ? (efficiency * efficiency) + 1.0D : 0.0D);
        }

        if (isArmor(stack)) {
            return calculateArmorScore(player, stack);
        }

        if (stack.getItem() instanceof BowItem) {
            return getEnchantmentLevel(player, stack, Enchantments.POWER) * 2.0D
                    + getEnchantmentLevel(player, stack, Enchantments.PUNCH);
        }

        return 0.0D;
    }

    public static double calculateArmorScore(Player player, ItemStack stack) {
        if (!isArmor(stack)) {
            return 0.0D;
        }

        double armor = getAttributeValue(stack, Attributes.ARMOR);
        double toughness = getAttributeValue(stack, Attributes.ARMOR_TOUGHNESS);
        int protection = getEnchantmentLevel(player, stack, Enchantments.PROTECTION);

        double[] testDamages = {4.0D, 8.0D, 12.0D, 16.0D, 20.0D};
        double totalReduction = 0.0D;
        for (double damage : testDamages) {
            totalReduction += calculateDamageReduction(armor, toughness, damage);
        }

        double averageReduction = totalReduction / testDamages.length;
        double protectionReduction = protection * 0.04D;
        return Math.min(0.80D, averageReduction + protectionReduction) * 100.0D;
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

    public static float getMaxMiningSpeed(ItemStack stack) {
        Tool tool = stack.get(DataComponents.TOOL);
        if (tool == null) {
            return 1.0F;
        }

        float maxSpeed = tool.defaultMiningSpeed();
        for (Tool.Rule rule : tool.rules()) {
            if (rule.speed().isPresent()) {
                maxSpeed = Math.max(maxSpeed, rule.speed().get());
            }
        }
        return maxSpeed;
    }

    private static double getToolScore(Player player, ItemStack stack, BlockState state, boolean includeSword) {
        if (stack.isEmpty()) {
            return 1.0D;
        }

        if (!includeSword && stack.is(ItemTags.SWORDS)) {
            return 0.0D;
        }

        double speed = stack.getDestroySpeed(state);
        if (speed <= 1.0D) {
            return speed;
        }

        int efficiencyLevel = getEnchantmentLevel(player, stack, Enchantments.EFFICIENCY);
        if (efficiencyLevel > 0) {
            speed += (efficiencyLevel * efficiencyLevel) + 1.0D;
        }

        return speed;
    }

    private static double calculateDamageReduction(double armor, double toughness, double damage) {
        double effectiveArmor = Math.max(0.2D * armor, armor - damage / 2.0D + 0.25D * toughness);
        effectiveArmor = Math.min(20.0D, effectiveArmor);
        return Math.min(0.80D, Math.max(0.0D, effectiveArmor / 25.0D));
    }
}
