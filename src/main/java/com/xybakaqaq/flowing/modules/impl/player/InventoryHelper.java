package com.xybakaqaq.flowing.modules.impl.player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.inventory.InventoryUtils;

/**
 * InventoryHelper: chest stealer, auto-armor, hotbar layout and garbage
 * cleanup, plus useful/garbage slot highlighting. Ported from the Fabric
 * Flowing. Bound to J by default.
 */
public class InventoryHelper extends Module {
    private static final double SCORE_EPSILON = 0.0001D;

    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Visual", "Visual", "Manual", "Auto"));
    private final BooleanSetting stealer = addSetting(new BooleanSetting("Stealer", true));
    private final NumberSetting minDelay = addSetting(new NumberSetting("MinDelay", 150, 0, 1000, 10));
    private final NumberSetting maxDelay = addSetting(new NumberSetting("MaxDelay", 250, 0, 1000, 10));
    private final BooleanSetting autoClose = addSetting(new BooleanSetting("AutoClose", true));
    private final BooleanSetting pauseWhileMoving = addSetting(new BooleanSetting("PauseMoving", true));
    private final BooleanSetting checkTools = addSetting(new BooleanSetting("CheckTools", true));

    private final ModeSetting highlightStyle = addSetting(new ModeSetting("HighlightStyle", "Border", "Border", "Fill", "Off"));
    private final BooleanSetting highlightUseful = addSetting(new BooleanSetting("HighlightUseful", true));
    private final BooleanSetting highlightGarbage = addSetting(new BooleanSetting("HighlightGarbage", true));
    private final BooleanSetting highlightUnknown = addSetting(new BooleanSetting("HighlightUnknown", false));
    private final NumberSetting highlightOpacity = addSetting(new NumberSetting("HighlightOpacity", 60, 0, 100, 5));
    private final ColorSetting usefulColor = addSetting(new ColorSetting("UsefulColor", 0xFF65CC91));
    private final ColorSetting garbageColor = addSetting(new ColorSetting("GarbageColor", 0xFFE08A8A));

    private static final String[] SLOT_ITEMS = {"None", "Sword", "Pickaxe", "Axe", "Shovel", "Bow",
            "Crossbow", "Block", "GoldenApple", "Pearl", "Arrow", "Throwable"};
    private final ModeSetting slotItem1 = addSetting(new ModeSetting("SlotItem1", "Sword", SLOT_ITEMS));
    private final ModeSetting slotItem2 = addSetting(new ModeSetting("SlotItem2", "GoldenApple", SLOT_ITEMS));
    private final ModeSetting slotItem3 = addSetting(new ModeSetting("SlotItem3", "Pickaxe", SLOT_ITEMS));
    private final ModeSetting slotItem4 = addSetting(new ModeSetting("SlotItem4", "Axe", SLOT_ITEMS));
    private final ModeSetting slotItem5 = addSetting(new ModeSetting("SlotItem5", "Bow", SLOT_ITEMS));
    private final ModeSetting slotItem6 = addSetting(new ModeSetting("SlotItem6", "Pearl", SLOT_ITEMS));
    private final ModeSetting slotItem7 = addSetting(new ModeSetting("SlotItem7", "None", SLOT_ITEMS));
    private final ModeSetting slotItem8 = addSetting(new ModeSetting("SlotItem8", "None", SLOT_ITEMS));
    private final ModeSetting slotItem9 = addSetting(new ModeSetting("SlotItem9", "Block", SLOT_ITEMS));
    private final ModeSetting offHand = addSetting(new ModeSetting("OffHand", "Block",
            "None", "Shield", "Totem", "Arrow", "Block", "GoldenApple", "WindCharge"));

    private final Set<Slot> usefulSlots = new HashSet<>();
    private final Set<Slot> garbageSlots = new HashSet<>();
    private final Deque<InventoryAction> pendingActions = new ArrayDeque<>();
    private AbstractContainerScreen<?> highlightedScreen;

    private int queuedSyncId = -1;
    private long nextActionAt = 0L;

    public InventoryHelper() {
        super("InventoryHelper", "Chest stealer and inventory organizer", Category.PLAYER, GLFW.GLFW_KEY_J);
        group("General", mode, checkTools);
        group("Actions", minDelay, maxDelay, pauseWhileMoving);
        for (Setting<?> setting : new Setting<?>[]{minDelay, maxDelay, pauseWhileMoving}) {
            setting.visibleWhen(() -> !mode.is("Visual"));
        }
        group("Stealer", stealer, autoClose);
        stealer.visibleWhen(() -> !mode.is("Visual"));
        autoClose.visibleWhen(() -> !mode.is("Visual") && stealer.isEnabled());
        group("Highlight", highlightStyle, highlightUseful, highlightGarbage, highlightUnknown,
                highlightOpacity, usefulColor, garbageColor);
        highlightStyle.visibleWhen(() -> !mode.is("Auto"));
        for (Setting<?> setting : new Setting<?>[]{highlightUseful, highlightGarbage, highlightOpacity}) {
            setting.visibleWhen(this::highlightsVisible);
        }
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
    protected void onDisable() {
        clearState();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.gameMode == null) {
            clearState();
            return;
        }
        if (!(mc.screen instanceof AbstractContainerScreen<?> screen)) {
            clearState();
            return;
        }
        if (!highlightsVisible()) {
            clearHighlights();
        } else {
            updateHelpers(mc.player, screen);
        }

        if (mode.is("Visual")) {
            pendingActions.clear();
            queuedSyncId = -1;
            nextActionAt = 0L;
            return;
        }

        if (screen.getMenu().containerId != queuedSyncId) {
            pendingActions.clear();
            queuedSyncId = -1;
            nextActionAt = 0L;
        }
        if (pauseWhileMoving.isEnabled() && InvMove.shouldPauseInventoryActions()) {
            return;
        }

        if (pendingActions.isEmpty()) {
            if (stealer.isEnabled() && isChestScreen(screen)) {
                queueStealerActions(screen);
            } else if (screen instanceof InventoryScreen inventoryScreen) {
                queueInventoryActions(inventoryScreen);
            }
        }

        processPendingActions(screen);
    }

    /** @return the highlight ARGB for the slot, or 0 for none. Called from the screen render event. */
    public int getSlotHighlightColor(Slot slot) {
        if (!isEnabled() || !highlightsVisible() || mc.screen != highlightedScreen
                || !slot.isActive() || slot.getItem().isEmpty()) {
            return 0;
        }
        int alpha = Math.round(highlightOpacity.getValue().floatValue() * 255.0F / 100.0F);
        if (alpha == 0) return 0;
        if (highlightUseful.isEnabled() && usefulSlots.contains(slot)) {
            return (alpha << 24) | (usefulColor.getColor() & 0xFFFFFF);
        }
        if (highlightGarbage.isEnabled() && garbageSlots.contains(slot)) {
            return (alpha << 24) | (garbageColor.getColor() & 0xFFFFFF);
        }
        return 0;
    }

    /** Render before tooltips; the default one-pixel outline keeps item icons readable. */
    public void renderSlotHighlight(GuiGraphics graphics, Slot slot) {
        int color = getSlotHighlightColor(slot);
        if (color == 0) return;
        int x = slot.x;
        int y = slot.y;
        if (highlightStyle.is("Fill")) {
            graphics.fill(x, y, x + 16, y + 16, color);
        } else {
            graphics.fill(x, y, x + 16, y + 1, color);
            graphics.fill(x, y + 15, x + 16, y + 16, color);
            graphics.fill(x, y + 1, x + 1, y + 15, color);
            graphics.fill(x + 15, y + 1, x + 16, y + 15, color);
        }
    }

    private void processPendingActions(AbstractContainerScreen<?> screen) {
        if (pendingActions.isEmpty()) {
            return;
        }
        if (queuedSyncId != screen.getMenu().containerId) {
            pendingActions.clear();
            queuedSyncId = -1;
            return;
        }
        long now = System.currentTimeMillis();
        if (now < nextActionAt) {
            return;
        }
        InventoryAction action = pendingActions.pollFirst();
        if (action == null) {
            return;
        }
        action.execute(screen);
        nextActionAt = now + randomDelay();
        if (pendingActions.isEmpty()) {
            queuedSyncId = -1;
        }
    }

    private void queueStealerActions(AbstractContainerScreen<?> screen) {
        Player player = mc.player;
        Map<String, Double> bestScores = initBestScores(player);
        List<InventoryAction> actions = new ArrayList<>();

        for (Slot slot : screen.getMenu().slots) {
            if (slot.container == player.getInventory()) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            String category = getItemCategory(stack);
            if (!checkTools.isEnabled() && InventoryUtils.isMiningToolCategory(category)) {
                continue;
            }
            if (category.equals("food")) {
                continue;
            }

            boolean shouldTake;
            if (category.equals("other") || category.equals("block") || category.equals("valuable") || category.equals("potion")) {
                shouldTake = true;
            } else {
                double currentScore = calculateScore(player, stack);
                double playerBest = bestScores.getOrDefault(category, -1.0D);
                shouldTake = currentScore > playerBest + SCORE_EPSILON;
                if (shouldTake) {
                    bestScores.put(category, currentScore);
                }
            }

            if (shouldTake) {
                actions.add(InventoryAction.click(screen.getMenu().containerId, slot.index, 0, ClickType.QUICK_MOVE));
            }
        }

        if (autoClose.isEnabled()) {
            actions.add(InventoryAction.closeScreen());
        }
        if (actions.isEmpty()) {
            return;
        }

        pendingActions.addAll(actions);
        queuedSyncId = screen.getMenu().containerId;
        nextActionAt = 0L;
    }

    private void queueInventoryActions(InventoryScreen screen) {
        Player player = mc.player;
        List<InventoryAction> actions = new ArrayList<>();
        actions.addAll(buildAutoArmorActions(player, screen));
        actions.addAll(buildCleanupActions(player));
        if (actions.isEmpty()) {
            return;
        }

        pendingActions.addAll(actions);
        queuedSyncId = screen.getMenu().containerId;
        nextActionAt = 0L;
    }

    private List<InventoryAction> buildAutoArmorActions(Player player, InventoryScreen screen) {
        Map<EquipmentSlot, Slot> bestArmorSlots = new LinkedHashMap<>();

        for (Slot slot : screen.getMenu().slots) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty() || stack.get(DataComponents.EQUIPPABLE) == null) {
                continue;
            }
            EquipmentSlot equipmentSlot = stack.get(DataComponents.EQUIPPABLE).slot();
            if (!InventoryUtils.isArmorSlot(equipmentSlot)) {
                continue;
            }
            Slot currentBest = bestArmorSlots.get(equipmentSlot);
            if (currentBest == null || isBetterArmor(player, stack, currentBest.getItem())) {
                bestArmorSlots.put(equipmentSlot, slot);
            }
        }

        List<InventoryAction> actions = new ArrayList<>();
        int syncId = screen.getMenu().containerId;
        for (Map.Entry<EquipmentSlot, Slot> entry : bestArmorSlots.entrySet()) {
            EquipmentSlot equipmentSlot = entry.getKey();
            Slot sourceSlot = entry.getValue();

            ItemStack currentArmor = player.getItemBySlot(equipmentSlot);
            ItemStack candidate = sourceSlot.getItem();
            if (!currentArmor.isEmpty() && !isBetterArmor(player, candidate, currentArmor)) {
                continue;
            }

            if (!currentArmor.isEmpty()) {
                int armorSlot = InventoryUtils.getArmorScreenSlot(equipmentSlot);
                if (armorSlot != -1) {
                    actions.add(InventoryAction.click(syncId, armorSlot, 1, ClickType.THROW));
                }
            }
            actions.add(InventoryAction.click(syncId, sourceSlot.index, 0, ClickType.QUICK_MOVE));
        }

        return actions;
    }

    private List<InventoryAction> buildCleanupActions(Player player) {
        List<InventoryAction> actions = new ArrayList<>();
        Map<String, Integer> bestSlotPerCategory = new HashMap<>();
        Map<String, Double> bestScorePerCategory = new HashMap<>();
        Set<Integer> toDispose = new HashSet<>();
        Set<Integer> assigned = new HashSet<>();

        for (int index = 0; index < 36; index++) {
            ItemStack stack = player.getInventory().getItem(index);
            if (stack.isEmpty()) {
                continue;
            }
            String category = getItemCategory(stack);
            double score = calculateScore(player, stack);

            if (category.startsWith("tool_") || category.startsWith("weapon_") || category.startsWith("armor_")) {
                if (!checkTools.isEnabled() && InventoryUtils.isMiningToolCategory(category)) {
                    continue;
                }
                Double bestScore = bestScorePerCategory.get(category);
                if (bestScore == null || score > bestScore + SCORE_EPSILON) {
                    Integer previous = bestSlotPerCategory.put(category, index);
                    bestScorePerCategory.put(category, score);
                    if (previous != null) {
                        toDispose.add(previous);
                    }
                } else {
                    toDispose.add(index);
                }
            } else if (category.equals("other") && !InventoryUtils.isCleanerWhitelisted(stack.getItem())) {
                toDispose.add(index);
            }
        }

        ModeSetting[] slotSettings = {
                slotItem1, slotItem2, slotItem3, slotItem4, slotItem5,
                slotItem6, slotItem7, slotItem8, slotItem9
        };

        for (int hotbar = 0; hotbar < 9; hotbar++) {
            String preference = slotSettings[hotbar].getValue();
            if ("None".equals(preference)) {
                continue;
            }
            String targetCategory = InventoryUtils.preferenceToCategory(preference);
            if (targetCategory == null) {
                continue;
            }

            ItemStack currentHotbarStack = player.getInventory().getItem(hotbar);
            int bestIndex = -1;
            double bestScore = -1.0D;
            for (int index = 0; index < 36; index++) {
                if (assigned.contains(index)) {
                    continue;
                }
                ItemStack stack = player.getInventory().getItem(index);
                if (stack.isEmpty() || !targetCategory.equals(getItemCategory(stack))) {
                    continue;
                }
                double score = calculateScore(player, stack);
                if (score > bestScore + SCORE_EPSILON) {
                    bestScore = score;
                    bestIndex = index;
                }
            }

            if (!currentHotbarStack.isEmpty() && targetCategory.equals(getItemCategory(currentHotbarStack))) {
                double currentScore = calculateScore(player, currentHotbarStack);
                if (bestIndex == -1 || currentScore >= bestScore - SCORE_EPSILON) {
                    assigned.add(hotbar);
                    continue;
                }
            }

            if (bestIndex == -1 || bestIndex == hotbar) {
                if (bestIndex == hotbar) {
                    assigned.add(hotbar);
                }
                continue;
            }

            assigned.add(bestIndex);
            actions.add(InventoryAction.click(0, InventoryUtils.toScreenSlot(bestIndex), hotbar, ClickType.SWAP));
        }

        String offHandPreference = offHand.getValue();
        if (!"None".equals(offHandPreference) && !InventoryUtils.matchesOffHandPreference(player.getOffhandItem(), offHandPreference)) {
            for (int index = 0; index < 36; index++) {
                if (assigned.contains(index)) {
                    continue;
                }
                ItemStack stack = player.getInventory().getItem(index);
                if (stack.isEmpty() || !InventoryUtils.matchesOffHandPreference(stack, offHandPreference)) {
                    continue;
                }
                assigned.add(index);
                actions.add(InventoryAction.click(0, InventoryUtils.toScreenSlot(index), 40, ClickType.SWAP));
                break;
            }
        }

        for (int index : toDispose) {
            if (assigned.contains(index)) {
                continue;
            }
            actions.add(InventoryAction.click(0, InventoryUtils.toScreenSlot(index), 1, ClickType.THROW));
        }

        return actions;
    }

    private void updateHelpers(Player player, AbstractContainerScreen<?> screen) {
        clearHighlights();
        highlightedScreen = screen;

        if (player.isCreative() || player.isSpectator()) {
            return;
        }

        Map<String, BestItem> bestItems = findBestItems(player);
        boolean chest = isChestScreen(screen);
        for (Slot slot : screen.getMenu().slots) {
            // Crafting inputs/results and other interactive container slots are not storage.
            if (!slot.isActive() || (slot.container != player.getInventory() && !chest)) {
                continue;
            }
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            String category = getItemCategory(stack);
            if (!checkTools.isEnabled() && InventoryUtils.isMiningToolCategory(category)) {
                continue;
            }
            ItemLevel level = getItemLevel(player, stack, slot, category, bestItems);
            if (level == ItemLevel.BETTER) {
                usefulSlots.add(slot);
            } else if (level == ItemLevel.GARBAGE) {
                garbageSlots.add(slot);
            }
        }
    }

    private ItemLevel getItemLevel(Player player, ItemStack stack, Slot slot, String category,
                                  Map<String, BestItem> bestItems) {
        boolean playerSlot = slot.container == player.getInventory();
        // Equipped armor and the offhand are retained, not ordinary cleanup candidates.
        if (playerSlot && slot.getContainerSlot() >= 36) {
            return ItemLevel.NORMAL;
        }
        if (category.equals("other") && !InventoryUtils.isCleanerWhitelisted(stack.getItem())) {
            return highlightUnknown.isEnabled() ? ItemLevel.GARBAGE : ItemLevel.NORMAL;
        }
        if (!category.startsWith("tool_") && !category.startsWith("weapon_") && !category.startsWith("armor_")) {
            return ItemLevel.NORMAL;
        }

        double currentScore = calculateScore(player, stack);
        BestItem best = bestItems.get(category);
        double playerMax = best == null ? -1.0D : best.score();

        if (playerSlot) {
            if (best != null && slot.getContainerSlot() == best.inventoryIndex()) {
                return ItemLevel.BETTER;
            }
            return ItemLevel.GARBAGE;
        }

        return currentScore > playerMax + SCORE_EPSILON ? ItemLevel.BETTER : ItemLevel.GARBAGE;
    }

    /** One inventory pass per update, including equipped items before ordinary inventory ties. */
    private Map<String, BestItem> findBestItems(Player player) {
        Map<String, BestItem> best = new HashMap<>();
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND}) {
            addBestItem(player, best, player.getItemBySlot(slot), -1);
        }
        for (int index = 0; index < 36; index++) {
            addBestItem(player, best, player.getInventory().getItem(index), index);
        }
        return best;
    }

    private void addBestItem(Player player, Map<String, BestItem> best, ItemStack stack, int index) {
        if (stack.isEmpty()) return;
        String category = getItemCategory(stack);
        if (!category.startsWith("tool_") && !category.startsWith("weapon_") && !category.startsWith("armor_")) return;
        if (!checkTools.isEnabled() && InventoryUtils.isMiningToolCategory(category)) return;
        double score = calculateScore(player, stack);
        BestItem previous = best.get(category);
        if (previous == null || score > previous.score() + SCORE_EPSILON) {
            best.put(category, new BestItem(score, index));
        }
    }

    private record BestItem(double score, int inventoryIndex) {}

    private Map<String, Double> initBestScores(Player player) {
        Map<String, Double> scores = new HashMap<>();
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            InventoryUtils.addBestScore(player, scores, stack);
        }
        for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            InventoryUtils.addBestScore(player, scores, player.getItemBySlot(slot));
        }
        InventoryUtils.addBestScore(player, scores, player.getOffhandItem());
        return scores;
    }

    private double calculateScore(Player player, ItemStack stack) {
        return InventoryUtils.calculateScore(player, stack);
    }

    private String getItemCategory(ItemStack stack) {
        return InventoryUtils.getHelperItemCategory(stack);
    }

    private boolean isChestScreen(AbstractContainerScreen<?> screen) {
        if (screen instanceof InventoryScreen || screen instanceof CreativeModeInventoryScreen) {
            return false;
        }
        if (!(screen.getMenu() instanceof ChestMenu)) {
            return false;
        }
        String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
        return title.contains("chest")
                || title.contains("箱")
                || title.contains("储物")
                || title.contains("收纳");
    }

    private boolean isBetterArmor(Player player, ItemStack candidate, ItemStack current) {
        return InventoryUtils.calculateArmorScore(player, candidate)
                > InventoryUtils.calculateArmorScore(player, current) + SCORE_EPSILON;
    }

    private long randomDelay() {
        double min = Math.min(minDelay.getValue(), maxDelay.getValue());
        double max = Math.max(minDelay.getValue(), maxDelay.getValue());
        if (max <= min) {
            return Math.round(min);
        }
        return Math.round(ThreadLocalRandom.current().nextDouble(min, max));
    }

    private void clearState() {
        clearHighlights();
        pendingActions.clear();
        queuedSyncId = -1;
        nextActionAt = 0L;
    }

    private void clearHighlights() {
        usefulSlots.clear();
        garbageSlots.clear();
        highlightedScreen = null;
    }

    private enum ItemLevel {
        BETTER,
        NORMAL,
        GARBAGE
    }

    private record InventoryAction(ActionType type, int syncId, int slotId, int button, ClickType clickType) {
        private static InventoryAction click(int syncId, int slotId, int button, ClickType clickType) {
            return new InventoryAction(ActionType.CLICK, syncId, slotId, button, clickType);
        }

        private static InventoryAction closeScreen() {
            return new InventoryAction(ActionType.CLOSE_SCREEN, -1, -1, 0, null);
        }

        private void execute(AbstractContainerScreen<?> screen) {
            Minecraft mc = Minecraft.getInstance();
            if (type == ActionType.CLOSE_SCREEN) {
                if (mc.player != null) {
                    mc.player.closeContainer();
                }
                return;
            }
            if (mc.gameMode == null || mc.player == null) {
                return;
            }
            int actualSyncId = syncId >= 0 ? syncId : screen.getMenu().containerId;
            mc.gameMode.handleInventoryMouseClick(actualSyncId, slotId, button, clickType, mc.player);
        }
    }

    private enum ActionType {
        CLICK,
        CLOSE_SCREEN
    }
}
