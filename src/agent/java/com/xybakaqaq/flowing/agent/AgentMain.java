package com.xybakaqaq.flowing.agent;

import com.xybakaqaq.flowing.Flowing;
import com.xybakaqaq.flowing.asm.PatchController;
import com.xybakaqaq.flowing.config.ConfigManager;
import com.xybakaqaq.flowing.events.EventManager;
import com.xybakaqaq.flowing.network.PacketInterceptor;

/**
 * Entry point of the self-contained agent jar (flowing-agent.jar).
 * flowing.dll loads this class with the game's class loader as parent and
 * calls {@link #onAttach(String)} right after hot injection.
 */
public final class AgentMain {

    private AgentMain() {
    }

    public static void onAttach(String options) {
        if (System.getProperty("flowing.agent.loaded") != null) {
            return; // already attached (JVM-global marker, survives new agent class loaders)
        }

        EventManager.register();
        // Align all bytecode patches with the freshly initialized module states
        PatchController.syncAll();
        // Packet-send interception (ConnectionPatch) needs the bootstrap bridge
        if (PatchAgent.isBridgeReady()) {
            PacketInterceptor.init();
            PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.ConnectionPatch", true);
        } else {
            Flowing.LOGGER.warn("Bridge not ready, packet interception disabled");
        }
        // Load persisted module states / settings / HUD positions (after modules exist)
        ConfigManager.init();
        // Mark only after a successful bootstrap so a failed attach can be retried
        System.setProperty("flowing.agent.loaded", "true");
        Flowing.LOGGER.info("Flowing agent attached, options: {}", options);
    }
}
