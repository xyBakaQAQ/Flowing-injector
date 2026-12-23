package com.xybakaqaq.flowing.asm;

import java.util.List;
import java.util.Properties;

/** Patch catalogue and JDK-only installation state visible across game and client class loaders. */
public final class PatchRegistry {
    public static final String PROPERTY_PREFIX = "flowing.patch.";
    private static final String ACTIVE_KEY = "flowing.patches.active";
    private static final String STATUS_PREFIX = "flowing.patches.status.";
    private static final String ERROR_PREFIX = "flowing.patches.error.";

    public record Entry(String patchClassName, boolean resident) {}

    private static final String PACKAGE = "com.xybakaqaq.flowing.patch.";
    public static final List<Entry> ENTRIES = List.of(
            resident("MinecraftPatch"),
            resident("LevelRendererPatch"),
            optional("LightTexturePatch"),
            optional("ChatComponentPatch"),
            resident("FontPatch"),
            resident("StringSplitterPatch"),
            resident("AbstractClientPlayerPatch"),
            resident("PlayerInfoPatch"),
            resident("CameraPatch"),
            resident("GameRendererPatch"),
            resident("ConnectionPatch"),
            resident("ClientPacketListenerPatch"),
            resident("MultiPlayerGameModePatch"),
            resident("InventoryPatch"),
            resident("ItemInHandRendererPatch"),
            resident("LocalPlayerPatch"),
            resident("PlayerPatch"),
            resident("LivingEntityPatch"),
            resident("KeyboardInputPatch"),
            resident("ClientInputPatch"),
            resident("ClientHooksPatch"),
            resident("KeyboardHandlerPatch"),
            resident("EntityTurnPatch"),
            resident("GuiPatch"),
            resident("ContextualBarRendererPatch"),
            resident("DeltaTrackerPatch"),
            resident("EaseCation.EntityRenderDispatcherPatch")
    );

    private PatchRegistry() {}

    private static Entry resident(String name) { return new Entry(PACKAGE + name, true); }
    private static Entry optional(String name) { return new Entry(PACKAGE + name, false); }

    public static Entry entry(String patchClassName) {
        return ENTRIES.stream().filter(entry -> entry.patchClassName().equals(patchClassName)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unregistered patch: " + patchClassName));
    }

    public static boolean isActive() { return Boolean.parseBoolean(System.getProperty(ACTIVE_KEY)); }

    public static void setActive(boolean active) {
        if (active) System.setProperty(ACTIVE_KEY, "true");
        else System.clearProperty(ACTIVE_KEY);
    }

    public static boolean isEnabled(String targetClassName) {
        return Boolean.parseBoolean(System.getProperty(PROPERTY_PREFIX + targetClassName));
    }

    public static void setEnabled(String targetClassName, boolean enabled) {
        if (enabled) System.setProperty(PROPERTY_PREFIX + targetClassName, "true");
        else System.clearProperty(PROPERTY_PREFIX + targetClassName);
    }

    public static void record(String targetClassName, String state) {
        Properties properties = System.getProperties();
        properties.setProperty(STATUS_PREFIX + targetClassName, state);
        properties.remove(ERROR_PREFIX + targetClassName);
    }

    public static void recordFailure(String targetClassName, Throwable failure) {
        Properties properties = System.getProperties();
        properties.setProperty(STATUS_PREFIX + targetClassName, "failed");
        properties.setProperty(ERROR_PREFIX + targetClassName,
                failure.getClass().getName() + ": " + String.valueOf(failure.getMessage()));
    }

    public static String state(String targetClassName) {
        return System.getProperty(STATUS_PREFIX + targetClassName, "unloaded");
    }

    public static String error(String targetClassName) {
        return System.getProperty(ERROR_PREFIX + targetClassName, "");
    }
}
