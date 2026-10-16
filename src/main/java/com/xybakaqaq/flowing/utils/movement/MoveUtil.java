package com.xybakaqaq.flowing.utils.movement;

import java.util.List;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

import com.xybakaqaq.flowing.render.gui.ClickGuiScreen;
import com.xybakaqaq.flowing.utils.input.KeyUtil;

/**
 * Movement-key plumbing for InvMove/Eagle: forces the movement {@link KeyMapping}s
 * to follow the physical keys while a screen is open (vanilla freezes them).
 */
public final class MoveUtil {

    private MoveUtil() {
    }

    /** Track mappings, not key codes: rebinding or unbinding takes effect immediately. */
    public static List<KeyMapping> createMovementKeys(Minecraft mc) {
        return List.of(mc.options.keyUp, mc.options.keyDown, mc.options.keyLeft,
                mc.options.keyRight, mc.options.keyJump, mc.options.keyShift);
    }

    /** Pushes the physical key state into the movement mappings (sneak optionally forced off). */
    public static void updateMovementKeys(Minecraft mc, List<KeyMapping> movementKeys, boolean passthroughSneak) {
        for (KeyMapping mapping : movementKeys) {
            if (mapping == mc.options.keyShift && !passthroughSneak) {
                KeyUtil.setLogicalKeyDown(mc, mapping, false);
                continue;
            }
            KeyUtil.setLogicalKeyDown(mc, mapping, KeyUtil.isPhysicalKeyPressed(mc, mapping));
        }
    }

    /** Re-syncs every movement mapping with the physical state (including sneak). */
    public static void restoreMovementKeys(Minecraft mc, List<KeyMapping> movementKeys) {
        if (mc == null) {
            return;
        }
        for (KeyMapping mapping : movementKeys) {
            // A released physical key does not cancel a player's manual toggle.
            if (!KeyUtil.isToggleKey(mc, mapping)) {
                KeyUtil.setLogicalKeyDown(mc, mapping, KeyUtil.isPhysicalKeyPressed(mc, mapping));
            }
        }
    }

    /** @return whether any movement mapping (optionally ignoring sneak) is held. */
    public static boolean isMoving(Minecraft mc, List<KeyMapping> movementKeys, boolean passthroughSneak) {
        for (KeyMapping mapping : movementKeys) {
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
        if (screen == null || screen instanceof ChatScreen || screen instanceof ClickGuiScreen) {
            return false;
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
        if (mc.player == null) {
            return false;
        }
        return Math.abs(mc.player.input.getMoveVector().x) > 0.01F
                || Math.abs(mc.player.input.getMoveVector().y) > 0.01F;
    }

    /** @return whether any of the four direction mappings is logically held. */
    public static boolean isPressingMovementKeys(Minecraft mc) {
        return mc.options.keyUp.isDown() || mc.options.keyDown.isDown() || mc.options.keyLeft.isDown() || mc.options.keyRight.isDown();
    }

}
