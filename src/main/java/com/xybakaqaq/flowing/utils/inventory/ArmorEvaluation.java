package com.xybakaqaq.flowing.utils.inventory;

import java.util.*;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * Evaluates armor in the context of the rest of the kit, including toughness
 * and the weighted enchantment preferences used by LiquidBounce.
 */
public final class ArmorEvaluation {
    private static final double EXPECTED_DAMAGE = 6.0D;
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private ArmorEvaluation() {
    }

    /** slotId is a menu slot index; negative indices may be used for hypothetical kits. */
    public record Piece(int slotId, ItemStack stack, boolean equipped, boolean hotbar) {
    }

    /** A plan reuses measured attributes/enchantments for current, retained and future kits. */
    public static final class Evaluation {
        private final Player player;
        private final Map<EquipmentSlot, List<MeasuredPiece>> grouped;

        public Evaluation(Player player, List<Piece> pieces, boolean excludeBinding) {
            this.player = player;
            grouped = group(player, pieces, excludeBinding);
        }

        public Map<EquipmentSlot, Piece> findBestArmor(int durabilityThreshold) {
            return ArmorEvaluation.findBestArmor(player, grouped, durabilityThreshold);
        }

        public Map<EquipmentSlot, Piece> findBestFutureArmor(int durabilityThreshold) {
            return findBestArmorAgainstKit(player, grouped, diamondKit(), durabilityThreshold);
        }
    }

    /**
     * durabilityThreshold is remaining durability points, not a percentage.
     * A piece at or below the threshold stays eligible, but usable replacements
     * take priority. Integer.MIN_VALUE disables that preference.
     */
    public static Map<EquipmentSlot, Piece> findBestArmor(Player player, List<Piece> pieces,
                                                        int durabilityThreshold, boolean excludeBinding) {
        Map<EquipmentSlot, List<MeasuredPiece>> grouped = group(player, pieces, excludeBinding);
        return findBestArmor(player, grouped, durabilityThreshold);
    }

    private static Map<EquipmentSlot, Piece> findBestArmor(Player player,
                                                          Map<EquipmentSlot, List<MeasuredPiece>> grouped,
                                                          int durabilityThreshold) {
        Map<EquipmentSlot, MeasuredPiece> current = new EnumMap<>(EquipmentSlot.class);
        Map<EquipmentSlot, MeasuredPiece> locked = new EnumMap<>(EquipmentSlot.class);

        for (Map.Entry<EquipmentSlot, List<MeasuredPiece>> entry : grouped.entrySet()) {
            MeasuredPiece best = null;
            for (MeasuredPiece piece : entry.getValue()) {
                if (piece.piece.equipped() && piece.binding && !player.isCreative()) {
                    locked.put(entry.getKey(), piece);
                }
                if (best == null || piece.toughness > best.toughness) {
                    best = piece;
                }
            }
            current.put(entry.getKey(), locked.getOrDefault(entry.getKey(), best));
        }

        // Toughness provides the starting kit. Two simultaneous passes account
        // for how upgrading one slot changes the value of the other pieces.
        for (int pass = 0; pass < 2; pass++) {
            Map<EquipmentSlot, Parameters> context = parameters(current);
            Map<EquipmentSlot, MeasuredPiece> next = new EnumMap<>(EquipmentSlot.class);
            for (Map.Entry<EquipmentSlot, List<MeasuredPiece>> entry : grouped.entrySet()) {
                MeasuredPiece best = locked.get(entry.getKey());
                if (best == null) {
                    best = select(entry.getValue(), context, durabilityThreshold);
                }
                next.put(entry.getKey(), best);
            }
            current = next;
        }

        return toPieces(current);
    }

    /** Evaluates a hypothetical kit without locking currently worn slots. */
    public static Map<EquipmentSlot, Piece> findBestArmorAgainstKit(Player player, List<Piece> pieces,
                                                                  Map<EquipmentSlot, Piece> kit,
                                                                  int durabilityThreshold,
                                                                  boolean excludeBinding) {
        return findBestArmorAgainstKit(player, group(player, pieces, excludeBinding), kit, durabilityThreshold);
    }

    private static Map<EquipmentSlot, Piece> findBestArmorAgainstKit(Player player,
                                                                   Map<EquipmentSlot, List<MeasuredPiece>> grouped,
                                                                   Map<EquipmentSlot, Piece> kit,
                                                                   int durabilityThreshold) {
        Map<EquipmentSlot, MeasuredPiece> measuredKit = measureKit(player, kit);
        Map<EquipmentSlot, Parameters> context = parameters(measuredKit);
        Map<EquipmentSlot, MeasuredPiece> selected = new EnumMap<>(EquipmentSlot.class);
        for (Map.Entry<EquipmentSlot, List<MeasuredPiece>> entry : grouped.entrySet()) {
            selected.put(entry.getKey(), select(entry.getValue(), context, durabilityThreshold));
        }
        return toPieces(selected);
    }

    /** Keeps pieces that become useful after the remaining kit reaches diamond quality. */
    public static Map<EquipmentSlot, Piece> findBestFutureArmor(Player player, List<Piece> pieces,
                                                              int durabilityThreshold, boolean excludeBinding) {
        return new Evaluation(player, pieces, excludeBinding).findBestFutureArmor(durabilityThreshold);
    }

    private static Map<EquipmentSlot, Piece> diamondKit() {
        Map<EquipmentSlot, Piece> diamondKit = new EnumMap<>(EquipmentSlot.class);
        diamondKit.put(EquipmentSlot.HEAD, new Piece(-1, new ItemStack(Items.DIAMOND_HELMET), false, false));
        diamondKit.put(EquipmentSlot.CHEST, new Piece(-2, new ItemStack(Items.DIAMOND_CHESTPLATE), false, false));
        diamondKit.put(EquipmentSlot.LEGS, new Piece(-3, new ItemStack(Items.DIAMOND_LEGGINGS), false, false));
        diamondKit.put(EquipmentSlot.FEET, new Piece(-4, new ItemStack(Items.DIAMOND_BOOTS), false, false));
        return diamondKit;
    }

    /** Positive means left is preferable; candidates should normally share an equipment slot. */
    public static int compare(Player player, Piece left, Piece right,
                              Map<EquipmentSlot, Piece> kit, int durabilityThreshold) {
        MeasuredPiece a = measure(player, left);
        MeasuredPiece b = measure(player, right);
        if (a == null || b == null) {
            return Boolean.compare(a != null, b != null);
        }
        return compare(a, b, parameters(measureKit(player, kit)), durabilityThreshold);
    }

    /** Expected fraction of damage remaining after the candidate replaces its kit slot. */
    public static double damageFactor(Player player, ItemStack stack, Map<EquipmentSlot, Piece> kit) {
        MeasuredPiece piece = measure(player, new Piece(-1, stack, false, false));
        return piece == null ? 1.0D : damageFactor(piece, parameters(measureKit(player, kit)));
    }

    public static boolean isBindingCursed(Player player, ItemStack stack) {
        return !stack.isEmpty() && InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.BINDING_CURSE) > 0;
    }

    public static int remainingDurability(ItemStack stack) {
        return stack.isDamageableItem() ? Math.max(0, stack.getMaxDamage() - stack.getDamageValue()) : Integer.MAX_VALUE;
    }

    private static Map<EquipmentSlot, List<MeasuredPiece>> group(Player player, List<Piece> pieces,
                                                               boolean excludeBinding) {
        Map<EquipmentSlot, List<MeasuredPiece>> grouped = new EnumMap<>(EquipmentSlot.class);
        for (Piece piece : pieces) {
            MeasuredPiece measured = measure(player, piece);
            if (measured == null || excludeBinding && measured.binding && !piece.equipped() && !player.isCreative()) {
                continue;
            }
            grouped.computeIfAbsent(measured.slot, ignored -> new ArrayList<>()).add(measured);
        }
        return grouped;
    }

    private static MeasuredPiece measure(Player player, Piece piece) {
        if (piece == null || piece.stack() == null || piece.stack().isEmpty() || !InventoryUtils.isArmor(piece.stack())) {
            return null;
        }
        ItemStack stack = piece.stack();
        EquipmentSlot slot = Objects.requireNonNull(stack.get(DataComponents.EQUIPPABLE)).slot();
        double protection = InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.PROTECTION) * 0.048D
                + InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.PROJECTILE_PROTECTION) * 0.032D
                + InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.FIRE_PROTECTION) * 0.0585D
                + InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.BLAST_PROTECTION) * 0.0304D;
        double utility = InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.FEATHER_FALLING) * 3.0D
                + InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.THORNS)
                + InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.RESPIRATION) * 0.1D
                + InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.AQUA_AFFINITY) * 0.05D
                + InventoryUtils.getEnchantmentLevel(player, stack, Enchantments.UNBREAKING) * 0.01D;
        var enchantable = stack.get(DataComponents.ENCHANTABLE);
        return new MeasuredPiece(piece, slot, attribute(stack, Attributes.ARMOR, slot),
                attribute(stack, Attributes.ARMOR_TOUGHNESS, slot), Math.min(0.8D, protection), utility,
                stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY).size(),
                enchantable == null ? 0 : enchantable.value(), remainingDurability(stack), isBindingCursed(player, stack));
    }

    private static double attribute(ItemStack stack, Holder<Attribute> attribute, EquipmentSlot slot) {
        double base = attribute.value().getDefaultValue();
        double value = base;
        for (ItemAttributeModifiers.Entry entry : stack.getOrDefault(
                DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY).modifiers()) {
            if (!entry.attribute().equals(attribute) || !entry.slot().test(slot)) {
                continue;
            }
            double amount = entry.modifier().amount();
            value += switch (entry.modifier().operation()) {
                case ADD_VALUE -> amount;
                case ADD_MULTIPLIED_BASE -> amount * base;
                case ADD_MULTIPLIED_TOTAL -> amount * value;
            };
        }
        return attribute.value().sanitizeValue(value);
    }

    private static Map<EquipmentSlot, MeasuredPiece> measureKit(Player player, Map<EquipmentSlot, Piece> kit) {
        Map<EquipmentSlot, MeasuredPiece> measured = new EnumMap<>(EquipmentSlot.class);
        for (Map.Entry<EquipmentSlot, Piece> entry : kit.entrySet()) {
            MeasuredPiece piece = measure(player, entry.getValue());
            if (piece != null) {
                measured.put(entry.getKey(), piece);
            }
        }
        return measured;
    }

    private static Map<EquipmentSlot, Parameters> parameters(Map<EquipmentSlot, MeasuredPiece> kit) {
        double defense = 0.0D;
        double toughness = 0.0D;
        for (MeasuredPiece piece : kit.values()) {
            defense += piece.defense;
            toughness += piece.toughness;
        }
        Map<EquipmentSlot, Parameters> parameters = new EnumMap<>(EquipmentSlot.class);
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            MeasuredPiece excluded = kit.get(slot);
            parameters.put(slot, excluded == null ? new Parameters(defense, toughness)
                    : new Parameters(defense - excluded.defense, toughness - excluded.toughness));
        }
        return parameters;
    }

    private static MeasuredPiece select(List<MeasuredPiece> pieces, Map<EquipmentSlot, Parameters> context,
                                        int durabilityThreshold) {
        MeasuredPiece best = null;
        for (MeasuredPiece piece : pieces) {
            if (best == null || compare(piece, best, context, durabilityThreshold) > 0) {
                best = piece;
            }
        }
        return best;
    }

    private static int compare(MeasuredPiece left, MeasuredPiece right,
                               Map<EquipmentSlot, Parameters> context, int durabilityThreshold) {
        int result = Boolean.compare(left.durability > durabilityThreshold, right.durability > durabilityThreshold);
        if (result == 0) {
            result = Double.compare(rounded(damageFactor(right, context)), rounded(damageFactor(left, context)));
        }
        if (result == 0) {
            result = Double.compare(rounded(left.utility), rounded(right.utility));
        }
        if (result == 0) {
            result = Integer.compare(left.enchantmentCount, right.enchantmentCount);
        }
        if (result == 0) {
            result = Integer.compare(left.enchantability, right.enchantability);
        }
        if (result == 0) {
            result = Boolean.compare(left.piece.equipped(), right.piece.equipped());
        }
        if (result == 0) {
            result = Boolean.compare(left.piece.hotbar(), right.piece.hotbar());
        }
        if (result == 0) {
            result = Integer.compare(left.durability, right.durability);
        }
        return result == 0 ? Integer.compare(right.piece.slotId(), left.piece.slotId()) : result;
    }

    private static double damageFactor(MeasuredPiece piece, Map<EquipmentSlot, Parameters> context) {
        Parameters others = context.get(piece.slot);
        double defense = others.defense + piece.defense;
        double toughness = others.toughness + piece.toughness;
        double effectiveArmor = Math.min(20.0D, Math.max(defense * 0.2D,
                defense - EXPECTED_DAMAGE / (2.0D + toughness / 4.0D)));
        return (1.0D - effectiveArmor / 25.0D) * (1.0D - piece.protection);
    }

    private static double rounded(double value) {
        return Math.round(value * 1000.0D) / 1000.0D;
    }

    private static Map<EquipmentSlot, Piece> toPieces(Map<EquipmentSlot, MeasuredPiece> measured) {
        Map<EquipmentSlot, Piece> pieces = new EnumMap<>(EquipmentSlot.class);
        measured.forEach((slot, piece) -> pieces.put(slot, piece.piece));
        return pieces;
    }

    private record Parameters(double defense, double toughness) {
    }

    private record MeasuredPiece(Piece piece, EquipmentSlot slot, double defense, double toughness,
                                 double protection, double utility, int enchantmentCount,
                                 int enchantability, int durability, boolean binding) {
    }
}
