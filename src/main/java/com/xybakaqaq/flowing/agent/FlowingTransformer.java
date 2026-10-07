package com.xybakaqaq.flowing.agent;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.HashMap;
import java.util.Map;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;

import com.xybakaqaq.flowing.asm.PatchEngine;
import com.xybakaqaq.flowing.asm.PatchRegistry;
import com.xybakaqaq.flowing.asm.RuntimePatchEngine;
import com.xybakaqaq.flowing.utils.system.FileLogger;

/**
 * Applies the ASM patch framework through java.lang.instrument: patch classes
 * declared in {@link PatchRegistry#ENTRIES} are woven into their target
 * classes whenever they load or are retransformed.
 *
 * <p>Toggle state comes from system properties ({@code flowing.patch.<class>}),
 * which are loader-agnostic: the modules (agent class loader) write them via
 * PatchController and this transformer share them with the patched game classes.
 */
public class FlowingTransformer implements ClassFileTransformer {
    private final Map<String, PatchEngine.PatchDef> patches = new HashMap<>();

    public FlowingTransformer() {
        ClassLoader loader = FlowingTransformer.class.getClassLoader();
        for (PatchRegistry.Entry entry : PatchRegistry.ENTRIES) {
            PatchEngine.PatchDef patch = PatchEngine.parse(PatchEngine.readClass(loader, entry.patchClassName()));
            if (patches.putIfAbsent(patch.targetClassName().replace('.', '/'), patch) != null) {
                throw new IllegalStateException("Duplicate patch target: " + patch.targetClassName());
            }
        }
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                            ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        if (className == null) {
            return null;
        }
        PatchEngine.PatchDef patch = patches.get(className);
        if (patch == null) {
            return null;
        }
        String target = patch.targetClassName();
        if (!PatchRegistry.isActive() || !PatchRegistry.isEnabled(target)) {
            PatchRegistry.record(target, "removed");
            return null; // currently disabled (original bytes)
        }
        try {
            ClassNode node = new ClassNode();
            new ClassReader(classfileBuffer).accept(node, ClassReader.SKIP_FRAMES);
            // Only method bodies may change after loading. Client callbacks
            // travel through JDK Function so vanilla never links client types.
            if (RuntimePatchEngine.apply(node, patch) == 0) {
                throw new IllegalStateException("No hooks applied to " + target);
            }
            ClassWriter writer = PatchEngine.newClassWriter(loader);
            node.accept(writer);
            byte[] transformed = writer.toByteArray();
            PatchRegistry.record(target, "applied");
            return transformed;
        } catch (Throwable t) {
            PatchRegistry.recordFailure(target, t);
            FileLogger.INSTANCE.error("transform failed for {}", className, t);
            return null;
        }
    }
}
