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
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.InventoryUtils;

/**
 * InventoryHelper: chest stealer, auto-armor, hotbar layout and garbage
 * cleanup, plus useful/garbage slot highlighting. Ported from the Fabric
 * Flowing. Bound to J by default.
 */
public class InventoryHelper extends Module {
    private static final int USEFUL_COLOR = 0x5000FF00;
    private static final int GARBAGE_COLOR = 0x50FF0000;
    private static final double SCORE_EPSILON = 0.0001D;

    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Visual", "Visual", "Manual", "Auto"));
    private final BooleanSetting stealer = addSetting(new BooleanSetting("Stealer", true));
    private final NumberSetting minDelay = addSetting(new NumberSetting("MinDelay", 150, 0, 1000, 10));
    private final NumberSetting maxDelay = addSetting(new NumberSetting("MaxDelay", 250, 0, 1000, 10));
    private final BooleanSetting autoClose = addSetting(new BooleanSetting("AutoClose", true));
    private final BooleanSetting pauseWhileMoving = addSetting(new BooleanSetting("PauseMoving", true));
    private final BooleanSetting checkTools = addSetting(new BooleanSetting("CheckTools", true));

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

    private final Set<Integer> usefulSlots = new HashSet<>();
    private final Set<Integer> garbageSlots = new HashSet<>();
    private final Deque<InventoryAction> pendingActions = new ArrayDeque<>();

    private int queuedSyncId = -1;
    private long nextActionAt = 0L;

    public InventoryHelper() {
        super("InventoryHelper", "Chest stealer and inventory organizer", Category.PLAYER, GLFW.GLFW_KEY_J);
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
        if (pauseWhileMoving.isEnabled() && InvMove.shouldPauseInventoryActions()) {
            return;
        }

        if (mode.is("Auto")) {
            usefulSlots.clear();
            garbageSlots.clear();
        } else {
            updateHelpers(mc.player, screen.getMenu().slots);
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
        if (!isEnabled()) {
            return 0;
        }
        if (usefulSlots.contains(slot.index)) {
            return USEFUL_COLOR;
        }
        if (garbageSlots.contains(slot.index)) {
            return GARBAGE_COLOR;
        }
        return 0;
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

    private void updateHelpers(Player player, List<Slot> slots) {
        usefulSlots.clear();
        garbageSlots.clear();

        if (player.isCreative() || player.isSpectator()) {
            return;
        }

        for (Slot slot : slots) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                continue;
            }
            String category = getItemCategory(stack);
            if (!checkTools.isEnabled() && InventoryUtils.isMiningToolCategory(category)) {
                continue;
            }
            ItemLevel level = getItemLevel(player, stack, slot);
            if (level == ItemLevel.BETTER) {
                usefulSlots.add(slot.index);
            } else if (level == ItemLevel.GARBAGE) {
                garbageSlots.add(slot.index);
            }
        }
    }

    private ItemLevel getItemLevel(Player player, ItemStack stack, Slot slot) {
        String category = getItemCategory(stack);

        if (category.equals("other") && !InventoryUtils.isCleanerWhitelisted(stack.getItem())) {
            return ItemLevel.GARBAGE;
        }
        if (!category.startsWith("tool_") && !category.startsWith("weapon_") && !category.startsWith("armor_")) {
            return ItemLevel.NORMAL;
        }

        double currentScore = calculateScore(player, stack);
        double playerMax = InventoryUtils.getPlayerMaxScore(player, category);

        if (slot.container == player.getInventory()) {
            int bestSlot = InventoryUtils.getBestPlayerInventorySlot(player, category);
            if (slot.getContainerSlot() == bestSlot && currentScore > 0.0D && Math.abs(currentScore - playerMax) < SCORE_EPSILON) {
                return ItemLevel.BETTER;
            }
            return ItemLevel.GARBAGE;
        }

        return currentScore > playerMax + SCORE_EPSILON ? ItemLevel.BETTER : ItemLevel.GARBAGE;
    }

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
        MenuType<?> type = screen.getMenu().getType();
        if (type != MenuType.GENERIC_9x1
                && type != MenuType.GENERIC_9x2
                && type != MenuType.GENERIC_9x3
                && type != MenuType.GENERIC_9x4
                && type != MenuType.GENERIC_9x5
                && type != MenuType.GENERIC_9x6) {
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
        usefulSlots.clear();
        garbageSlots.clear();
        pendingActions.clear();
        queuedSyncId = -1;
        nextActionAt = 0L;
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
