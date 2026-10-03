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
        // Packet interception + silent-rotation swaps (all bridge-free now):
        // enabling a patch weaves its synthetic members, then the client drives
        // them via reflection
        PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.ConnectionPatch", true);
        // Velocity checks its enabled state inside the callback; install its observer once.
        PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.ClientPacketListenerPatch", true);
        PacketInterceptor.init();
        PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.LocalPlayerPatch", true);
        PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.KeyboardInputPatch", true);
        PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.KeyboardHandlerPatch", true);
        PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.CameraPatch", true);
        PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.GameRendererPatch", true);
        PatchController.setPatchEnabled("com.xybakaqaq.flowing.patch.GuiPatch", true);
        // Load persisted module states / settings / HUD positions (after modules exist)
        ConfigManager.init();
        // Mark only after a successful bootstrap so a failed attach can be retried
        System.setProperty("flowing.agent.loaded", "true");
        Flowing.LOGGER.info("Flowing agent attached, options: {}", options);
    }
}
