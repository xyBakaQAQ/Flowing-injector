package com.xybakaqaq.flowing.events;

import net.neoforged.neoforge.common.NeoForge;

import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.ESP;
import com.xybakaqaq.flowing.network.PacketInterceptor;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;
import com.xybakaqaq.flowing.utils.rotations.RuntimeRotationHooks;
import com.xybakaqaq.flowing.render.gui.notifications.NotificationOverlay;

/**
 * Initializes the hot-injected client and registers its game event listeners.
 * Called by AgentMain after attaching to the running game.
 */
public final class EventManager {

    private EventManager() {
    }

    public static void register() {
        // Initialize modules before any listener can touch them
        ModuleManager.getInstance();
        RuntimeRotationHooks.install();
        ESP.installGlowHooks();
        SilentHotbar.install();
        PacketInterceptor.init();
        ClickGuiKeyHandler.install();
        NotificationOverlay.start();
        NeoForge.EVENT_BUS.register(new ClientEvents());
    }
}
