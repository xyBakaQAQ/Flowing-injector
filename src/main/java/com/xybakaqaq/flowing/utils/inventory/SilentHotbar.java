package com.xybakaqaq.flowing.utils.inventory;

import java.util.function.Function;

import com.xybakaqaq.flowing.modules.impl.player.AutoTool;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Keeps the interaction slot separate from the player's visible hotbar selection. */
public final class SilentHotbar {
    private static LocalPlayer session;
    private static ClientLevel level;
    private static ClientPacketListener connection;
    private static Selection selection;
    private static long tick;

    private SilentHotbar() {}

    /** Install JDK-only bridges used by both startup and hot-attach patches. */
    public static void install() {
        bind("flowing.callback.inventory.serverSlot", value -> {
            Object[] args = (Object[]) value;
            Minecraft mc = Minecraft.getInstance();
            return mc.player != null && args[0] == mc.player.getInventory()
                    ? getServerSlot() : args[1];
        });
        bind("flowing.callback.hotbar.carriedSlot", value -> {
            Object[] args = (Object[]) value;
            return args[0] == Minecraft.getInstance().gameMode ? getServerSlot() : args[1];
        });
        bind("flowing.callback.hotbar.renderItem", value -> {
            Object[] args = (Object[]) value;
            return getVisibleItem((ItemStack) args[1]);
        });
        bind("flowing.callback.hotbar.renderCooldown", value -> {
            Object[] args = (Object[]) value;
            checkSession();
            // LB's NoCooldownProgress keeps silent switches from lowering the visible hand.
            return selection != null ? 1.0F : args[1];
        });
        bind("flowing.callback.hotbar.mine", value -> {
            Object[] args = (Object[]) value;
            if (args[0] == Minecraft.getInstance().gameMode) AutoTool.beforeMining((BlockPos) args[1]);
            return null;
        });
    }

    private static void bind(String key, Function<Object, Object> callback) {
        System.getProperties().put(key, callback);
    }

    /** Called before module requests; a zero-delay request still lasts for its interaction tick. */
    public static void tick() {
        checkSession();
        tick++;
        if (selection != null && tick >= selection.expiresAt) selection = null;
    }

    public static boolean select(Object requester, int slot, int ticksUntilReset) {
        checkSession();
        if (session == null || level == null || connection == null || !Inventory.isHotbarSlot(slot)) return false;
        int visible = getClientSlot();
        selection = new Selection(requester, slot, visible, tick + Math.max(1, ticksUntilReset));
        return true;
    }

    /** An explicit visible selection supersedes an earlier automatic request, just like a new silent one. */
    public static boolean selectVisible(int slot) {
        checkSession();
        if (session == null || level == null || connection == null || !Inventory.isHotbarSlot(slot)) return false;
        selection = null;
        session.getInventory().setSelectedSlot(slot);
        return true;
    }

    /** Only the module that owns the current request may release it. */
    public static void reset(Object requester) {
        checkSession();
        if (selection != null && selection.requester == requester) selection = null;
    }

    public static boolean isSelectedBy(Object requester) {
        checkSession();
        return selection != null && selection.requester == requester;
    }

    public static int getServerSlot() {
        checkSession();
        return selection != null ? selection.slot : session != null ? session.getInventory().getSelectedSlot() : 0;
    }

    public static int getClientSlot() {
        checkSession();
        return selection != null ? selection.visibleSlot : session != null ? session.getInventory().getSelectedSlot() : 0;
    }

    public static ItemStack getVisibleItem(ItemStack original) {
        checkSession();
        return selection != null ? session.getInventory().getItem(selection.visibleSlot) : original;
    }

    private static void checkSession() {
        Minecraft mc = Minecraft.getInstance();
        if (session != mc.player || level != mc.level || connection != mc.getConnection()) {
            selection = null;
            session = mc.player;
            level = mc.level;
            connection = mc.getConnection();
            tick = 0;
        }
        if (selection != null) {
            // Respect a manual scroll/number-key selection while an automatic slot is leased.
            selection.visibleSlot = session.getInventory().getSelectedSlot();
        }
    }

    private static final class Selection {
        private final Object requester;
        private final int slot;
        private int visibleSlot;
        private final long expiresAt;

        private Selection(Object requester, int slot, int visibleSlot, long expiresAt) {
            this.requester = requester;
            this.slot = slot;
            this.visibleSlot = visibleSlot;
            this.expiresAt = expiresAt;
        }
    }
}
