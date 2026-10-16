package com.xybakaqaq.flowing.utils.inventory;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ArrowItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.LingeringPotionItem;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.item.PotionItem;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.item.SplashPotionItem;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

/** Category-specific selection criteria based on LiquidBounce's inventory item facets. */
public final class ItemSelection {
    public static final String[] PREFERENCES = {
            "None", "Sword", "Weapon", "Pickaxe", "Axe", "Shovel", "Hoe", "Bow", "Crossbow",
            "Mace", "Trident", "Rod", "Shield", "Totem", "Block", "Food", "GoldenApple",
            "Pearl", "Arrow", "Throwable", "WindCharge", "Potion", "Water", "Lava", "Milk", "Ignore"
    };

    private static final Set<Block> UNSUITABLE_BLOCKS = Set.of(
            Blocks.TNT, Blocks.COBWEB, Blocks.CRAFTING_TABLE, Blocks.JIGSAW,
            Blocks.SMITHING_TABLE, Blocks.FLETCHING_TABLE, Blocks.ENCHANTING_TABLE,
            Blocks.CAULDRON, Blocks.MAGMA_BLOCK);
    private static final Set<Holder<MobEffect>> GOOD_EFFECTS = Set.of(
            MobEffects.SPEED, MobEffects.HASTE, MobEffects.STRENGTH, MobEffects.INSTANT_HEALTH,
            MobEffects.JUMP_BOOST, MobEffects.REGENERATION, MobEffects.RESISTANCE,
            MobEffects.FIRE_RESISTANCE, MobEffects.WATER_BREATHING, MobEffects.NIGHT_VISION,
            MobEffects.HEALTH_BOOST, MobEffects.ABSORPTION, MobEffects.SATURATION, MobEffects.LUCK,
            MobEffects.SLOW_FALLING, MobEffects.CONDUIT_POWER, MobEffects.DOLPHINS_GRACE,
            MobEffects.HERO_OF_THE_VILLAGE, MobEffects.INVISIBILITY);

    private ItemSelection() {}

    public static String category(ItemStack stack) {
        if (stack.isEmpty()) return "other";
        Item item = stack.getItem();
        if (InventoryUtils.isArmor(stack)) {
            return "armor_" + Objects.requireNonNull(stack.get(DataComponents.EQUIPPABLE)).slot().getName();
        }
        if (stack.is(ItemTags.SWORDS)) return "weapon_sword";
        if (item instanceof MaceItem) return "weapon_mace";
        if (item == Items.TRIDENT) return "weapon_trident";
        if (stack.is(ItemTags.PICKAXES)) return "tool_pickaxe";
        if (stack.is(ItemTags.AXES)) return "tool_axe";
        if (stack.is(ItemTags.SHOVELS)) return "tool_shovel";
        if (stack.is(ItemTags.HOES)) return "tool_hoe";
        if (item instanceof BowItem) return "weapon_bow";
        if (item instanceof CrossbowItem) return "weapon_crossbow";
        if (item instanceof FishingRodItem) return "rod";
        if (item instanceof ShieldItem) return "shield";
        if (item == Items.TOTEM_OF_UNDYING) return "totem";
        if (isGoldenApple(stack)) return "golden_apple";
        if (item == Items.ENDER_PEARL) return "pearl";
        if (item == Items.WIND_CHARGE) return "wind_charge";
        if (item == Items.EGG || item == Items.SNOWBALL || item == Items.EXPERIENCE_BOTTLE) return "throwable";
        if (item instanceof ArrowItem) return "arrow";
        if (item == Items.WATER_BUCKET) return "water";
        if (item == Items.LAVA_BUCKET) return "lava";
        if (item == Items.MILK_BUCKET) return "milk";
        if (isUsefulPotion(stack)) return "potion";
        if (isUsefulFood(stack)) return "food";
        if (isBuildingBlock(stack)) return "block";
        if (isWeapon(stack)) return "weapon";
        if (InventoryUtils.isCleanerWhitelisted(item) || item == Items.COBWEB || item == Items.BUCKET
                || item == Items.FIREWORK_ROCKET || item == Items.SHEARS || item == Items.ENDER_EYE) {
            return "valuable";
        }
        return "other";
    }

    public static boolean matchesPreference(ItemStack stack, String preference) {
        if (stack.isEmpty() || preference == null) return false;
        return switch (preference) {
            case "None", "Ignore" -> false;
            case "Weapon", "weapon" -> isWeapon(stack);
            case "Food", "food" -> isUsefulFood(stack);
            case "Throwable", "Throwables", "throwable" -> category(stack).equals("throwable")
                    || stack.is(Items.WIND_CHARGE);
            case "GoldenApple", "Gapple", "golden_apple" -> isGoldenApple(stack);
            default -> category(stack).equals(preferenceToCategory(preference));
        };
    }

    public static String preferenceToCategory(String preference) {
        if (preference == null) return "other";
        return switch (preference) {
            case "Sword" -> "weapon_sword";
            case "Weapon" -> "weapon";
            case "Pickaxe" -> "tool_pickaxe";
            case "Axe" -> "tool_axe";
            case "Shovel" -> "tool_shovel";
            case "Hoe" -> "tool_hoe";
            case "Bow" -> "weapon_bow";
            case "Crossbow" -> "weapon_crossbow";
            case "Mace" -> "weapon_mace";
            case "Trident" -> "weapon_trident";
            case "GoldenApple", "Gapple" -> "golden_apple";
            case "Throwable", "Throwables" -> "throwable";
            case "WindCharge" -> "wind_charge";
            case "Water" -> "water";
            case "Lava" -> "lava";
            case "Milk" -> "milk";
            case "Rod" -> "rod";
            case "Shield" -> "shield";
            case "Totem" -> "totem";
            case "Block" -> "block";
            case "Food" -> "food";
            case "Potion" -> "potion";
            case "Pearl" -> "pearl";
            case "Arrow" -> "arrow";
            default -> preference;
        };
    }

    public static boolean isManaged(ItemStack stack) {
        return !stack.isEmpty() && !category(stack).equals("other");
    }

    /** Protection is only a disposal guard; named equipment can still be compared and organized. */
    public static boolean isProtected(ItemStack stack) {
        return !stack.isEmpty() && (stack.has(DataComponents.CUSTOM_NAME)
                || !stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY).lines().isEmpty()
                || stack.has(DataComponents.CUSTOM_DATA));
    }

    public static boolean isSingle(String category) {
        String type = preferenceToCategory(category);
        return type.startsWith("weapon_") || type.startsWith("tool_") || type.startsWith("armor_")
                || type.equals("weapon") || type.equals("rod") || type.equals("shield");
    }

    public static int foodPoints(ItemStack stack) {
        FoodProperties food = stack.get(DataComponents.FOOD);
        return food == null ? 0 : food.nutrition() * stack.getCount();
    }

    public static boolean isUsefulFood(ItemStack stack) {
        return stack.has(DataComponents.FOOD) && !stack.is(Items.ROTTEN_FLESH)
                && !stack.is(Items.POISONOUS_POTATO) && !stack.is(Items.SPIDER_EYE)
                && !stack.is(Items.PUFFERFISH);
    }

    public static boolean isUsefulPotion(ItemStack stack) {
        if (!(stack.getItem() instanceof PotionItem)) return false;
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents == null || !contents.hasEffects()) return false;
        for (MobEffectInstance effect : contents.getAllEffects()) {
            if (!GOOD_EFFECTS.contains(effect.getEffect())) return false;
        }
        return true;
    }

    public static boolean isBuildingBlock(ItemStack stack) {
        if (!(stack.getItem() instanceof BlockItem item)) return false;
        Block block = item.getBlock();
        if (block instanceof FallingBlock || block instanceof BaseEntityBlock || UNSUITABLE_BLOCKS.contains(block)
                || block.getFriction() > 0.6F || block.getSpeedFactor() < 1.0F || block.getJumpFactor() < 1.0F) {
            return false;
        }
        BlockState state = block.defaultBlockState();
        return state.isFaceSturdy(EmptyBlockGetter.INSTANCE, BlockPos.ZERO, Direction.UP)
                && state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    /** Positive means the first stack is preferable; exact ties are left for the planner's slot stability. */
    public static int compare(Player player, ItemStack first, ItemStack second, String categoryOrPreference) {
        return new Evaluation(player).compare(first, second, categoryOrPreference);
    }

    /** Scores belong to one immutable inventory plan, never to live ItemStack instances across ticks. */
    public static final class Evaluation {
        private final Player player;
        private final Map<ItemStack, Map<String, double[]>> scores = new IdentityHashMap<>();
        private final Map<Tool, BitSet> harvestableBlocks = new HashMap<>();

        public Evaluation(Player player) { this.player = Objects.requireNonNull(player); }

        private double[] score(ItemStack stack, String type) {
            String scoreType = type.equals("weapon_sword") ? "weapon" : type;
            return scores.computeIfAbsent(stack, ignored -> new HashMap<>())
                    .computeIfAbsent(scoreType, ignored -> switch (scoreType) {
                        case "weapon", "weapon_trident" -> new double[]{weaponDamage(player, stack),
                                weaponUtility(player, stack), stack.is(ItemTags.SWORDS) ? 1.0D : 0.0D,
                                scoreType.equals("weapon_trident") ? tridentUtility(player, stack) : 0.0D};
                        case "weapon_mace" -> new double[]{maceDamage(player, stack)};
                        case "tool_pickaxe", "tool_axe", "tool_shovel", "tool_hoe" -> new double[]{
                                harvestableBlocks(stack).cardinality(), miningSpeed(player, stack), toolUtility(player, stack)};
                        case "weapon_bow" -> new double[]{bowUtility(player, stack)};
                        case "weapon_crossbow" -> new double[]{crossbowUtility(player, stack)};
                        case "rod", "shield" -> new double[]{enchantment(player, stack, Enchantments.UNBREAKING) * 0.4D};
                        default -> new double[0];
                    });
        }

        /** Correct-drop coverage respects ordered component rules and modded block tags. Do not mutate. */
        BitSet harvestableBlocks(ItemStack stack) {
            Tool tool = stack.get(DataComponents.TOOL);
            if (tool == null) return new BitSet();
            return harvestableBlocks.computeIfAbsent(tool, ignored -> {
                BitSet blocks = new BitSet();
                for (Tool.Rule rule : tool.rules()) {
                    if (!rule.correctForDrops().orElse(false)) continue;
                    for (Holder<Block> holder : rule.blocks()) {
                        Block block = holder.value();
                        BlockState state = block.defaultBlockState();
                        if (state.requiresCorrectToolForDrops() && tool.isCorrectForDrops(state)) {
                            int id = BuiltInRegistries.BLOCK.getId(block);
                            if (id >= 0) blocks.set(id);
                        }
                    }
                }
                return blocks;
            });
        }

        /** Positive means first is preferable; slot stability is applied by the planner. */
        public int compare(ItemStack first, ItemStack second, String categoryOrPreference) {
            if (first.isEmpty() || second.isEmpty()) return Boolean.compare(!first.isEmpty(), !second.isEmpty());
            String type = preferenceToCategory(categoryOrPreference);
            int result = 0;
            switch (type) {
                case "weapon", "weapon_sword", "weapon_trident", "weapon_mace",
                        "tool_pickaxe", "tool_axe", "tool_shovel", "tool_hoe",
                        "weapon_bow", "weapon_crossbow", "rod", "shield" -> {
                    double[] a = score(first, type);
                    double[] b = score(second, type);
                    for (int index = 0; index < a.length && result == 0; index++) {
                        result = Double.compare(a[index], b[index]);
                    }
                }
                case "food" -> result = compareFood(first, second);
                case "golden_apple" -> result = Boolean.compare(first.is(Items.ENCHANTED_GOLDEN_APPLE),
                        second.is(Items.ENCHANTED_GOLDEN_APPLE));
                case "potion" -> result = comparePotion(first, second);
                case "block" -> result = compareBlock(first, second);
                default -> result = 0;
            }
            if (result != 0) return result;
            if (isSingle(type)) {
                result = Integer.compare(durability(first), durability(second));
                if (result != 0) return result;
                var firstEnchantable = first.get(DataComponents.ENCHANTABLE);
                var secondEnchantable = second.get(DataComponents.ENCHANTABLE);
                return Integer.compare(firstEnchantable == null ? 0 : firstEnchantable.value(),
                        secondEnchantable == null ? 0 : secondEnchantable.value());
            }
            // Finish small stacks first, as LB's inventory comparator does, to free inventory slots.
            return Integer.compare(second.getCount(), first.getCount());
        }
    }

    private static boolean isGoldenApple(ItemStack stack) {
        return stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE);
    }

    private static boolean isWeapon(ItemStack stack) {
        if (stack.is(ItemTags.SWORDS) || stack.is(ItemTags.AXES) || stack.getItem() instanceof MaceItem
                || stack.is(Items.TRIDENT)) return true;
        ItemAttributeModifiers modifiers = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        for (ItemAttributeModifiers.Entry entry : modifiers.modifiers()) {
            if (entry.attribute().equals(Attributes.ATTACK_DAMAGE) && entry.slot().test(EquipmentSlot.MAINHAND)
                    && entry.modifier().amount() > 0.0D) return true;
        }
        for (Holder<Enchantment> holder : stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).keySet()) {
            if (holder.is(Enchantments.SHARPNESS) || holder.is(Enchantments.KNOCKBACK)
                    || holder.is(Enchantments.FIRE_ASPECT) || holder.is(Enchantments.SMITE)
                    || holder.is(Enchantments.BANE_OF_ARTHROPODS)) return true;
        }
        return false;
    }

    private static int enchantment(Player player, ItemStack stack, ResourceKey<Enchantment> key) {
        return InventoryUtils.getEnchantmentLevel(player, stack, key);
    }

    /** Apply only the chosen attribute's main-hand modifiers, including multiplier operations. */
    private static double attribute(Player player, ItemStack stack, Holder<Attribute> attribute) {
        double base = player.getAttributeBaseValue(attribute);
        ItemAttributeModifiers modifiers = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        double value = base;
        for (ItemAttributeModifiers.Entry entry : modifiers.modifiers()) {
            if (!entry.attribute().equals(attribute) || !entry.slot().test(EquipmentSlot.MAINHAND)) continue;
            value += switch (entry.modifier().operation()) {
                case ADD_VALUE -> entry.modifier().amount();
                case ADD_MULTIPLIED_BASE -> entry.modifier().amount() * base;
                case ADD_MULTIPLIED_TOTAL -> entry.modifier().amount() * value;
            };
        }
        return attribute.value().sanitizeValue(value);
    }

    private static double speedAdjustedDamage(Player player, ItemStack stack) {
        int sharpness = enchantment(player, stack, Enchantments.SHARPNESS);
        double damage = attribute(player, stack, Attributes.ATTACK_DAMAGE) + (sharpness > 0 ? 0.5D * sharpness + 0.5D : 0.0D);
        double speed = Math.max(0.01D, attribute(player, stack, Attributes.ATTACK_SPEED));
        return damage * speed * Math.pow(0.85D, Math.ceil(18.0D / speed) / 20.0D);
    }

    private static double weaponDamage(Player player, ItemStack stack) {
        double factor = enchantment(player, stack, Enchantments.SMITE) * 0.2D
                + enchantment(player, stack, Enchantments.BANE_OF_ARTHROPODS) * 0.2D
                + enchantment(player, stack, Enchantments.KNOCKBACK) * 0.2D;
        double fire = Math.max(0.0D, enchantment(player, stack, Enchantments.FIRE_ASPECT) * 4.0D - 1.0D) * 0.33D;
        return speedAdjustedDamage(player, stack) * (1.0D + factor) + fire;
    }

    private static double maceDamage(Player player, ItemStack stack) {
        return speedAdjustedDamage(player, stack) + 29.0D
                + enchantment(player, stack, Enchantments.DENSITY) * 0.5D
                + enchantment(player, stack, Enchantments.BREACH) * 0.15D
                + enchantment(player, stack, Enchantments.SMITE) * 0.2D
                + enchantment(player, stack, Enchantments.BANE_OF_ARTHROPODS) * 0.2D
                + enchantment(player, stack, Enchantments.WIND_BURST) * 0.2D;
    }

    private static double weaponUtility(Player player, ItemStack stack) {
        return enchantment(player, stack, Enchantments.LOOTING) * 0.05D
                + enchantment(player, stack, Enchantments.UNBREAKING) * 0.05D
                + enchantment(player, stack, Enchantments.MENDING) * 0.1D
                - enchantment(player, stack, Enchantments.VANISHING_CURSE) * 0.1D
                + enchantment(player, stack, Enchantments.SWEEPING_EDGE) * 0.2D
                + enchantment(player, stack, Enchantments.KNOCKBACK) * 0.25D;
    }

    private static double tridentUtility(Player player, ItemStack stack) {
        return enchantment(player, stack, Enchantments.LOYALTY) * 0.4D
                + enchantment(player, stack, Enchantments.IMPALING) * 0.2D
                + enchantment(player, stack, Enchantments.CHANNELING) * 0.1D;
    }

    private static double miningSpeed(Player player, ItemStack stack) {
        Tool tool = stack.get(DataComponents.TOOL);
        double speed = tool == null ? 1.0D : tool.defaultMiningSpeed();
        if (tool != null) {
            for (Tool.Rule rule : tool.rules()) {
                if (rule.correctForDrops().orElse(false) && rule.speed().isPresent()) {
                    speed = rule.speed().get();
                    break;
                }
            }
        }
        int efficiency = enchantment(player, stack, Enchantments.EFFICIENCY);
        return speed > 1.0D && efficiency > 0 ? speed + efficiency * efficiency + 1.0D : speed;
    }

    private static double toolUtility(Player player, ItemStack stack) {
        return enchantment(player, stack, Enchantments.SILK_TOUCH)
                + enchantment(player, stack, Enchantments.UNBREAKING) * 0.2D
                + enchantment(player, stack, Enchantments.FORTUNE) * 0.33D;
    }

    private static double bowUtility(Player player, ItemStack stack) {
        return enchantment(player, stack, Enchantments.POWER) * 0.25D
                + enchantment(player, stack, Enchantments.PUNCH) * 0.33D
                + enchantment(player, stack, Enchantments.FLAME) * 3.6D
                + enchantment(player, stack, Enchantments.INFINITY) * 4.0D
                + enchantment(player, stack, Enchantments.UNBREAKING) * 0.1D
                - enchantment(player, stack, Enchantments.VANISHING_CURSE) * 0.1D
                - enchantment(player, stack, Enchantments.MENDING) * 0.2D;
    }

    private static double crossbowUtility(Player player, ItemStack stack) {
        return enchantment(player, stack, Enchantments.QUICK_CHARGE) * 0.2D
                + enchantment(player, stack, Enchantments.MULTISHOT) * 1.5D
                + enchantment(player, stack, Enchantments.PIERCING)
                + enchantment(player, stack, Enchantments.MENDING) * 0.2D
                + enchantment(player, stack, Enchantments.UNBREAKING) * 0.1D
                - enchantment(player, stack, Enchantments.VANISHING_CURSE) * 0.25D;
    }

    private static int durability(ItemStack stack) {
        return stack.isDamageableItem() ? Math.max(0, stack.getMaxDamage() - stack.getDamageValue()) : Integer.MAX_VALUE;
    }

    private static int compareFood(ItemStack first, ItemStack second) {
        int result = Boolean.compare(first.is(Items.ENCHANTED_GOLDEN_APPLE), second.is(Items.ENCHANTED_GOLDEN_APPLE));
        if (result != 0) return result;
        result = Boolean.compare(first.is(Items.GOLDEN_APPLE), second.is(Items.GOLDEN_APPLE));
        if (result != 0) return result;
        FoodProperties firstFood = first.get(DataComponents.FOOD);
        FoodProperties secondFood = second.get(DataComponents.FOOD);
        if (firstFood == null || secondFood == null) return Boolean.compare(firstFood != null, secondFood != null);
        result = Double.compare(firstFood.saturation() / Math.max(1, firstFood.nutrition()),
                secondFood.saturation() / Math.max(1, secondFood.nutrition()));
        if (result == 0) result = Integer.compare(firstFood.nutrition(), secondFood.nutrition());
        if (result == 0) result = Float.compare(firstFood.saturation(), secondFood.saturation());
        return result;
    }

    private static int comparePotion(ItemStack first, ItemStack second) {
        List<MobEffectInstance> firstEffects = potionEffects(first);
        List<MobEffectInstance> secondEffects = potionEffects(second);
        int result = compareEffects(firstEffects, secondEffects, 0);
        if (result == 0) result = compareEffects(firstEffects, secondEffects, 1);
        if (result == 0) result = Integer.compare(potionType(first), potionType(second));
        if (result == 0) result = compareEffects(firstEffects, secondEffects, 2);
        return result;
    }

    private static List<MobEffectInstance> potionEffects(ItemStack stack) {
        List<MobEffectInstance> effects = new ArrayList<>();
        PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
        if (contents != null) contents.getAllEffects().forEach(effects::add);
        effects.sort(Comparator.comparingInt((MobEffectInstance effect) -> effectTier(effect.getEffect())).reversed()
                .thenComparing(Comparator.comparingInt(MobEffectInstance::getAmplifier).reversed())
                .thenComparing(Comparator.comparingInt(MobEffectInstance::getDuration).reversed()));
        return effects;
    }

    private static int compareEffects(List<MobEffectInstance> first, List<MobEffectInstance> second, int criterion) {
        for (int index = 0; index < Math.min(first.size(), second.size()); index++) {
            MobEffectInstance left = first.get(index);
            MobEffectInstance right = second.get(index);
            int result = switch (criterion) {
                case 0 -> Integer.compare(effectTier(left.getEffect()), effectTier(right.getEffect()));
                case 1 -> Integer.compare(left.getAmplifier(), right.getAmplifier());
                default -> Integer.compare(left.getDuration(), right.getDuration());
            };
            if (result != 0) return result;
        }
        return Integer.compare(first.size(), second.size());
    }

    private static int potionType(ItemStack stack) {
        return stack.getItem() instanceof SplashPotionItem ? 2 : stack.getItem() instanceof LingeringPotionItem ? 0 : 1;
    }

    private static int effectTier(Holder<MobEffect> effect) {
        if (effect.equals(MobEffects.INSTANT_HEALTH)) return 5;
        if (effect.equals(MobEffects.REGENERATION) || effect.equals(MobEffects.RESISTANCE)
                || effect.equals(MobEffects.FIRE_RESISTANCE) || effect.equals(MobEffects.HEALTH_BOOST)
                || effect.equals(MobEffects.ABSORPTION)) return 4;
        if (effect.equals(MobEffects.SPEED) || effect.equals(MobEffects.STRENGTH)
                || effect.equals(MobEffects.SLOW_FALLING) || effect.equals(MobEffects.INVISIBILITY)) return 3;
        if (effect.equals(MobEffects.SATURATION) || effect.equals(MobEffects.WATER_BREATHING)
                || effect.equals(MobEffects.JUMP_BOOST) || effect.equals(MobEffects.HASTE)
                || effect.equals(MobEffects.NIGHT_VISION)) return 2;
        return effect.equals(MobEffects.LUCK) ? 1 : 0;
    }

    private static int compareBlock(ItemStack first, ItemStack second) {
        if (!(first.getItem() instanceof BlockItem firstItem) || !(second.getItem() instanceof BlockItem secondItem)) return 0;
        Block firstBlock = firstItem.getBlock();
        Block secondBlock = secondItem.getBlock();
        BlockState firstState = firstBlock.defaultBlockState();
        BlockState secondState = secondBlock.defaultBlockState();
        int result = Boolean.compare(firstState.isRedstoneConductor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO),
                secondState.isRedstoneConductor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        if (result == 0) result = Boolean.compare(firstState.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO),
                secondState.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
        if (result == 0) result = Float.compare(secondBlock.getFriction(), firstBlock.getFriction());
        if (result == 0) result = Float.compare(Math.abs(secondBlock.getJumpFactor() - 1.0F), Math.abs(firstBlock.getJumpFactor() - 1.0F));
        if (result == 0) result = Float.compare(Math.abs(secondBlock.getSpeedFactor() - 1.0F), Math.abs(firstBlock.getSpeedFactor() - 1.0F));
        double firstHardness = firstState.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        double secondHardness = secondState.getDestroySpeed(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        if (result == 0) result = Double.compare(hardnessDistance(secondHardness, true), hardnessDistance(firstHardness, true));
        if (result == 0) result = Integer.compare(second.getCount(), first.getCount());
        if (result == 0) result = Double.compare(hardnessDistance(secondHardness, false), hardnessDistance(firstHardness, false));
        return result;
    }

    private static double hardnessDistance(double hardness, boolean neutralRange) {
        return neutralRange && hardness >= 0.8D && hardness <= 2.0D ? 0.0D : Math.abs(hardness - 1.7D);
    }
}
