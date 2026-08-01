package com.xybakaqaq.flowing.asm;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import com.xybakaqaq.flowing.asm.annotation.Inject;

/**
 * Shared weaving core of the ASM framework: parses {@code @Patch}/{@code @Inject}
 * annotations from patch class bytes and weaves property-gated constant returns
 * into target methods. Used by both the ModLauncher startup path
 * ({@link PatchTransformer}) and the JVMTI hot-injection path
 * ({@code JvmtiBridge}).
 */
public final class PatchEngine {
    /** Patch classes (dotted binary names) applied by this framework. */
    public static final List<String> PATCH_CLASSES = List.of(
            "com.xybakaqaq.flowing.patch.LightTexturePatch",
            "com.xybakaqaq.flowing.patch.ChatComponentPatch",
            "com.xybakaqaq.flowing.patch.CameraPatch",
            "com.xybakaqaq.flowing.patch.GameRendererPatch",
            "com.xybakaqaq.flowing.patch.ConnectionPatch"
    );

    private static final String PATCH_DESC = "Lcom/xybakaqaq/flowing/asm/annotation/Patch;";
    private static final String INJECT_DESC = "Lcom/xybakaqaq/flowing/asm/annotation/Inject;";

    public record Hook(String method, String desc, Inject.At at, String invoke, int invokeOrdinal,
                       String callback, int callbackArg, String module, String returnValue) {
    }

    public record PatchDef(String targetClassName, List<Hook> hooks) {
    }

    private PatchEngine() {
    }

    // ---- patch class parsing ----

    /** Reads a class from the given class loader without loading it. */
    public static ClassNode readClass(ClassLoader classLoader, String className) {
        String path = className.replace('.', '/') + ".class";
        try (InputStream in = classLoader.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Class not found on classpath: " + path);
            }
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
            return node;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Parses a patch class into its target and hooks. */
    public static PatchDef parse(ClassNode patchNode) {
        AnnotationNode patch = findAnnotation(patchNode.visibleAnnotations, patchNode.invisibleAnnotations, PATCH_DESC);
        if (patch == null) {
            throw new IllegalStateException("Patch class " + patchNode.name + " is missing @Patch");
        }
        String targetClassName = value(patch, "value");

        List<Hook> hooks = new ArrayList<>();
        for (MethodNode method : patchNode.methods) {
            AnnotationNode inject = findAnnotation(method.visibleAnnotations, method.invisibleAnnotations, INJECT_DESC);
            if (inject == null) {
                continue;
            }
            hooks.add(new Hook(value(inject, "method"), value(inject, "desc"), atValue(inject),
                    value(inject, "invoke", ""), value(inject, "invokeOrdinal", 0),
                    value(inject, "callback", ""), value(inject, "callbackArg", 0),
                    value(inject, "module", ""), value(inject, "returnValue", "")));
        }
        if (hooks.isEmpty()) {
            throw new IllegalStateException("Patch class " + patchNode.name + " declares no @Inject methods");
        }
        return new PatchDef(targetClassName, hooks);
    }

    // ---- weaving ----

    /**
     * Applies all hooks of the patch to the target class, weaving the module check.
     *
     * @return the number of patched methods
     */
    public static int apply(ClassNode targetNode, PatchDef patch) {
        return apply(targetNode, patch, true);
    }

    /**
     * Applies all hooks of the patch to the target class.
     *
     * @param weaveModuleCheck whether to weave the {@code @Inject#module}
     *                         check. The JVMTI hot-injection path passes
     *                         false: in modular runtimes patched vanilla
     *                         classes cannot link against client classes, so
     *                         toggling is done by retransforming instead.
     * @return the number of patched methods
     */
    public static int apply(ClassNode targetNode, PatchDef patch, boolean weaveModuleCheck) {
        int patched = 0;
        for (Hook hook : patch.hooks()) {
            boolean applied = false;
            for (MethodNode method : targetNode.methods) {
                if (method.name.equals(hook.method()) && method.desc.equals(hook.desc())) {
                    weave(method, hook, weaveModuleCheck);
                    applied = true;
                    patched++;
                }
            }
            if (!applied) {
                throw new IllegalStateException(
                        "Patch target not found: " + patch.targetClassName() + "#" + hook.method() + hook.desc());
            }
        }
        return patched;
    }

    private static void weave(MethodNode method, Hook hook, boolean weaveModuleCheck) {
        // prop: gates only reference java.lang.Boolean, which vanilla classes can
        // always link against — weave them even on the JVMTI path (where client
        // classes are NOT linkable, so ModuleManager gates must be skipped).
        boolean weaveGate = !hook.module().isEmpty()
                && (weaveModuleCheck || hook.module().startsWith("prop:"));
        if (!hook.callback().isEmpty()) {
            weaveCallback(method, hook, weaveGate);
            return;
        }
        if (!hook.invoke().isEmpty()) {
            weaveInvokeRedirect(method, hook, weaveGate);
            return;
        }
        if (hook.at() == Inject.At.HEAD) {
            method.instructions.insert(buildInjection(method, hook, weaveGate));
        } else {
            for (AbstractInsnNode node : method.instructions.toArray()) {
                int opcode = node.getOpcode();
                if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) {
                    method.instructions.insertBefore(node, buildInjection(method, hook, weaveGate));
                }
            }
        }
    }

    /**
     * Redirect mode: replaces the value produced by the matched invocation with
     * the hook's constant. With a module gate, the original call stays as the
     * fall-through path; without one (JVMTI push model) the call is replaced outright.
     */
    private static void weaveInvokeRedirect(MethodNode method, Hook hook, boolean weaveModuleCheck) {
        String invoke = hook.invoke();
        int paren = invoke.indexOf('(');
        int dot = invoke.lastIndexOf('.', paren);
        if (paren <= 0 || dot <= 0) {
            throw new IllegalStateException("Invalid invoke target: " + invoke);
        }
        String owner = invoke.substring(0, dot);
        String name = invoke.substring(dot + 1, paren);
        String desc = invoke.substring(paren);

        int ordinal = 0;
        MethodInsnNode target = null;
        for (AbstractInsnNode node : method.instructions.toArray()) {
            if (node instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)
                    && call.desc.equals(desc) && ordinal++ == hook.invokeOrdinal()) {
                target = call;
                break;
            }
        }
        if (target == null) {
            throw new IllegalStateException("Invoke target not found: " + method.name + " -> " + invoke
                    + " (ordinal " + hook.invokeOrdinal() + ")");
        }

        Type returnType = Type.getReturnType(desc);

        if (weaveModuleCheck && !hook.module().isEmpty()) {
            // gate: stash receiver+args in fresh locals, check the module,
            // then either emit the constant or reload and run the original call
            List<Type> stackTypes = new ArrayList<>();
            if (target.getOpcode() != Opcodes.INVOKESTATIC) {
                stackTypes.add(Type.getObjectType(owner));
            }
            stackTypes.addAll(List.of(Type.getArgumentTypes(desc)));
            int baseLocal = method.maxLocals;
            for (Type type : stackTypes) {
                method.maxLocals += type.getSize();
            }

            LabelNode origLabel = new LabelNode();
            LabelNode endLabel = new LabelNode();
            InsnList gate = new InsnList();
            for (int i = stackTypes.size() - 1; i >= 0; i--) {
                gate.add(new VarInsnNode(stackTypes.get(i).getOpcode(Opcodes.ISTORE), localIndex(stackTypes, baseLocal, i)));
            }
            buildModuleCheck(gate, hook.module(), origLabel);
            emitConstant(gate, returnType, hook.returnValue());
            gate.add(new JumpInsnNode(Opcodes.GOTO, endLabel));
            gate.add(origLabel);
            for (int i = 0; i < stackTypes.size(); i++) {
                gate.add(new VarInsnNode(stackTypes.get(i).getOpcode(Opcodes.ILOAD), localIndex(stackTypes, baseLocal, i)));
            }
            method.instructions.insertBefore(target, gate);
            method.instructions.insert(target, endLabel);
        } else {
            InsnList replacement = new InsnList();
            emitPopArgs(replacement, target);
            emitConstant(replacement, returnType, hook.returnValue());
            method.instructions.insertBefore(target, replacement);
            method.instructions.remove(target);
        }
    }

    private static int localIndex(List<Type> types, int base, int index) {
        int offset = base;
        for (int i = 0; i < index; i++) {
            offset += types.get(i).getSize();
        }
        return offset;
    }

    /** Pops the receiver (instance calls) and the call arguments from the stack. */
    private static void emitPopArgs(InsnList insn, MethodInsnNode call) {
        int slots = call.getOpcode() == Opcodes.INVOKESTATIC ? 0 : 1;
        for (Type arg : Type.getArgumentTypes(call.desc)) {
            slots += arg.getSize();
        }
        while (slots >= 2) {
            insn.add(new InsnNode(Opcodes.POP2));
            slots -= 2;
        }
        if (slots == 1) {
            insn.add(new InsnNode(Opcodes.POP));
        }
    }

    private static void buildModuleCheck(InsnList insn, String module, LabelNode failLabel) {
        if (module.startsWith("prop:")) {
            // if (!Boolean.getBoolean(prop)) goto failLabel — linkable from vanilla
            insn.add(new LdcInsnNode(module.substring(5)));
            insn.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean",
                    "(Ljava/lang/String;)Z", false));
            insn.add(new JumpInsnNode(Opcodes.IFEQ, failLabel));
            return;
        }
        // Module module = ModuleManager.getInstance().getModule(name);
        // if (module == null || !module.isEnabled()) goto failLabel;
        insn.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/xybakaqaq/flowing/modules/ModuleManager",
                "getInstance", "()Lcom/xybakaqaq/flowing/modules/ModuleManager;", false));
        insn.add(new LdcInsnNode(module));
        insn.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "com/xybakaqaq/flowing/modules/ModuleManager",
                "getModule", "(Ljava/lang/String;)Lcom/xybakaqaq/flowing/modules/Module;", false));
        insn.add(new InsnNode(Opcodes.DUP));
        insn.add(new JumpInsnNode(Opcodes.IFNULL, failLabel));
        insn.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "com/xybakaqaq/flowing/modules/Module",
                "isEnabled", "()Z", false));
        insn.add(new JumpInsnNode(Opcodes.IFEQ, failLabel));
    }

    private static InsnList buildInjection(MethodNode method, Hook hook, boolean weaveModuleCheck) {
        InsnList insn = new InsnList();
        LabelNode continueLabel = null;
        if (weaveModuleCheck && !hook.module().isEmpty()) {
            continueLabel = new LabelNode();
            if (hook.module().startsWith("prop:")) {
                // if (!Boolean.getBoolean(prop)) continue; — java.lang is always
                // linkable from vanilla, so this gate works on every runtime
                insn.add(new LdcInsnNode(hook.module().substring(5)));
                insn.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean",
                        "(Ljava/lang/String;)Z", false));
                insn.add(new JumpInsnNode(Opcodes.IFEQ, continueLabel));
            } else {
                // Module module = ModuleManager.getInstance().getModule(name);
                // if (module != null && module.isEnabled()) return ...;
                insn.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "com/xybakaqaq/flowing/modules/ModuleManager",
                        "getInstance", "()Lcom/xybakaqaq/flowing/modules/ModuleManager;", false));
                insn.add(new LdcInsnNode(hook.module()));
                insn.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "com/xybakaqaq/flowing/modules/ModuleManager",
                        "getModule", "(Ljava/lang/String;)Lcom/xybakaqaq/flowing/modules/Module;", false));
                insn.add(new InsnNode(Opcodes.DUP));
                insn.add(new JumpInsnNode(Opcodes.IFNULL, continueLabel));
                insn.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "com/xybakaqaq/flowing/modules/Module",
                        "isEnabled", "()Z", false));
                insn.add(new JumpInsnNode(Opcodes.IFEQ, continueLabel));
            }
        }
        emitConstantReturn(insn, method, hook.returnValue());
        if (continueLabel != null) {
            insn.add(continueLabel);
        }
        return insn;
    }

    private static void emitConstantReturn(InsnList insn, MethodNode method, String value) {
        Type returnType = Type.getReturnType(method.desc);
        if (value.startsWith("arg")) {
            // "argN": return the method's Nth parameter (e.g. getMaxZoom -> arg0)
            int argIndex = Integer.parseInt(value.substring(3));
            Type[] args = Type.getArgumentTypes(method.desc);
            int local = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
            for (int i = 0; i < argIndex; i++) {
                local += args[i].getSize();
            }
            insn.add(new VarInsnNode(args[argIndex].getOpcode(Opcodes.ILOAD), local));
            insn.add(returnInsn(returnType));
            return;
        }
        emitConstant(insn, returnType, value);
        insn.add(returnInsn(returnType));
    }

    private static AbstractInsnNode returnInsn(Type returnType) {
        return switch (returnType.getSort()) {
            case Type.VOID -> new InsnNode(Opcodes.RETURN);
            case Type.BOOLEAN, Type.BYTE, Type.SHORT, Type.INT, Type.CHAR -> new InsnNode(Opcodes.IRETURN);
            case Type.FLOAT -> new InsnNode(Opcodes.FRETURN);
            case Type.LONG -> new InsnNode(Opcodes.LRETURN);
            case Type.DOUBLE -> new InsnNode(Opcodes.DRETURN);
            default -> new InsnNode(Opcodes.ARETURN);
        };
    }

    /**
     * Callback mode: HEAD-weaves
     * <pre>
     * if (hook(argN)) return returnValue;   // void targets: just return
     * </pre>
     * With a gate the check runs first; a failed gate skips interception and
     * falls through to the vanilla body. The callback class must be linkable
     * from the target — use a bootstrap bridge (see PacketHooks).
     */
    private static void weaveCallback(MethodNode method, Hook hook, boolean weaveGate) {
        String callback = hook.callback();
        int paren = callback.indexOf('(');
        int dot = callback.lastIndexOf('.', paren);
        if (paren <= 0 || dot <= 0) {
            throw new IllegalStateException("Invalid callback target: " + callback);
        }
        String owner = callback.substring(0, dot);
        String name = callback.substring(dot + 1, paren);
        String desc = callback.substring(paren);
        if (Type.getReturnType(desc).getSort() != Type.BOOLEAN) {
            throw new IllegalStateException("Callback must return boolean: " + callback);
        }

        // local index of the callbackArg-th method parameter (same math as "argN" returns)
        Type[] args = Type.getArgumentTypes(method.desc);
        int local = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
        for (int i = 0; i < hook.callbackArg(); i++) {
            local += args[i].getSize();
        }

        LabelNode continueLabel = new LabelNode();
        InsnList insn = new InsnList();
        if (weaveGate) {
            buildModuleCheck(insn, hook.module(), continueLabel);
        }
        insn.add(new VarInsnNode(args[hook.callbackArg()].getOpcode(Opcodes.ILOAD), local));
        insn.add(new MethodInsnNode(Opcodes.INVOKESTATIC, owner, name, desc, false));
        insn.add(new JumpInsnNode(Opcodes.IFEQ, continueLabel));
        emitConstantReturn(insn, method, hook.returnValue());
        insn.add(continueLabel);
        method.instructions.insert(insn);
    }

    /** Pushes a constant of the given type (parsed from the string) without returning. */
    private static void emitConstant(InsnList insn, Type type, String value) {
        switch (type.getSort()) {
            case Type.BOOLEAN -> emitInt(insn, Boolean.parseBoolean(value) ? 1 : 0);
            case Type.BYTE, Type.SHORT, Type.INT -> emitInt(insn, Integer.parseInt(value));
            case Type.CHAR -> emitInt(insn, value.isEmpty() ? 0 : value.charAt(0));
            case Type.FLOAT -> insn.add(new LdcInsnNode(Float.parseFloat(value)));
            case Type.LONG -> insn.add(new LdcInsnNode(Long.parseLong(value)));
            case Type.DOUBLE -> insn.add(new LdcInsnNode(Double.parseDouble(value)));
            case Type.VOID -> {
                // nothing to push
            }
            default -> {
                if ("null".equals(value)) {
                    insn.add(new InsnNode(Opcodes.ACONST_NULL));
                } else {
                    insn.add(new LdcInsnNode(value));
                }
            }
        }
    }

    private static void emitInt(InsnList insn, int value) {
        if (value >= -1 && value <= 5) {
            insn.add(new InsnNode(Opcodes.ICONST_0 + value)); // ICONST_M1 + 1 = ICONST_0
        } else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            insn.add(new IntInsnNode(Opcodes.BIPUSH, value));
        } else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
            insn.add(new IntInsnNode(Opcodes.SIPUSH, value));
        } else {
            insn.add(new LdcInsnNode(value));
        }
    }

    // ---- annotation helpers ----

    private static AnnotationNode findAnnotation(List<AnnotationNode> visible, List<AnnotationNode> invisible,
                                                 String desc) {
        for (List<AnnotationNode> list : new List[]{visible, invisible}) {
            if (list == null) {
                continue;
            }
            for (AnnotationNode annotation : list) {
                if (annotation.desc.equals(desc)) {
                    return annotation;
                }
            }
        }
        return null;
    }

    private static <T> T value(AnnotationNode annotation, String name) {
        return value(annotation, name, null);
    }

    @SuppressWarnings("unchecked")
    private static <T> T value(AnnotationNode annotation, String name, T defaultValue) {
        List<Object> values = annotation.values;
        for (int i = 0; i < values.size(); i += 2) {
            if (values.get(i).equals(name)) {
                return (T) values.get(i + 1);
            }
        }
        return defaultValue;
    }

    private static Inject.At atValue(AnnotationNode annotation) {
        List<Object> values = annotation.values;
        for (int i = 0; i < values.size(); i += 2) {
            if (values.get(i).equals("at")) {
                String[] enumValue = (String[]) values.get(i + 1);
                return Inject.At.valueOf(enumValue[1]);
            }
        }
        return Inject.At.HEAD;
    }
}
