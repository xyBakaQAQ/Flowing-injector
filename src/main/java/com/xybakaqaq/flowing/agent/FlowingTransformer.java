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
        if (patch == null || System.getProperty(PatchController.PROPERTY_PREFIX + className) == null) {
            return null; // not a target, or currently disabled (original bytes)
        }
        try {
            ClassNode node = new ClassNode();
            new ClassReader(classfileBuffer).accept(node, ClassReader.SKIP_FRAMES);
            // no module check here: patched vanilla classes cannot link against
            // client classes in modular runtimes, so toggling is done by
            // retransforming (PatchController) instead
            if (PatchEngine.apply(node, patch, false) == 0) {
                return null;
            }
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
            node.accept(writer);
            return writer.toByteArray();
        } catch (Throwable t) {
            System.err.println("[flowing-agent] transform failed for " + className + ": " + t);
            return null;
        }
    }
}
