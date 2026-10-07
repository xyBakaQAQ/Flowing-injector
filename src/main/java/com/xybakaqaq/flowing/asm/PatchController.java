package com.xybakaqaq.flowing.asm;

import java.lang.instrument.Instrumentation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.xybakaqaq.flowing.agent.PatchAgent;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;

/** Stages module gates, installs the final patch set once, then handles dynamic toggles. */
public final class PatchController {
    private static final Map<String, PatchEngine.PatchDef> PATCHES = new LinkedHashMap<>();
    private static final Map<String, Class<?>> TOUCHED_TARGETS = new LinkedHashMap<>();
    private static boolean installed;
    private static boolean needsRestore;

    private PatchController() {}

    /** Before installation this only records the requested state, including constructor defaults. */
    public static synchronized void setPatchEnabled(String patchClassName, boolean enabled) {
        PatchRegistry.Entry entry = PatchRegistry.entry(patchClassName);
        if (entry.resident() && !enabled) {
            throw new IllegalArgumentException("Resident patch cannot be toggled: " + patchClassName);
        }
        changeGates(Map.of(patchOf(patchClassName).targetClassName(), enabled));
    }

    /** Align all module gates in one batch; loading configuration never retransforms before install. */
    public static synchronized void syncAll() {
        Map<String, Boolean> desired = new LinkedHashMap<>();
        for (PatchRegistry.Entry entry : PatchRegistry.ENTRIES) {
            if (!entry.resident()) desired.put(patchOf(entry.patchClassName()).targetClassName(), false);
        }
        for (Module module : ModuleManager.getInstance().getModules()) {
            String patchClassName = module.getPatchClass();
            if (patchClassName == null) continue;
            PatchRegistry.Entry entry = PatchRegistry.entry(patchClassName);
            if (entry.resident()) {
                throw new IllegalStateException("Module must not own a resident patch: " + patchClassName);
            }
            desired.put(patchOf(patchClassName).targetClassName(), module.isEnabled());
        }
        changeGates(desired);
    }

    /** Call on the game thread after callbacks and persisted module settings have been initialized. */
    public static synchronized void install() {
        if (installed) return;
        if (needsRestore) throw new IllegalStateException("Previous patch installation needs shutdown before retry");
        Instrumentation instrumentation = instrumentation();
        if (!instrumentation.isRetransformClassesSupported()) {
            throw new IllegalStateException("This JVM does not support class retransformation");
        }

        PatchRegistry.setActive(false);
        syncAll();
        for (PatchRegistry.Entry entry : PatchRegistry.ENTRIES) {
            if (entry.resident()) PatchRegistry.setEnabled(patchOf(entry.patchClassName()).targetClassName(), true);
        }

        // Resolve the complete catalogue while inactive. First class loading must not also weave hooks.
        Map<String, Class<?>> targets = resolveTargets();
        List<Class<?>> enabledTargets = new ArrayList<>();
        for (var entry : targets.entrySet()) {
            if (PatchRegistry.isEnabled(entry.getKey())) {
                requireModifiable(instrumentation, entry.getValue());
                enabledTargets.add(entry.getValue());
            } else {
                PatchRegistry.record(entry.getKey(), "disabled");
            }
        }

        needsRestore = true;
        PatchRegistry.setActive(true);
        retransform(instrumentation, enabledTargets);
        installed = true;
    }

    /** Clear gates and restore original method bodies. A failed restoration can be retried. */
    public static synchronized void shutdown() {
        installed = false;
        PatchRegistry.setActive(false);
        for (PatchRegistry.Entry entry : PatchRegistry.ENTRIES) {
            PatchRegistry.setEnabled(patchOf(entry.patchClassName()).targetClassName(), false);
        }
        if (!needsRestore) return;

        Instrumentation instrumentation = instrumentation();
        retransform(instrumentation, new ArrayList<>(TOUCHED_TARGETS.values()));
        TOUCHED_TARGETS.clear();
        needsRestore = false;
    }

    public static synchronized boolean isInstalled() { return installed; }

    /** Includes missing classes and transformer failures from the game loader. */
    public static synchronized Map<String, String> statuses() {
        Map<String, String> states = new LinkedHashMap<>();
        for (PatchRegistry.Entry entry : PatchRegistry.ENTRIES) {
            String target = patchOf(entry.patchClassName()).targetClassName();
            String error = PatchRegistry.error(target);
            states.put(target, PatchRegistry.state(target) + (error.isEmpty() ? "" : ": " + error));
        }
        return Map.copyOf(states);
    }

    private static void changeGates(Map<String, Boolean> desired) {
        Map<String, Boolean> previous = new LinkedHashMap<>();
        for (var entry : desired.entrySet()) {
            boolean current = PatchRegistry.isEnabled(entry.getKey());
            if (current != entry.getValue()) previous.put(entry.getKey(), current);
        }
        if (previous.isEmpty()) return;
        for (String target : previous.keySet()) PatchRegistry.setEnabled(target, desired.get(target));
        if (!installed) return;

        try {
            retransform(instrumentation(), resolveChangedTargets(previous));
        } catch (RuntimeException failure) {
            for (var entry : previous.entrySet()) PatchRegistry.setEnabled(entry.getKey(), entry.getValue());
            try {
                retransform(instrumentation(), resolveChangedTargets(previous));
            } catch (RuntimeException restoreFailure) {
                failure.addSuppressed(restoreFailure);
            }
            throw failure;
        }
    }

    private static List<Class<?>> resolveChangedTargets(Map<String, Boolean> changed) {
        List<Class<?>> targets = new ArrayList<>();
        for (String target : changed.keySet()) targets.add(resolveTarget(target));
        return targets;
    }

    private static Map<String, Class<?>> resolveTargets() {
        Map<String, Class<?>> targets = new LinkedHashMap<>();
        for (PatchRegistry.Entry entry : PatchRegistry.ENTRIES) {
            String target = patchOf(entry.patchClassName()).targetClassName();
            if (targets.putIfAbsent(target, resolveTarget(target)) != null) {
                throw new IllegalStateException("Duplicate patch target: " + target);
            }
        }
        return targets;
    }

    private static Class<?> resolveTarget(String targetClassName) {
        try {
            Class<?> target = Class.forName(targetClassName, false, PatchController.class.getClassLoader());
            if (!installed) PatchRegistry.record(targetClassName, "ready");
            return target;
        } catch (ClassNotFoundException | LinkageError failure) {
            PatchRegistry.recordFailure(targetClassName, failure);
            throw new IllegalStateException("Cannot load patch target: " + targetClassName, failure);
        }
    }

    private static void requireModifiable(Instrumentation instrumentation, Class<?> target) {
        if (!instrumentation.isModifiableClass(target)) {
            IllegalStateException failure = new IllegalStateException("Patch target is not modifiable: " + target.getName());
            PatchRegistry.recordFailure(target.getName(), failure);
            throw failure;
        }
    }

    private static void retransform(Instrumentation instrumentation, List<Class<?>> targets) {
        if (targets.isEmpty()) return;
        for (Class<?> target : targets) {
            requireModifiable(instrumentation, target);
            if (PatchRegistry.isActive()) TOUCHED_TARGETS.put(target.getName(), target);
            PatchRegistry.record(target.getName(), "pending");
        }
        try {
            instrumentation.retransformClasses(targets.toArray(Class<?>[]::new));
        } catch (Exception | LinkageError failure) {
            for (Class<?> target : targets) PatchRegistry.recordFailure(target.getName(), failure);
            throw new IllegalStateException("Could not retransform patch targets", failure);
        }

        List<String> failures = new ArrayList<>();
        for (Class<?> target : targets) {
            String name = target.getName();
            String expected = PatchRegistry.isActive() && PatchRegistry.isEnabled(name) ? "applied" : "removed";
            String state = PatchRegistry.state(name);
            if (!expected.equals(state)) failures.add(name + "=" + state + " " + PatchRegistry.error(name));
        }
        if (!failures.isEmpty()) throw new IllegalStateException("Patch transformer did not finish: " + String.join("; ", failures));
    }

    private static Instrumentation instrumentation() {
        Instrumentation instrumentation = PatchAgent.getInstrumentation();
        if (instrumentation == null) throw new IllegalStateException("Flowing Java agent is not attached");
        return instrumentation;
    }

    private static PatchEngine.PatchDef patchOf(String patchClassName) {
        PatchRegistry.entry(patchClassName);
        return PATCHES.computeIfAbsent(patchClassName, name -> PatchEngine
                .parse(PatchEngine.readClass(PatchController.class.getClassLoader(), name)));
    }
}
