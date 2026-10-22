package com.xybakaqaq.flowing.events;

import java.util.function.Function;
import net.neoforged.neoforge.common.NeoForge;

import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.misc.Nickname;
import com.xybakaqaq.flowing.modules.impl.render.ESP;
import com.xybakaqaq.flowing.modules.impl.render.FreeLook;
import com.xybakaqaq.flowing.network.PacketInterceptor;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;
import com.xybakaqaq.flowing.utils.render.ChamsRenderer;
import com.xybakaqaq.flowing.utils.render.NameTagsRenderer;
import com.xybakaqaq.flowing.utils.rotations.RuntimeRotationHooks;
import com.xybakaqaq.flowing.render.hud.Notification;
import com.xybakaqaq.flowing.render.hud.Chat;
import com.xybakaqaq.flowing.render.hud.Hotbar;
import com.xybakaqaq.flowing.render.ui.UiFont;
import com.xybakaqaq.flowing.render.ui.GlassPanel;

/**
 * Initializes the hot-injected client and registers its game event listeners.
 * Called by AgentMain after attaching to the running game.
 */
public final class EventManager {
    private static boolean initialized;
    private static ClientEvents listener;
    private static Nickname nickname;

    private EventManager() {
    }

    public static void initialize() {
        if (initialized) return;
        nickname = ModuleManager.getInstance().getModule(Nickname.class);
        RuntimeRotationHooks.install();
        System.getProperties().put("flowing.callback.hud.statusHeight", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return (Integer) arguments[1] + Hotbar.statusOffset();
        });
        ESP.installGlowHooks();
        Chat.installHooks();
        nickname.installHooks();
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
        Hotbar.clear();
        NameTagsRenderer.clear();
        ChamsRenderer.close();
        UiFont.close();
        GlassPanel.close();
        ModuleBindHandler.clear();
        FreeLook.clearRuntime();
        if (nickname != null) nickname.clearRuntime();
        Notification.stop();
        if (listener == null) return;
        NeoForge.EVENT_BUS.unregister(listener);
        listener = null;
    }
}
