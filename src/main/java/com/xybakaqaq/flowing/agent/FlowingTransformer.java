package com.xybakaqaq.flowing.agent;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.HashMap;
import java.util.Map;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;

import com.xybakaqaq.flowing.asm.PatchController;
import com.xybakaqaq.flowing.asm.PatchEngine;
import com.xybakaqaq.flowing.asm.RuntimePatchEngine;
import com.xybakaqaq.flowing.utils.system.FileLogger;

/**
 * Applies the ASM patch framework through java.lang.instrument: patch classes
 * declared in {@link PatchEngine#PATCH_CLASSES} are woven into their target
 * classes whenever they load or are retransformed.
 *
 * <p>Toggle state comes from system properties ({@code flowing.patch.<class>}),
 * which are loader-agnostic: the modules (agent class loader) write them via
 * PatchController and this transformer (system class loader) reads them.
 */
public class FlowingTransformer implements ClassFileTransformer {
    private final Map<String, PatchEngine.PatchDef> patches = new HashMap<>();

    public FlowingTransformer() {
        ClassLoader loader = FlowingTransformer.class.getClassLoader();
        for (String patchClass : PatchEngine.PATCH_CLASSES) {
            PatchEngine.PatchDef patch = PatchEngine.parse(PatchEngine.readClass(loader, patchClass));
            patches.put(patch.targetClassName().replace('.', '/'), patch);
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
        // PatchController writes the gate with the @Patch (dotted) class name;
        // the transformer gets slash-separated names, so normalize before lookup.
        String gate = PatchController.PROPERTY_PREFIX + className.replace('/', '.');
        if (System.getProperty(gate) == null) {
            return null; // currently disabled (original bytes)
        }
        try {
            ClassNode node = new ClassNode();
            new ClassReader(classfileBuffer).accept(node, ClassReader.SKIP_FRAMES);
            // Only method bodies may change after loading. Client callbacks
            // travel through JDK Function so vanilla never links client types.
            if (RuntimePatchEngine.apply(node, patch) == 0) {
                return null;
            }
            ClassWriter writer = PatchEngine.newClassWriter(loader);
            node.accept(writer);
            return writer.toByteArray();
        } catch (Throwable t) {
            FileLogger.INSTANCE.error("transform failed for {}", className, t);
            return null;
        }
    }
}
