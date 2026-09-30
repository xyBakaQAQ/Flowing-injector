package com.xybakaqaq.flowing.events;

import net.neoforged.neoforge.common.NeoForge;

import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.utils.rotations.RuntimeRotationHooks;
import com.xybakaqaq.flowing.render.gui.notifications.NotificationOverlay;

/**
 * Single entry point for client bootstrap. Used both by the FML mod
 * constructor and by the hot-injected agent (AgentMain), which is why it
 * only touches the game event bus: mod-lifecycle events are long gone by
 * the time an injection happens.
 */
public final class EventManager {

    private EventManager() {
    }

    public static void register() {
        // Initialize modules before any listener can touch them
        ModuleManager.getInstance();
        RuntimeRotationHooks.install();
        ClickGuiKeyHandler.install();
        NotificationOverlay.start();
        NeoForge.EVENT_BUS.register(new ClientEvents());
    }
}
