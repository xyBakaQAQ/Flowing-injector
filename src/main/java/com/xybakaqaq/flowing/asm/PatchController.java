package com.xybakaqaq.flowing.asm;

import java.lang.instrument.Instrumentation;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.xybakaqaq.flowing.Flowing;
import com.xybakaqaq.flowing.agent.PatchAgent;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;

/**
 * Keeps ASM patches in sync with their backing module's enabled state. Toggle
 * state travels through system properties (loader-agnostic: modules write
 * here, FlowingTransformer reads there); flipping a patch retransforms its
 * target class via java.lang.instrument, so the transformer re-weaves it
 * (enabled) or restores the original bytes (disabled).
 *
 * <p>Modules never call this directly: {@code Module.setEnabled()} does it
 * for any module that declares {@code getPatchClass()}.
 */
public final class PatchController {
    public static final String PROPERTY_PREFIX = "flowing.patch.";

    /** Patch class name -> parsed patch. */
    private static final Map<String, PatchEngine.PatchDef> PATCHES = new ConcurrentHashMap<>();

    private PatchController() {
    }

    /** Applies or reverts the given patch. Called from Module.setEnabled(). */
    public static void setPatchEnabled(String patchClassName, boolean enabled) {
        PatchEngine.PatchDef patch = patchOf(patchClassName);
        setGate(patch.targetClassName(), enabled);
        retransform(patch.targetClassName());
    }

    /** Aligns every patch with its backing module's state. Called by AgentMain after module init. */
    public static void syncAll() {
        for (Module module : ModuleManager.getInstance().getModules()) {
            if (module.getPatchClass() != null) {
                setPatchEnabled(module.getPatchClass(), module.isEnabled());
            }
        }
    }

    private static void setGate(String targetClassName, boolean enabled) {
        if (enabled) {
            System.setProperty(PROPERTY_PREFIX + targetClassName, "true");
        } else {
            System.clearProperty(PROPERTY_PREFIX + targetClassName);
        }
    }

    private static void retransform(String targetClassName) {
        Instrumentation inst = PatchAgent.getInstrumentation();
        if (inst == null) {
            return; // not attached as a java agent (plain mod run)
        }
        try {
            Class<?> target = Class.forName(targetClassName, false, PatchController.class.getClassLoader());
            if (inst.isModifiableClass(target)) {
                inst.retransformClasses(target);
            }
        } catch (Throwable t) {
            Flowing.LOGGER.error("retransform failed for {}", targetClassName, t);
        }
    }

    private static PatchEngine.PatchDef patchOf(String patchClassName) {
        return PATCHES.computeIfAbsent(patchClassName, name -> PatchEngine
                .parse(PatchEngine.readClass(PatchController.class.getClassLoader(), name)));
    }
}
