package com.xybakaqaq.flowing.events;

import net.neoforged.neoforge.common.NeoForge;

import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.ESP;
import com.xybakaqaq.flowing.network.PacketInterceptor;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;
import com.xybakaqaq.flowing.utils.rotations.RuntimeRotationHooks;
import com.xybakaqaq.flowing.render.hud.Notification;

/**
 * Initializes the hot-injected client and registers its game event listeners.
 * Called by AgentMain after attaching to the running game.
 */
public final class EventManager {
    private static boolean initialized;
    private static ClientEvents listener;

    private EventManager() {
    }

    public static void initialize() {
        if (initialized) return;
        ModuleManager.getInstance();
        RuntimeRotationHooks.install();
        ESP.installGlowHooks();
        SilentHotbar.install();
        PacketInterceptor.init();
        ClickGuiKeyHandler.install();
        initialized = true;
    }

    public static void register() {
        if (listener != null) return;
        initialize();
        ClientEvents events = new ClientEvents();
        listener = events;
        NeoForge.EVENT_BUS.register(events);
        Notification.start();
    }

    public static void unregister() {
        Notification.stop();
        if (listener == null) return;
        NeoForge.EVENT_BUS.unregister(listener);
        listener = null;
    }
}
