package com.xybakaqaq.flowing.asm;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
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
 * Weaving core of the ASM framework: parses {@code @Patch}/{@code @Inject}
 * annotations from patch class bytes and edits target method bodies for hot attachment.
 */
public final class PatchEngine {
    private static final String PATCH_DESC = "Lcom/xybakaqaq/flowing/asm/annotation/Patch;";
    private static final String INJECT_DESC = "Lcom/xybakaqaq/flowing/asm/annotation/Inject;";

    public record Hook(String method, String desc, Inject.At at, String invoke, String field, int invokeOrdinal,
                       String callback, int callbackArg, String module, String returnValue) {
    }

    public record PatchDef(String targetClassName, List<Hook> hooks) {
    }

    private PatchEngine() {
    }

    /** Computes frames with the target game's class loader, which can resolve Minecraft types. */
    public static ClassWriter newClassWriter(ClassLoader targetLoader) {
        return new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected ClassLoader getClassLoader() {
                return targetLoader;
            }
        };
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

    /** Parses only the target and injection metadata; no patch members enter loaded classes. */
    public static PatchDef parse(ClassNode patchNode) {
        AnnotationNode patch = findAnnotation(patchNode.visibleAnnotations, patchNode.invisibleAnnotations, PATCH_DESC);
        if (patch == null) {
            throw new IllegalStateException("Patch class " + patchNode.name + " is missing @Patch");
        }
        String targetClassName = value(patch, "value");

        List<Hook> hooks = new ArrayList<>();
        for (MethodNode method : patchNode.methods) {
            AnnotationNode inject = findAnnotation(method.visibleAnnotations, method.invisibleAnnotations, INJECT_DESC);
            if (inject != null) {
                hooks.add(new Hook(value(inject, "method"), value(inject, "desc"), atValue(inject),
                        value(inject, "invoke", ""), value(inject, "field", ""), value(inject, "invokeOrdinal", 0),
                        value(inject, "callback", ""), value(inject, "callbackArg", 0),
                        value(inject, "module", ""), value(inject, "returnValue", "")));
            }
        }
        return new PatchDef(targetClassName, hooks);
    }

    // ---- weaving ----

    /**
     * Applies the installed patch's hooks, retaining explicit {@code prop:} gates.
     * Ordinary module hooks are installed or removed by retransformation on toggle.
     *
     * @return the number of patched methods
     */
    public static int apply(ClassNode targetNode, PatchDef patch) {
        int patched = 0;
        for (Hook hook : patch.hooks()) {
            boolean applied = false;
            for (MethodNode method : targetNode.methods) {
                if (method.name.equals(hook.method()) && method.desc.equals(hook.desc())) {
                    weave(method, hook, targetNode.name);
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

    private static void weave(MethodNode method, Hook hook, String targetOwner) {
        boolean weaveGate = hook.module().startsWith("prop:");
        if (hook.callback().startsWith("prop-result:")) {
            if (hook.at() != Inject.At.RETURN || !hook.invoke().isEmpty() || !hook.field().isEmpty()
                    || Type.getReturnType(method.desc).equals(Type.VOID_TYPE)) {
                throw new IllegalStateException("Result callback requires a non-void method return target");
            }
            for (AbstractInsnNode node : method.instructions.toArray()) {
                if (node.getOpcode() >= Opcodes.IRETURN && node.getOpcode() <= Opcodes.ARETURN) {
                    method.instructions.insertBefore(node, RuntimePatchEngine.propertyResultCallback(method,
                            hook.callback().substring("prop-result:".length())));
                }
            }
            return;
        }
        boolean allArguments = hook.callback().startsWith("prop-argument-all:");
        if (allArguments || hook.callback().startsWith("prop-argument:")) {
            if (hook.at() != Inject.At.HEAD || !hook.invoke().isEmpty() || !hook.field().isEmpty()) {
                throw new IllegalStateException("Argument callback requires a method head target");
            }
            method.instructions.insert(RuntimePatchEngine.propertyArgumentCallback(method,
                    hook.callback().substring(allArguments ? "prop-argument-all:".length() : "prop-argument:".length()),
                    hook.callbackArg(), allArguments));
            return;
        }
        if (hook.callback().startsWith("prop-value:") || hook.callback().startsWith("prop-field:")
                || hook.callback().startsWith("prop-receiver:")) {
            weaveValueCallback(method, hook, targetOwner);
            return;
        }
        if (!hook.callback().isEmpty()) {
            weaveCallback(method, hook);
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

    /** Wrap an access/call value, optionally synchronizing a field owned by this instance. */
    private static void weaveValueCallback(MethodNode method, Hook hook, String targetOwner) {
        if (hook.invoke().isEmpty() == hook.field().isEmpty()) {
            throw new IllegalStateException("Value callback requires exactly one invoke or field target");
        }
        boolean writeField = hook.callback().startsWith("prop-field:");
        boolean captureReceiver = hook.callback().startsWith("prop-receiver:");
        if (writeField && (hook.field().isEmpty() || (method.access & Opcodes.ACC_STATIC) != 0)) {
            throw new IllegalStateException("Field callback requires an instance method and a field target");
        }
        if (captureReceiver && !hook.field().isEmpty()) {
            throw new IllegalStateException("Receiver callback requires an invocation target");
        }
        String prefix = writeField ? "prop-field:" : captureReceiver ? "prop-receiver:" : "prop-value:";
        String key = hook.callback().substring(prefix.length());
        if (!hook.field().isEmpty()) {
            String field = hook.field();
            int colon = field.lastIndexOf(':');
            int dot = colon < 0 ? -1 : field.lastIndexOf('.', colon);
            if (dot <= 0 || colon <= dot + 1 || colon == field.length() - 1) {
                throw new IllegalStateException("Invalid field target: " + field);
            }
            String owner = field.substring(0, dot);
            String name = field.substring(dot + 1, colon);
            String desc = field.substring(colon + 1);
            if (writeField && !owner.equals(targetOwner)) {
                throw new IllegalStateException("Field callback must target a field of the patched class: " + field);
            }
            Type type = Type.getType(desc);
            boolean found = false;
            for (AbstractInsnNode node : method.instructions.toArray()) {
                if (node instanceof FieldInsnNode read && read.getOpcode() == Opcodes.GETFIELD
                        && read.owner.equals(owner) && read.name.equals(name) && read.desc.equals(desc)) {
                    if (writeField) {
                        AbstractInsnNode receiver = read.getPrevious();
                        while (receiver != null && receiver.getOpcode() < 0) receiver = receiver.getPrevious();
                        if (!(receiver instanceof VarInsnNode load) || load.getOpcode() != Opcodes.ALOAD
                                || load.var != 0) {
                            throw new IllegalStateException("Field callback requires a direct this field read: " + field);
                        }
                    }
                    InsnList callback = RuntimePatchEngine.propertyValueCallback(method, key, type);
                    if (writeField) {
                        int resultLocal = method.maxLocals;
                        method.maxLocals += type.getSize();
                        callback.add(new VarInsnNode(type.getOpcode(Opcodes.ISTORE), resultLocal));
                        callback.add(new VarInsnNode(Opcodes.ALOAD, 0));
                        callback.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), resultLocal));
                        callback.add(new FieldInsnNode(Opcodes.PUTFIELD, owner, name, desc));
                        callback.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), resultLocal));
                    }
                    method.instructions.insert(read, callback);
                    found = true;
                }
            }
            if (!found) throw new IllegalStateException("Field target not found: " + method.name + " -> " + field);
            return;
        }
        String invoke = hook.invoke();
        int paren = invoke.indexOf('(');
        int dot = invoke.lastIndexOf('.', paren);
        if (paren <= 0 || dot <= 0) throw new IllegalStateException("Invalid invoke target: " + invoke);
        String owner = invoke.substring(0, dot);
        String name = invoke.substring(dot + 1, paren);
        String desc = invoke.substring(paren);
        int ordinal = 0;
        for (AbstractInsnNode node : method.instructions.toArray()) {
            if (node instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)
                    && call.desc.equals(desc) && ordinal++ == hook.invokeOrdinal()) {
                int receiverLocal = -1;
                if (captureReceiver) {
                    if (call.getOpcode() == Opcodes.INVOKESTATIC || Type.getArgumentTypes(desc).length != 0) {
                        throw new IllegalStateException("Receiver callback requires a zero-argument instance call: " + invoke);
                    }
                    receiverLocal = method.maxLocals++;
                    InsnList capture = new InsnList();
                    capture.add(new InsnNode(Opcodes.DUP));
                    capture.add(new VarInsnNode(Opcodes.ASTORE, receiverLocal));
                    method.instructions.insertBefore(call, capture);
                }
                method.instructions.insert(call, RuntimePatchEngine.propertyValueCallback(
                        method, key, Type.getReturnType(desc), receiverLocal));
                return;
            }
        }
        throw new IllegalStateException("Invoke target not found: " + method.name + " -> " + invoke
                + " (ordinal " + hook.invokeOrdinal() + ")");
    }

    /**
     * Redirect mode: replaces the value produced by the matched invocation with
     * the hook's constant. With a property gate, the original call stays as the
     * fall-through path; without one the installed hook replaces the call outright.
     */
    private static void weaveInvokeRedirect(MethodNode method, Hook hook, boolean weaveGate) {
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

        if (weaveGate) {
            // Stash receiver+args in fresh locals, check the property,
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
            buildPropertyCheck(gate, hook.module(), origLabel);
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

    private static void buildPropertyCheck(InsnList insn, String propertyGate, LabelNode failLabel) {
        insn.add(new LdcInsnNode(propertyGate.substring("prop:".length())));
        insn.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "getBoolean",
                "(Ljava/lang/String;)Z", false));
        insn.add(new JumpInsnNode(Opcodes.IFEQ, failLabel));
    }

    private static InsnList buildInjection(MethodNode method, Hook hook, boolean weaveGate) {
        InsnList insn = new InsnList();
        LabelNode continueLabel = null;
        if (weaveGate) {
            continueLabel = new LabelNode();
            buildPropertyCheck(insn, hook.module(), continueLabel);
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

    /** Installs property callbacks at HEAD or before each return. */
    private static void weaveCallback(MethodNode method, Hook hook) {
        if (hook.at() == Inject.At.HEAD) {
            method.instructions.insert(buildCallbackInjection(method, hook));
            return;
        }
        for (AbstractInsnNode node : method.instructions.toArray()) {
            int opcode = node.getOpcode();
            if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) {
                // each insertion point needs its own instruction/label nodes
                method.instructions.insertBefore(node, buildCallbackInjection(method, hook));
            }
        }
    }

    /** Builds one callback injection block (fresh labels per call). */
    private static InsnList buildCallbackInjection(MethodNode method, Hook hook) {
        String callback = hook.callback();
        if (callback.startsWith("prop-observe:")) {
            return RuntimePatchEngine.propertyObserver(method, callback.substring("prop-observe:".length()));
        }
        if (callback.startsWith("prop-this:")) {
            return RuntimePatchEngine.propertyCallback(method, callback.substring(10), true);
        }
        if (callback.startsWith("prop:")) {
            return RuntimePatchEngine.propertyCallback(method, callback.substring(5));
        }
        throw new IllegalStateException("Unsupported property callback: " + callback);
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
