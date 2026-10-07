package com.xybakaqaq.flowing.utils.inventory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

/**
 * A single inventory snapshot shared by sorting, armor, stealing and highlights.
 * Plans describe choices only: callers execute one transaction and then rebuild.
 */
public final class InventoryPlan {
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    public record Options(String[] hotbar, String offhand, boolean checkTools,
                          boolean keepUnknown, boolean protectCustom, int durabilityThreshold,
                          int maxBlocks, int maxArrows, int maxThrowables, int maxFoodPoints) {
        public Options {
            hotbar = hotbar == null ? new String[9] : Arrays.copyOf(hotbar, 9);
            offhand = offhand == null ? "None" : offhand;
        }

        @Override
        public String[] hotbar() {
            return hotbar.clone();
        }
    }

    /** inventoryIndex is -1 for container slots; stack is a copy of this tick's contents. */
    public record Entry(Slot slot, ItemStack stack, int inventoryIndex, boolean playerOwned, String category) {
        public boolean equipped() {
            return playerOwned && inventoryIndex >= 36 && inventoryIndex <= 39;
        }

        public boolean hotbar() {
            return playerOwned && inventoryIndex >= 0 && inventoryIndex < 9;
        }
    }

    private final Player player;
    private final Options options;
    private final List<Entry> entries;
    private final Map<Integer, Entry> playerSlots = new HashMap<>();
    private final Set<Slot> forbiddenSources = new HashSet<>();
    private final Set<Slot> allocated = new HashSet<>();
    private final Set<Slot> useful = new LinkedHashSet<>();
    private final Set<Slot> selected = new LinkedHashSet<>();
    private final Set<Slot> disposable = new LinkedHashSet<>();
    private final Map<Integer, Slot> assignments = new LinkedHashMap<>();
    private final Map<EquipmentSlot, ArmorEvaluation.Piece> armor;
    private final ItemStack hiddenOffhand;
    private boolean hiddenOffhandSatisfiesWeapon;
    private String hiddenOffhandSatisfiedCategory;

    public InventoryPlan(Player player, List<Slot> slots, Options options) {
        this.player = Objects.requireNonNull(player);
        this.options = Objects.requireNonNull(options);
        List<Entry> snapshot = new ArrayList<>(slots.size());
        for (Slot slot : slots) {
            if (!slot.isActive()) continue;
            boolean owned = slot.container == player.getInventory();
            ItemStack stack = slot.getItem().copy();
            Entry entry = new Entry(slot, stack, owned ? slot.getContainerSlot() : -1, owned,
                    ItemSelection.category(stack));
            snapshot.add(entry);
            if (owned) playerSlots.put(entry.inventoryIndex(), entry);
        }
        entries = List.copyOf(snapshot);
        hiddenOffhand = playerSlots.containsKey(40) ? ItemStack.EMPTY : player.getOffhandItem().copy();
        protectSlots();
        armor = Collections.unmodifiableMap(selectArmor());
        assignTargets();
        retainItems();
        for (Entry entry : entries) {
            boolean unmanagedTool = !options.checkTools()
                    && InventoryUtils.isMiningToolCategory(entry.category());
            boolean protectedForeign = !entry.playerOwned() && options.protectCustom()
                    && ItemSelection.isProtected(entry.stack());
            if (!entry.stack().isEmpty() && !useful.contains(entry.slot()) && !unmanagedTool && !protectedForeign) {
                disposable.add(entry.slot());
            }
        }
    }

    public static InventoryPlan build(Player player, List<Slot> slots, Options options) {
        return new InventoryPlan(player, slots, options);
    }

    public List<Entry> entries() {
        return entries;
    }

    public Set<Slot> useful() {
        return Collections.unmodifiableSet(useful);
    }

    /** Genuine equipment/supply choices, excluding items retained only by protection. */
    public Set<Slot> selected() {
        return Collections.unmodifiableSet(selected);
    }

    public Set<Slot> disposable() {
        return Collections.unmodifiableSet(disposable);
    }

    /** Keys are player inventory indices 0..8 or 40 for the offhand. */
    public Map<Integer, Slot> assignments() {
        return Collections.unmodifiableMap(assignments);
    }

    public Map<EquipmentSlot, ArmorEvaluation.Piece> armor() {
        return armor;
    }

    private void protectSlots() {
        String[] hotbar = options.hotbar();
        for (Entry entry : entries) {
            boolean ignored = entry.hotbar() && "Ignore".equals(hotbar[entry.inventoryIndex()]);
            boolean offhand = entry.playerOwned() && entry.inventoryIndex() == 40;
            if (entry.equipped() || ignored || offhand) {
                forbiddenSources.add(entry.slot());
                protect(entry);
            }
            String category = entry.category();
            if (!options.checkTools() && InventoryUtils.isMiningToolCategory(category)) {
                forbiddenSources.add(entry.slot());
                if (entry.playerOwned()) protect(entry);
            }
            if (entry.playerOwned() && options.protectCustom() && ItemSelection.isProtected(entry.stack())) {
                protect(entry);
            }
        }
    }

    private Map<EquipmentSlot, ArmorEvaluation.Piece> selectArmor() {
        List<ArmorEvaluation.Piece> pieces = new ArrayList<>();
        Set<EquipmentSlot> visibleWorn = new HashSet<>();
        Map<Integer, Entry> byMenuSlot = new HashMap<>();
        for (Entry entry : entries) {
            byMenuSlot.put(entry.slot().index, entry);
            if (!InventoryUtils.isArmor(entry.stack())) continue;
            if (forbiddenSources.contains(entry.slot()) && !entry.equipped()) continue;
            pieces.add(new ArmorEvaluation.Piece(entry.slot().index, entry.stack(), entry.equipped(), entry.hotbar()));
            if (entry.equipped()) {
                visibleWorn.add(Objects.requireNonNull(entry.stack().get(DataComponents.EQUIPPABLE)).slot());
            }
        }
        // Chests do not expose worn armor slots, but its contribution still matters.
        for (EquipmentSlot slot : ARMOR_SLOTS) {
            if (visibleWorn.contains(slot)) continue;
            ItemStack worn = player.getItemBySlot(slot);
            if (InventoryUtils.isArmor(worn)) {
                pieces.add(new ArmorEvaluation.Piece(-100 - slot.ordinal(), worn.copy(), true, false));
            }
        }
        Map<EquipmentSlot, ArmorEvaluation.Piece> current = ArmorEvaluation.findBestArmor(
                player, pieces, options.durabilityThreshold(), true);
        Map<EquipmentSlot, ArmorEvaluation.Piece> retainedCurrent = ArmorEvaluation.findBestArmor(
                player, pieces, Integer.MIN_VALUE, true);
        Map<EquipmentSlot, ArmorEvaluation.Piece> future = ArmorEvaluation.findBestFutureArmor(
                player, pieces, Integer.MIN_VALUE, true);
        for (Map<EquipmentSlot, ArmorEvaluation.Piece> retained : List.of(current, retainedCurrent, future)) {
            for (ArmorEvaluation.Piece piece : retained.values()) {
                Entry entry = byMenuSlot.get(piece.slotId());
                if (entry != null) keep(entry);
            }
        }
        Map<EquipmentSlot, ArmorEvaluation.Piece> result = new EnumMap<>(EquipmentSlot.class);
        result.putAll(current);
        return result;
    }

    private void assignTargets() {
        List<Target> targets = getTargets();
        targets.sort(Comparator.comparingInt((Target target) -> allocationPriority(target.preference())).reversed());
        for (Target target : targets) {
            List<Entry> candidates = matching(target.preference(), target.inventoryIndex(), true);
            if (target.inventoryIndex() == 40 && ItemSelection.matchesPreference(hiddenOffhand, target.preference())
                    && (candidates.isEmpty() || ItemSelection.compare(player, hiddenOffhand,
                    candidates.getFirst().stack(), target.preference()) >= 0)) {
                hiddenOffhandSatisfiesWeapon = combatPreference(target.preference())
                        && ItemSelection.matchesPreference(hiddenOffhand, "Weapon");
                hiddenOffhandSatisfiedCategory = ItemSelection.category(hiddenOffhand);
                continue;
            }
            if (candidates.isEmpty()) continue;
            Entry chosen = candidates.getFirst();
            allocated.add(chosen.slot());
            keep(chosen);
            assignments.put(target.inventoryIndex(), chosen.slot());
        }
    }

    private @NotNull List<Target> getTargets() {
        String[] hotbar = options.hotbar();
        List<Target> targets = new ArrayList<>();
        for (int index = 0; index < 9; index++) {
            String preference = hotbar[index];
            if (preference != null && !preference.equals("None") && !preference.equals("Ignore")) {
                targets.add(new Target(index, preference));
            }
        }
        if (!options.offhand().equals("None") && !options.offhand().equals("Ignore")) {
            targets.add(new Target(40, options.offhand()));
        }
        return targets;
    }

    private static int allocationPriority(String preference) {
        return switch (preference) {
            case "Pickaxe", "Axe", "Shovel", "Hoe" -> 100;
            case "Sword", "Mace", "Trident" -> 90;
            case "Weapon" -> 50;
            default -> 20;
        };
    }

    private List<Entry> matching(String preference, int destination, boolean forAssignment) {
        List<Entry> candidates = new ArrayList<>();
        for (Entry entry : entries) {
            if (entry.stack().isEmpty() || entry.equipped()) continue;
            if (!options.checkTools() && InventoryUtils.isMiningToolCategory(entry.category())) continue;
            if (forAssignment && allocated.contains(entry.slot())) continue;
            // The existing offhand may satisfy its own target, but never another one.
            boolean ownOffhandTarget = entry.playerOwned() && entry.inventoryIndex() == 40 && destination == 40
                    && !options.offhand().equals("Ignore");
            if (forbiddenSources.contains(entry.slot()) && !ownOffhandTarget) continue;
            if (!ItemSelection.matchesPreference(entry.stack(), preference)) continue;
            candidates.add(entry);
        }
        candidates.sort((left, right) -> {
            int quality = ItemSelection.compare(player, left.stack(), right.stack(), preference);
            if (quality != 0) return -quality;
            int inTarget = Boolean.compare(right.playerOwned() && right.inventoryIndex() == destination,
                    left.playerOwned() && left.inventoryIndex() == destination);
            if (inTarget != 0) return inTarget;
            int owned = Boolean.compare(right.playerOwned(), left.playerOwned());
            if (owned != 0) return owned;
            int inHotbar = Boolean.compare(right.hotbar(), left.hotbar());
            return inHotbar != 0 ? inHotbar : Integer.compare(left.slot().index, right.slot().index);
        });
        return candidates;
    }

    private void retainItems() {
        for (Entry entry : entries) {
            String category = entry.category();
            if (unlimited(category) || options.keepUnknown() && !ItemSelection.isManaged(entry.stack())) {
                keep(entry);
            }
        }
        // Explicit layout requests can require more than one stack of the same category.
        Set<String> satisfiedSingles = new HashSet<>();
        if (hiddenOffhandSatisfiedCategory != null && ItemSelection.isSingle(hiddenOffhandSatisfiedCategory)) {
            satisfiedSingles.add(hiddenOffhandSatisfiedCategory);
        }
        boolean weaponSatisfied = hiddenOffhandSatisfiesWeapon;
        Set<Slot> desired = new HashSet<>(assignments.values());
        Set<Slot> desiredCombat = new HashSet<>();
        String[] hotbar = options.hotbar();
        for (Map.Entry<Integer, Slot> assignment : assignments.entrySet()) {
            String preference = assignment.getKey() == 40 ? options.offhand() : hotbar[assignment.getKey()];
            if (combatPreference(preference)) desiredCombat.add(assignment.getValue());
        }
        int blocks = 0;
        int arrows = 0;
        int throwables = 0;
        int food = 0;
        for (Entry entry : entries) {
            if (!useful.contains(entry.slot())) continue;
            String category = entry.category();
            if (desired.contains(entry.slot())) {
                if (ItemSelection.isSingle(category)) satisfiedSingles.add(category);
                weaponSatisfied |= desiredCombat.contains(entry.slot());
            }
            blocks += category.equals("block") ? entry.stack().getCount() : 0;
            arrows += category.equals("arrow") ? entry.stack().getCount() : 0;
            throwables += isThrowable(category) ? entry.stack().getCount() : 0;
            food += ItemSelection.foodPoints(entry.stack());
        }
        if (!playerSlots.containsKey(40)) {
            ItemStack offhand = hiddenOffhand;
            String category = ItemSelection.category(offhand);
            blocks += category.equals("block") ? offhand.getCount() : 0;
            arrows += category.equals("arrow") ? offhand.getCount() : 0;
            throwables += isThrowable(category) ? offhand.getCount() : 0;
            food += ItemSelection.foodPoints(offhand);
        }

        List<Entry> sorted = createSorted();
        for (Entry entry : sorted) {
            if (entry.stack().isEmpty()) continue;
            String category = entry.category();
            if (!options.checkTools() && InventoryUtils.isMiningToolCategory(category)) continue;
            if (category.startsWith("armor_")) continue;
            if (ItemSelection.isSingle(category)) {
                // Swords and other melee weapons share one fallback requirement.
                if ((category.startsWith("weapon_") || category.equals("weapon"))
                        && ItemSelection.matchesPreference(entry.stack(), "Weapon")) continue;
                if (satisfiedSingles.add(category)) keep(entry);
                continue;
            }
            if (useful.contains(entry.slot())) continue;
            switch (category) {
                case "block" -> {
                    if (blocks < Math.max(0, options.maxBlocks())) {
                        keep(entry);
                        blocks += entry.stack().getCount();
                    }
                }
                case "arrow" -> {
                    if (arrows < Math.max(0, options.maxArrows())) {
                        keep(entry);
                        arrows += entry.stack().getCount();
                    }
                }
                case "throwable", "wind_charge" -> {
                    if (throwables < Math.max(0, options.maxThrowables())) {
                        keep(entry);
                        throwables += entry.stack().getCount();
                    }
                }
                case "food" -> {
                    if (food < Math.max(0, options.maxFoodPoints())) {
                        keep(entry);
                        food += ItemSelection.foodPoints(entry.stack());
                    }
                }
                case "pearl", "golden_apple", "potion", "valuable", "water", "lava", "milk", "totem" -> keep(entry);
                default -> {
                    if (options.keepUnknown() && !ItemSelection.isManaged(entry.stack())) keep(entry);
                }
            }
        }

        if (!weaponSatisfied) {
            List<Entry> weapons = matching("Weapon", -1, false);
            if (!weapons.isEmpty()) keep(weapons.getFirst());
        }
    }

    private @NotNull List<Entry> createSorted() {
        List<Entry> sorted = new ArrayList<>(entries);
        sorted.sort((left, right) -> {
            String a = left.category();
            String b = right.category();
            String groupA = isThrowable(a) ? "throwable" : a;
            String groupB = isThrowable(b) ? "throwable" : b;
            int categoryOrder = groupA.compareTo(groupB);
            if (categoryOrder != 0) return categoryOrder;
            int quality = ItemSelection.compare(player, left.stack(), right.stack(), groupA);
            if (quality != 0) return -quality;
            int owned = Boolean.compare(right.playerOwned(), left.playerOwned());
            if (owned != 0) return owned;
            int hotbar = Boolean.compare(right.hotbar(), left.hotbar());
            return hotbar != 0 ? hotbar : Integer.compare(left.slot().index, right.slot().index);
        });
        return sorted;
    }

    private static boolean unlimited(String category) {
        return switch (category) {
            case "pearl", "golden_apple", "potion", "valuable", "water", "lava", "milk", "totem" -> true;
            default -> false;
        };
    }

    private static boolean isThrowable(String category) {
        return category.equals("throwable") || category.equals("wind_charge");
    }

    private static boolean combatPreference(String preference) {
        return "Sword".equals(preference) || "Weapon".equals(preference)
                || "Mace".equals(preference) || "Trident".equals(preference);
    }

    private void keep(Entry entry) {
        if (!entry.stack().isEmpty()) {
            useful.add(entry.slot());
            selected.add(entry.slot());
        }
    }

    private void protect(Entry entry) {
        if (!entry.stack().isEmpty()) useful.add(entry.slot());
    }

    private record Target(int inventoryIndex, String preference) {
    }
}
