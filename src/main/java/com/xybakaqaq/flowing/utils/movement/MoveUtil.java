package com.xybakaqaq.flowing.utils.movement;

import java.util.LinkedHashMap;
import java.util.Map;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

import com.xybakaqaq.flowing.render.gui.clickgui.ClickGuiScreen;

/**
 * Movement-key plumbing for InvMove/Eagle: forces the movement {@link KeyMapping}s
 * to follow the physical keys while a screen is open (vanilla freezes them).
 */
public final class MoveUtil {

    private MoveUtil() {
    }

    /** Builds the movement key mappings with their bound GLFW key codes. */
    public static Map<KeyMapping, Integer> createMovementKeyMap(Minecraft mc) {
        Map<KeyMapping, Integer> movementKeys = new LinkedHashMap<>();
        if (mc.options == null) {
            return movementKeys;
        }
        addMovementKey(movementKeys, mc.options.keyUp);
        addMovementKey(movementKeys, mc.options.keyDown);
        addMovementKey(movementKeys, mc.options.keyLeft);
        addMovementKey(movementKeys, mc.options.keyRight);
        addMovementKey(movementKeys, mc.options.keyJump);
        addMovementKey(movementKeys, mc.options.keyShift);
        return movementKeys;
    }

    /** Pushes the physical key state into the movement mappings (sneak optionally forced off). */
    public static void updateMovementKeys(Minecraft mc, Map<KeyMapping, Integer> movementKeys, boolean passthroughSneak) {
        if (mc.getWindow() == null || mc.options == null) {
            return;
        }
        long window = mc.getWindow().getWindow();
        for (Map.Entry<KeyMapping, Integer> entry : movementKeys.entrySet()) {
            KeyMapping mapping = entry.getKey();
            if (mapping == mc.options.keyShift && !passthroughSneak) {
                mapping.setDown(false);
                continue;
            }
            mapping.setDown(InputConstants.isKeyDown(window, entry.getValue()));
        }
    }

    /** Re-syncs every movement mapping with the physical state (including sneak). */
    public static void restoreMovementKeys(Minecraft mc, Map<KeyMapping, Integer> movementKeys) {
        if (mc == null || mc.getWindow() == null) {
            return;
        }
        long window = mc.getWindow().getWindow();
        for (Map.Entry<KeyMapping, Integer> entry : movementKeys.entrySet()) {
            entry.getKey().setDown(InputConstants.isKeyDown(window, entry.getValue()));
        }
    }

    /** @return whether any movement mapping (optionally ignoring sneak) is held. */
    public static boolean isMoving(Minecraft mc, Map<KeyMapping, Integer> movementKeys, boolean passthroughSneak) {
        if (mc.options == null) {
            return false;
        }
        for (Map.Entry<KeyMapping, Integer> entry : movementKeys.entrySet()) {
            KeyMapping mapping = entry.getKey();
            if (mapping == mc.options.keyShift && !passthroughSneak) {
                continue;
            }
            if (mapping.isDown()) {
                return true;
            }
        }
        return false;
    }

    /** @return whether InvMove should drive movement keys while this screen is open. */
    public static boolean shouldHandleScreen(Screen screen, boolean inventoryOnly) {
        if (screen == null || screen instanceof ChatScreen) {
            return false;
        }
        if (screen instanceof ClickGuiScreen) {
            return true;
        }
        if (!(screen instanceof AbstractContainerScreen<?>)) {
            return !inventoryOnly;
        }
        if (!inventoryOnly) {
            return true;
        }
        return isPlayerInventoryScreen(screen);
    }

    /** @return whether this screen is a container screen InvMove acts on. */
    public static boolean shouldAffectHandledScreen(Screen screen, boolean inventoryOnly) {
        if (!(screen instanceof AbstractContainerScreen<?>)) {
            return false;
        }
        if (!inventoryOnly) {
            return true;
        }
        return isPlayerInventoryScreen(screen);
    }

    public static boolean isPlayerInventoryScreen(Screen screen) {
        return screen instanceof InventoryScreen || screen instanceof CreativeModeInventoryScreen;
    }

    /** @return whether the player is currently producing movement input. */
    public static boolean isInputtingMovement(Minecraft mc) {
        if (mc.player == null || mc.player.input == null) {
            return false;
        }
        return Math.abs(mc.player.input.getMoveVector().x) > 0.01F
                || Math.abs(mc.player.input.getMoveVector().y) > 0.01F;
    }

    /** @return whether any of the four direction mappings is logically held. */
    public static boolean isPressingMovementKeys(Minecraft mc) {
        return mc.options != null && (mc.options.keyUp.isDown() || mc.options.keyDown.isDown()
                || mc.options.keyLeft.isDown() || mc.options.keyRight.isDown());
    }

    private static void addMovementKey(Map<KeyMapping, Integer> movementKeys, KeyMapping mapping) {
        InputConstants.Key key = mapping.getKey();
        if (key.getType() != InputConstants.Type.KEYSYM || key.getValue() < 0) {
            return;
        }
        movementKeys.put(mapping, key.getValue());
    }
}
