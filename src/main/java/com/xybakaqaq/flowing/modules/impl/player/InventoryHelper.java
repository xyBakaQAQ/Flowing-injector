package com.xybakaqaq.flowing.modules.impl.player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.inventory.ArmorEvaluation;
import com.xybakaqaq.flowing.utils.inventory.InventoryPlan;
import com.xybakaqaq.flowing.utils.inventory.InventoryUtils;
import com.xybakaqaq.flowing.utils.inventory.ItemSelection;

/** LB-inspired selection shared by the visual helper, cleaner and chest stealer. */
public class InventoryHelper extends Module {
    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };
    // Existing names preserve saved modes, delays and layouts.
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Visual", "Visual", "Manual", "Auto"));
    private final BooleanSetting checkTools = addSetting(new BooleanSetting("CheckTools", true));
    private final BooleanSetting autoArmor = addSetting(new BooleanSetting("AutoArmor", true));
    private final BooleanSetting sortHotbar = addSetting(new BooleanSetting("SortHotbar", true));
    private final BooleanSetting cleanInventory = addSetting(new BooleanSetting("CleanInventory", true));
    private final BooleanSetting mergeStacks = addSetting(new BooleanSetting("MergeStacks", true));
    private final NumberSetting minDelay = addSetting(new NumberSetting("MinDelay", 150, 0, 1000, 10));
    private final NumberSetting maxDelay = addSetting(new NumberSetting("MaxDelay", 250, 0, 1000, 10));
    private final BooleanSetting pauseWhileMoving = addSetting(new BooleanSetting("PauseMoving", true));
    private final BooleanSetting saveArmor = addSetting(new BooleanSetting("SaveArmor", true));
    private final NumberSetting durabilityThreshold = addSetting(new NumberSetting("DurabilityThreshold", 24, 0, 100, 1));
    private final BooleanSetting keepUnknown = addSetting(new BooleanSetting("KeepUnknown", false));
    private final BooleanSetting protectCustomItems = addSetting(new BooleanSetting("ProtectCustomItems", true));
    private final NumberSetting maxBlocks = addSetting(new NumberSetting("MaximumBlocks", 512, 0, 2500, 16));
    private final NumberSetting maxArrows = addSetting(new NumberSetting("MaximumArrows", 128, 0, 2500, 16));
    private final NumberSetting maxThrowables = addSetting(new NumberSetting("MaximumThrowables", 64, 0, 600, 8));
    private final NumberSetting maxFoodPoints = addSetting(new NumberSetting("MaximumFoodPoints", 200, 0, 2000, 10));
    private final BooleanSetting stealer = addSetting(new BooleanSetting("Stealer", true));
    private final BooleanSetting autoClose = addSetting(new BooleanSetting("AutoClose", true));
    private final BooleanSetting checkChestTitle = addSetting(new BooleanSetting("CheckChestTitle", true));
    private final BooleanSetting chestQuickSwaps = addSetting(new BooleanSetting("ChestQuickSwaps", true));
    private final ModeSetting onFull = addSetting(new ModeSetting("OnFull", "Wait", "Wait", "Throw"));
    private final ModeSetting highlightStyle = addSetting(new ModeSetting("HighlightStyle", "Border", "Border", "Fill", "Off"));
    private final BooleanSetting highlightUseful = addSetting(new BooleanSetting("HighlightUseful", true));
    private final BooleanSetting highlightGarbage = addSetting(new BooleanSetting("HighlightGarbage", true));
    private final BooleanSetting highlightUnknown = addSetting(new BooleanSetting("HighlightUnknown", false));
    private final NumberSetting highlightOpacity = addSetting(new NumberSetting("HighlightOpacity", 60, 0, 100, 5));
    private final ColorSetting usefulColor = addSetting(new ColorSetting("UsefulColor", 0xFF65CC91));
    private final ColorSetting garbageColor = addSetting(new ColorSetting("GarbageColor", 0xFFE08A8A));
    private final ModeSetting slotItem1 = addSetting(new ModeSetting("SlotItem1", "Sword", ItemSelection.PREFERENCES));
    private final ModeSetting slotItem2 = addSetting(new ModeSetting("SlotItem2", "GoldenApple", ItemSelection.PREFERENCES));
    private final ModeSetting slotItem3 = addSetting(new ModeSetting("SlotItem3", "Pickaxe", ItemSelection.PREFERENCES));
    private final ModeSetting slotItem4 = addSetting(new ModeSetting("SlotItem4", "Axe", ItemSelection.PREFERENCES));
    private final ModeSetting slotItem5 = addSetting(new ModeSetting("SlotItem5", "Bow", ItemSelection.PREFERENCES));
    private final ModeSetting slotItem6 = addSetting(new ModeSetting("SlotItem6", "Pearl", ItemSelection.PREFERENCES));
    private final ModeSetting slotItem7 = addSetting(new ModeSetting("SlotItem7", "None", ItemSelection.PREFERENCES));
    private final ModeSetting slotItem8 = addSetting(new ModeSetting("SlotItem8", "None", ItemSelection.PREFERENCES));
    private final ModeSetting slotItem9 = addSetting(new ModeSetting("SlotItem9", "Block", ItemSelection.PREFERENCES));
    private final ModeSetting offHand = addSetting(new ModeSetting("OffHand", "Block", ItemSelection.PREFERENCES));

    private final Map<Slot, Highlight> highlights = new HashMap<>();
    private AbstractContainerScreen<?> activeScreen;
    private AbstractContainerMenu activeMenu;
    private Player activePlayer;
    private ClientLevel activeLevel;
    private long nextActionAt;
    private ContentsContext synchronizedContents;
    private boolean chestContentsObserved;
    private int chestStateId;
    private int emptyChestSinceTick = -1;
    private InventoryPlan cachedPlan;
    private int planTick;

    public InventoryHelper() {
        super("InventoryHelper", "Select equipment, organize inventory and collect useful loot", Category.PLAYER, GLFW.GLFW_KEY_J);
        minDelay.linkMaximum(maxDelay);
        group("General", mode, checkTools);
        group("Actions", autoArmor, sortHotbar, cleanInventory, mergeStacks, minDelay, maxDelay, pauseWhileMoving);
        for (Setting<?> setting : new Setting<?>[]{autoArmor, sortHotbar, cleanInventory, mergeStacks,
                minDelay, maxDelay, pauseWhileMoving}) setting.visibleWhen(() -> !mode.is("Visual"));
        group("Armor", saveArmor, durabilityThreshold);
        durabilityThreshold.visibleWhen(saveArmor::isEnabled);
        group("Selection", keepUnknown, protectCustomItems);
        group("Limits", maxBlocks, maxArrows, maxThrowables, maxFoodPoints);
        group("Stealer", stealer, autoClose, checkChestTitle, chestQuickSwaps, onFull);
        stealer.visibleWhen(() -> !mode.is("Visual"));
        for (Setting<?> setting : new Setting<?>[]{autoClose, chestQuickSwaps, onFull})
            setting.visibleWhen(() -> !mode.is("Visual") && stealer.isEnabled());
        group("Highlight", highlightStyle, highlightUseful, highlightGarbage, highlightUnknown,
                highlightOpacity, usefulColor, garbageColor);
        highlightStyle.visibleWhen(() -> !mode.is("Auto"));
        for (Setting<?> setting : new Setting<?>[]{highlightUseful, highlightGarbage, highlightOpacity})
            setting.visibleWhen(this::highlightsVisible);
        highlightUnknown.visibleWhen(() -> highlightsVisible() && highlightGarbage.isEnabled());
        usefulColor.visibleWhen(() -> highlightsVisible() && highlightUseful.isEnabled());
        garbageColor.visibleWhen(() -> highlightsVisible() && highlightGarbage.isEnabled());
        group("Hotbar", slotItem1, slotItem2, slotItem3, slotItem4, slotItem5,
                slotItem6, slotItem7, slotItem8, slotItem9);
        group("Offhand", offHand);
    }

    private void group(String name, Setting<?>... settings) {
        for (Setting<?> setting : settings) setting.inGroup(name);
    }

    private boolean highlightsVisible() {
        return !mode.is("Auto") && !highlightStyle.is("Off");
    }

    @Override
    protected void onDisable() { clearState(); }

    /** Called after vanilla has applied a full container-content packet on the game thread. */
    public static void observeContainerContent(ClientboundContainerSetContentPacket packet) {
        InventoryHelper helper = ModuleManager.getInstance().getModule(InventoryHelper.class);
        if (helper == null || !helper.isEnabled() || mc.player == null || mc.level == null
                || !(mc.screen instanceof AbstractContainerScreen<?> screen)
                || screen.getMenu() != mc.player.containerMenu
                || screen.getMenu().containerId != packet.containerId() || !helper.isChestScreen(screen)) return;
        helper.synchronizedContents = new ContentsContext(screen.getMenu(), mc.player, mc.level);
        helper.cachedPlan = null;
        if (helper.activeMenu == screen.getMenu() && helper.activePlayer == mc.player && helper.activeLevel == mc.level) {
            helper.chestContentsObserved = true;
            helper.emptyChestSinceTick = -1;
        }
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.getConnection() == null
                || !mc.player.isAlive() || mc.player.isCreative() || mc.player.isSpectator()
                || !(mc.screen instanceof AbstractContainerScreen<?> screen)
                || screen.getMenu() != mc.player.containerMenu) {
            clearState();
            return;
        }
        boolean chest = isChestScreen(screen);
        if (!(screen instanceof InventoryScreen) && !chest) {
            clearState();
            return;
        }
        if (screen != activeScreen || screen.getMenu() != activeMenu || mc.player != activePlayer || mc.level != activeLevel) {
            // The full content packet can arrive before this module's first tick of the new screen.
            ContentsContext contents = synchronizedContents;
            boolean contentsApplied = contents != null && contents.menu() == screen.getMenu()
                    && contents.player() == mc.player && contents.level() == mc.level;
            clearState();
            activeScreen = screen;
            activeMenu = screen.getMenu();
            activePlayer = mc.player;
            activeLevel = mc.level;
            if (contentsApplied) synchronizedContents = contents;
            chestContentsObserved = contentsApplied;
            chestStateId = activeMenu.getStateId();
            nextActionAt = System.currentTimeMillis() + randomDelay();
        }
        boolean actionReady = !mode.is("Visual") && activeMenu.getCarried().isEmpty() && !mc.player.isUsingItem()
                && !InvMove.shouldBlockHandledClicks()
                && !(pauseWhileMoving.isEnabled() && InvMove.shouldPauseInventoryActions())
                && System.currentTimeMillis() >= nextActionAt;
        InventoryPlan plan = currentPlan(screen, chest, actionReady);
        if (chest) {
            int stateId = activeMenu.getStateId();
            if (stateId != chestStateId) {
                chestStateId = stateId;
                emptyChestSinceTick = -1;
            }
            chestContentsObserved |= stateId != 0 || plan.entries().stream()
                    .anyMatch(entry -> !entry.playerOwned() && !entry.stack().isEmpty());
        }
        updateHighlights(plan, chest);
        if (!actionReady) return;
        // No batch of stale slot indices survives a swap: one operation, then a new plan.
        boolean acted = chest ? stealer.isEnabled() && collectFromChest(screen, plan)
                : organizeInventory(screen, plan);
        if (acted) {
            nextActionAt = System.currentTimeMillis() + randomDelay();
            emptyChestSinceTick = -1;
            highlights.clear();
            cachedPlan = null;
        }
    }

    private InventoryPlan currentPlan(AbstractContainerScreen<?> screen, boolean chest, boolean beforeAction) {
        List<Slot> slots = storageSlots(screen, chest);
        InventoryPlan.Options options = selectionOptions();
        int age = mc.player.tickCount - planTick;
        // Refresh before every transaction, and bound idle previews to a second for tag/resource changes.
        if (!beforeAction && cachedPlan != null && age >= 0 && age < 20
                && cachedPlan.matchesSnapshot(mc.player, slots, options)) return cachedPlan;
        cachedPlan = InventoryPlan.build(mc.player, slots, options);
        planTick = mc.player.tickCount;
        return cachedPlan;
    }

    private InventoryPlan.Options selectionOptions() {
        String[] hotbar = {slotItem1.getValue(), slotItem2.getValue(), slotItem3.getValue(),
                slotItem4.getValue(), slotItem5.getValue(), slotItem6.getValue(),
                slotItem7.getValue(), slotItem8.getValue(), slotItem9.getValue()};
        return new InventoryPlan.Options(hotbar, offHand.getValue(), checkTools.isEnabled(),
                keepUnknown.isEnabled(), protectCustomItems.isEnabled(),
                saveArmor.isEnabled() ? durabilityThreshold.getValue().intValue() : Integer.MIN_VALUE,
                maxBlocks.getValue().intValue(), maxArrows.getValue().intValue(),
                maxThrowables.getValue().intValue(), maxFoodPoints.getValue().intValue());
    }

    private List<Slot> storageSlots(AbstractContainerScreen<?> screen, boolean chest) {
        List<Slot> result = new ArrayList<>();
        int chestSlots = screen.getMenu() instanceof ChestMenu menu ? menu.getRowCount() * 9
                : screen.getMenu() instanceof ShulkerBoxMenu ? 27 : 0;
        for (Slot slot : screen.getMenu().slots) {
            if (!slot.isActive()) continue;
            if (mc.player != null && slot.container == mc.player.getInventory()) {
                int index = slot.getContainerSlot();
                if (index >= 0 && index <= 40) result.add(slot);
            } else if (chest && slot.index >= 0 && slot.index < chestSlots) {
                // The plan compares chest equipment/supplies with the player's existing inventory.
                result.add(slot);
            }
        }
        return result;
    }

    private boolean organizeInventory(AbstractContainerScreen<?> screen, InventoryPlan plan) {
        if (autoArmor.isEnabled() && equipArmor(screen, plan)) return true;
        if (sortHotbar.isEnabled() && sortHotbar(screen, plan, false)) return true;
        if (mergeStacks.isEnabled() && mergeStacks(screen, plan)) return true;
        return cleanInventory.isEnabled() && discardOne(screen, plan);
    }

    private boolean equipArmor(AbstractContainerScreen<?> screen, InventoryPlan plan) {
        for (EquipmentSlot equipmentSlot : ARMOR_SLOTS) {
            ArmorEvaluation.Piece best = plan.armor().get(equipmentSlot);
            if (best == null || best.equipped()) continue;
            Slot source = slotById(best.slotId());
            Slot target = slotById(InventoryUtils.getArmorScreenSlot(equipmentSlot));
            if (mc.player != null && (source == null || target == null || source == target || !matches(source.getItem(), best.stack())
                    || source.getItem().getCount() != 1
                    || source.container != mc.player.getInventory() || source.getContainerSlot() >= 36
                    || isIgnored(source) || !source.mayPickup(mc.player) || !target.mayPickup(mc.player)
                    || !target.mayPlace(source.getItem()) || target.getItem().is(Items.ELYTRA))) continue;
            int sourceIndex = 0;
            if (source != null) {
                sourceIndex = source.getContainerSlot();
            }
            if (sourceIndex < 9) {
                if (click(screen, target, sourceIndex, ClickType.SWAP)) return true;
            } else if (target != null && (target.getItem().isEmpty() || source.mayPlace(target.getItem()))) {
                // Old armor returns to the source, including when the inventory is full.
                return exchangeWithCursor(screen, source, target);
            }
        }
        return false;
    }

    private boolean sortHotbar(AbstractContainerScreen<?> screen, InventoryPlan plan, boolean chestOnly) {
        for (Map.Entry<Integer, Slot> assignment : plan.assignments().entrySet()) {
            int destination = assignment.getKey();
            Slot source = assignment.getValue();
            boolean foreign = false;
            if (mc.player != null) {
                foreign = source.container != mc.player.getInventory();
            }
            if (foreign != chestOnly || !matchesPlan(plan, source) || !source.mayPickup(mc.player)) continue;
            if (!foreign && source.getContainerSlot() == destination) continue;
            ItemStack displaced = mc.player.getInventory().getItem(destination);
            if (!source.mayPlace(displaced) || displaced.getCount() > source.getMaxStackSize(displaced)) continue;
            if (foreign && !displaced.isEmpty()) {
                // Never put a useful player item into the chest to make room for an upgrade.
                Slot oldSlot = playerSlot(destination);
                if (oldSlot == null || !plan.disposable().contains(oldSlot)) {
                    Slot empty = emptyPlayerSlot(plan);
                    if (empty != null && click(screen, empty, destination, ClickType.SWAP)) return true;
                    continue;
                }
            }
            if (click(screen, source, destination, ClickType.SWAP)) return true;
        }
        return false;
    }

    private boolean collectFromChest(AbstractContainerScreen<?> screen, InventoryPlan plan) {
        if (chestQuickSwaps.isEnabled() && sortHotbar.isEnabled() && sortHotbar(screen, plan, true)) return true;
        List<Slot> collectable = plan.useful().stream()
                .filter(slot -> {
                    if (mc.player != null) {
                        return slot.container != mc.player.getInventory() && !slot.getItem().isEmpty();
                    }
                    return false;
                })
                .sorted(Comparator.comparingInt(this::collectionPriority).thenComparingInt(slot -> slot.index))
                .toList();
        for (Slot source : collectable) {
            if (mc.player != null && (!matchesPlan(plan, source) || !source.mayPickup(mc.player))) continue;
            Slot target = collectionTarget(plan, source.getItem());
            if (target == null) continue;
            if (hasIgnoredHotbar()) {
                // Shift-click chooses its own destinations, including otherwise protected slots.
                if (source.mayPlace(source.getItem()) || target.getMaxStackSize(source.getItem())
                        - target.getItem().getCount() >= source.getItem().getCount())
                    return exchangeWithCursor(screen, source, target);
            } else if (click(screen, source, 0, ClickType.QUICK_MOVE)) return true;
        }
        if (!collectable.isEmpty()) {
            emptyChestSinceTick = -1;
            if (mergeStacks.isEnabled() && mergeStacks(screen, plan)) return true;
            return onFull.is("Throw") && cleanInventory.isEnabled() && discardOne(screen, plan);
        }
        if (autoClose.isEnabled() && validContext(screen) && activeMenu.getCarried().isEmpty()) {
            if (mc.player != null) {
                // An empty initial client menu is not proof of an empty server-side chest.
                if (!chestContentsObserved) return false;
                if (emptyChestSinceTick < 0) {
                    emptyChestSinceTick = mc.player.tickCount;
                    return false;
                }
                if (mc.player.tickCount - emptyChestSinceTick < 2) return false;
                mc.player.closeContainer();
            }
            return true;
        }
        return false;
    }

    private int collectionPriority(Slot slot) {
        String category = ItemSelection.category(slot.getItem());
        if (category.startsWith("armor_")) return 0;
        if (ItemSelection.matchesPreference(slot.getItem(), "Weapon")) return 1;
        return category.startsWith("tool_") || category.startsWith("weapon_") ? 2 : 3;
    }

    private Slot emptyPlayerSlot(InventoryPlan plan) {
        return plan.entries().stream().filter(entry -> entry.playerOwned() && entry.inventoryIndex() >= 0
                && entry.inventoryIndex() < 36 && entry.stack().isEmpty() && !isIgnored(entry.slot()))
                .map(InventoryPlan.Entry::slot).filter(slot -> matchesPlan(plan, slot)).findFirst().orElse(null);
    }

    private Slot collectionTarget(InventoryPlan plan, ItemStack incoming) {
        return plan.entries().stream().filter(entry -> entry.playerOwned() && entry.inventoryIndex() >= 0
                        && entry.inventoryIndex() < 36 && !isIgnored(entry.slot()))
                .map(InventoryPlan.Entry::slot)
                .filter(slot -> matchesPlan(plan, slot) && slot.mayPlace(incoming)
                        && (slot.getItem().isEmpty() || ItemStack.isSameItemSameComponents(slot.getItem(), incoming))
                        && slot.getItem().getCount() < slot.getMaxStackSize(incoming)).min(Comparator.comparingInt((Slot slot) -> slot.getItem().isEmpty() ? 1 : 0)
                        .thenComparingInt(slot -> slot.index)).orElse(null);
    }

    private boolean hasIgnoredHotbar() {
        return slotItem1.is("Ignore") || slotItem2.is("Ignore") || slotItem3.is("Ignore")
                || slotItem4.is("Ignore") || slotItem5.is("Ignore") || slotItem6.is("Ignore")
                || slotItem7.is("Ignore") || slotItem8.is("Ignore") || slotItem9.is("Ignore");
    }

    private boolean mergeStacks(AbstractContainerScreen<?> screen, InventoryPlan plan) {
        List<Slot> candidates = plan.entries().stream()
                .filter(entry -> entry.playerOwned() && entry.inventoryIndex() >= 0 && entry.inventoryIndex() < 36)
                .map(InventoryPlan.Entry::slot)
                .filter(slot -> {
                    if (mc.player != null) {
                        return !isIgnored(slot) && matchesPlan(plan, slot) && slot.mayPickup(mc.player)
                                && slot.getItem().isStackable();
                    }
                    return false;
                })
                .sorted(Comparator.comparingInt((Slot slot) -> plan.assignments().containsValue(slot) ? 0 : 1)
                        .thenComparing(Comparator.comparingInt((Slot slot) -> slot.getItem().getCount()).reversed())
                        .thenComparingInt(slot -> slot.index)).toList();
        for (Slot target : candidates) {
            if (!plan.useful().contains(target)) continue;
            ItemStack stack = target.getItem();
            for (Slot source : candidates) {
                if (source == target || plan.assignments().containsValue(source)
                        || !ItemStack.isSameItemSameComponents(stack, source.getItem())
                        || stack.getCount() + source.getItem().getCount() > target.getMaxStackSize(stack)
                        || !target.mayPlace(source.getItem())) continue;
                // Pairwise merging cannot sweep crafting or Ignore slots.
                return exchangeWithCursor(screen, source, target);
            }
        }
        return false;
    }

    private boolean exchangeWithCursor(AbstractContainerScreen<?> screen, Slot source, Slot target) {
        if (!validContext(screen) || !activeMenu.getCarried().isEmpty()) return false;
        ItemStack sourceBefore = source.getItem().copy();
        if (!click(screen, source, 0, ClickType.PICKUP)) return false;
        if (!validContext(screen) || !matches(activeMenu.getCarried(), sourceBefore)) return true;
        click(screen, target, 0, ClickType.PICKUP);
        if (validContext(screen) && !activeMenu.getCarried().isEmpty()
                && source.mayPlace(activeMenu.getCarried())) click(screen, source, 0, ClickType.PICKUP);
        return true;
    }

    private boolean discardOne(AbstractContainerScreen<?> screen, InventoryPlan plan) {
        for (InventoryPlan.Entry entry : plan.entries()) {
            Slot slot = entry.slot();
            if (mc.player != null && entry.playerOwned() && entry.inventoryIndex() >= 0 && entry.inventoryIndex() < 36
                    && plan.disposable().contains(slot) && !isIgnored(slot) && matchesPlan(plan, slot)
                    && slot.mayPickup(mc.player) && click(screen, slot, 1, ClickType.THROW)) return true;
        }
        return false;
    }

    private boolean click(AbstractContainerScreen<?> screen, Slot slot, int button, ClickType type) {
        if (!validContext(screen) || slot.index < 0 || slot.index >= activeMenu.slots.size()
                || activeMenu.slots.get(slot.index) != slot) return false;
        if (mc.gameMode != null) {
            if (mc.player != null) {
                mc.gameMode.handleInventoryMouseClick(activeMenu.containerId, slot.index, button, type, mc.player);
            }
        }
        return true;
    }

    private boolean validContext(AbstractContainerScreen<?> screen) {
        return mc.player != null && mc.player == activePlayer && mc.gameMode != null
                && mc.level == activeLevel
                && mc.screen == screen && screen == activeScreen && screen.getMenu() == activeMenu
                && mc.player.containerMenu == activeMenu;
    }

    private Slot slotById(int id) {
        return activeMenu != null && id >= 0 && id < activeMenu.slots.size() ? activeMenu.slots.get(id) : null;
    }

    private Slot playerSlot(int inventoryIndex) {
        for (Slot slot : activeMenu.slots) {
            if (mc.player != null && slot.container == mc.player.getInventory() && slot.getContainerSlot() == inventoryIndex)
                return slot;
        }
        return null;
    }

    private boolean isIgnored(Slot slot) {
        if (mc.player != null && slot.container != mc.player.getInventory()) return false;
        int index = slot.getContainerSlot();
        if (index == 40) return offHand.is("None") || offHand.is("Ignore");
        if (index < 0 || index >= 9) return false;
        ModeSetting[] settings = {slotItem1, slotItem2, slotItem3, slotItem4, slotItem5,
                slotItem6, slotItem7, slotItem8, slotItem9};
        return settings[index].is("Ignore");
    }

    private boolean matchesPlan(InventoryPlan plan, Slot slot) {
        for (InventoryPlan.Entry entry : plan.entries()) {
            if (entry.slot() == slot) return matches(slot.getItem(), entry.stack());
        }
        return false;
    }

    private static boolean matches(ItemStack first, ItemStack second) {
        return first.getCount() == second.getCount() && ItemStack.isSameItemSameComponents(first, second);
    }

    private void updateHighlights(InventoryPlan plan, boolean chest) {
        highlights.clear();
        if (!highlightsVisible()) return;
        for (InventoryPlan.Entry entry : plan.entries()) {
            Slot slot = entry.slot();
            if (entry.stack().isEmpty() || (entry.playerOwned() && entry.inventoryIndex() >= 36)) continue;
            String category = entry.category();
            boolean garbage = plan.disposable().contains(slot)
                    && (highlightUnknown.isEnabled() || !category.equals("other"));
            // Ordinary retained supplies and server items need no green frame in the inventory.
            boolean useful = plan.selected().contains(slot) && (chest && !entry.playerOwned()
                    || category.startsWith("armor_") || ItemSelection.isSingle(category)
                    || plan.assignments().containsValue(slot));
            if (useful || garbage) highlights.put(slot, new Highlight(entry.stack(), useful));
        }
    }

    public int getSlotHighlightColor(Slot slot) {
        if (!isEnabled() || !highlightsVisible() || mc.screen != activeScreen
                || !slot.isActive() || slot.getItem().isEmpty()) return 0;
        Highlight highlight = highlights.get(slot);
        if (highlight == null || !matches(slot.getItem(), highlight.stack())) return 0;
        if (highlight.useful() ? !highlightUseful.isEnabled() : !highlightGarbage.isEnabled()) return 0;
        int alpha = Math.round(highlightOpacity.getValue().floatValue() * 255.0F / 100.0F);
        return (alpha << 24) | ((highlight.useful() ? usefulColor.getColor() : garbageColor.getColor()) & 0xFFFFFF);
    }

    /** A one-pixel border by default, drawn before tooltips. */
    public void renderSlotHighlight(GuiGraphics graphics, Slot slot) {
        int color = getSlotHighlightColor(slot);
        if (color == 0 || (color >>> 24) == 0) return;
        int x = slot.x;
        int y = slot.y;
        if (highlightStyle.is("Fill")) graphics.fill(x, y, x + 16, y + 16, color);
        else {
            graphics.fill(x, y, x + 16, y + 1, color);
            graphics.fill(x, y + 15, x + 16, y + 16, color);
            graphics.fill(x, y + 1, x + 1, y + 15, color);
            graphics.fill(x + 15, y + 1, x + 16, y + 15, color);
        }
    }

    private boolean isChestScreen(AbstractContainerScreen<?> screen) {
        if (!(screen.getMenu() instanceof ChestMenu || screen.getMenu() instanceof ShulkerBoxMenu)) return false;
        if (!checkChestTitle.isEnabled()) return true;
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        return title.contains("chest") || title.contains("barrel") || title.contains("shulker")
                || title.contains("箱") || title.contains("储物") || title.contains("收纳") || title.contains("桶");
    }

    private long randomDelay() {
        long min = Math.round(Math.min(minDelay.getValue(), maxDelay.getValue()));
        long max = Math.round(Math.max(minDelay.getValue(), maxDelay.getValue()));
        return min == max ? min : ThreadLocalRandom.current().nextLong(min, max + 1);
    }

    private void clearState() {
        highlights.clear();
        activeScreen = null;
        activeMenu = null;
        activePlayer = null;
        activeLevel = null;
        nextActionAt = 0L;
        synchronizedContents = null;
        chestContentsObserved = false;
        chestStateId = 0;
        emptyChestSinceTick = -1;
        cachedPlan = null;
        planTick = 0;
    }

    private record Highlight(ItemStack stack, boolean useful) {}

    private record ContentsContext(AbstractContainerMenu menu, Player player, ClientLevel level) {}
}
