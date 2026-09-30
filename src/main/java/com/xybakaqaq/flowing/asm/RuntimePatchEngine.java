package com.xybakaqaq.flowing.asm;

import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import com.xybakaqaq.flowing.asm.annotation.Inject;

/** Hot-attach hooks: only edit method bodies, and link callbacks through JDK Function. */
public final class RuntimePatchEngine {
    public static final String CALLBACK_PREFIX = "flowing.callback.";

    private RuntimePatchEngine() {}

    /** Pass boxed target arguments to a JDK callback without adding any class members. */
    public static InsnList propertyCallback(MethodNode method, String key) {
        if (!Type.getReturnType(method.desc).equals(Type.VOID_TYPE)) {
            throw new IllegalArgumentException("Property callback requires a void target");
        }
        InsnList code = new InsnList();
        LabelNode skip = new LabelNode();
        int functionLocal = method.maxLocals++;
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "getProperties", "()Ljava/util/Properties;", false));
        code.add(new LdcInsnNode(key));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/util/Properties", "get", "(Ljava/lang/Object;)Ljava/lang/Object;", false));
        code.add(new VarInsnNode(Opcodes.ASTORE, functionLocal));
        code.add(new VarInsnNode(Opcodes.ALOAD, functionLocal));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, "java/util/function/Function"));
        code.add(new JumpInsnNode(Opcodes.IFEQ, skip));
        code.add(new FieldInsnNode(Opcodes.GETSTATIC, "java/lang/Boolean", "TRUE", "Ljava/lang/Boolean;"));
        code.add(new VarInsnNode(Opcodes.ALOAD, functionLocal));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/util/function/Function"));
        Type[] args = Type.getArgumentTypes(method.desc);
        code.add(new LdcInsnNode(args.length));
        code.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
        int local = (method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        for (int i = 0; i < args.length; i++) {
            Type arg = args[i];
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new LdcInsnNode(i));
            code.add(new VarInsnNode(arg.getOpcode(Opcodes.ILOAD), local));
            if (arg.getSort() != Type.OBJECT && arg.getSort() != Type.ARRAY) {
                String wrapper = switch (arg.getSort()) {
                    case Type.LONG -> "java/lang/Long";
                    case Type.INT -> "java/lang/Integer";
                    case Type.BOOLEAN -> "java/lang/Boolean";
                    case Type.FLOAT -> "java/lang/Float";
                    case Type.DOUBLE -> "java/lang/Double";
                    case Type.BYTE -> "java/lang/Byte";
                    case Type.SHORT -> "java/lang/Short";
                    case Type.CHAR -> "java/lang/Character";
                    default -> throw new IllegalArgumentException("Unsupported callback argument: " + arg);
                };
                code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, wrapper, "valueOf", "(" + arg.getDescriptor() + ")L" + wrapper + ";", false));
            }
            code.add(new InsnNode(Opcodes.AASTORE));
            local += arg.getSize();
        }
        code.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/function/Function", "apply", "(Ljava/lang/Object;)Ljava/lang/Object;", true));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Boolean", "equals", "(Ljava/lang/Object;)Z", false));
        code.add(new JumpInsnNode(Opcodes.IFEQ, skip));
        code.add(new InsnNode(Opcodes.RETURN));
        code.add(skip);
        return code;
    }

    public static int apply(ClassNode target, PatchEngine.PatchDef patch) {
        List<PatchEngine.Hook> ordinary = new ArrayList<>();
        int patched = 0;
        for (var hook : patch.hooks()) {
            if (!hook.callback().startsWith(".")) {
                ordinary.add(hook);
                continue;
            }
            String name = hook.callback().substring(1, hook.callback().indexOf('('));
            boolean inputVector = name.equals("correctMovementInput")
                    && patch.targetClassName().equals("net.minecraft.client.player.KeyboardInput");
            boolean found = false;
            for (MethodNode method : target.methods) {
                if (!method.name.equals(hook.method()) || !method.desc.equals(hook.desc())) continue;
                found = true;
                if (hook.at() == Inject.At.HEAD) {
                    method.instructions.insert(callback(method, hook,
                            CALLBACK_PREFIX + patch.targetClassName() + "." + name, inputVector));
                } else {
                    for (var instruction : method.instructions.toArray()) {
                        if (instruction.getOpcode() == Opcodes.RETURN) {
                            method.instructions.insertBefore(instruction, callback(method, hook,
                                    CALLBACK_PREFIX + patch.targetClassName() + "." + name, inputVector));
                        }
                    }
                }
                patched++;
            }
            if (!found) throw new IllegalStateException("Missing runtime hook: " + hook.method() + hook.desc());
        }
        // These hooks have no client helpers or synthetic fields to copy.
        return patched + PatchEngine.apply(target, new PatchEngine.PatchDef(patch.targetClassName(),
                patch.patchClassName(), ordinary, List.of(), List.of()), false);
    }

    private static InsnList callback(MethodNode method, PatchEngine.Hook hook, String key, boolean inputVector) {
        if (!Type.getReturnType(method.desc).equals(Type.VOID_TYPE)) {
            throw new IllegalArgumentException("Runtime callback requires a void target: " + method.name);
        }
        InsnList code = new InsnList();
        LabelNode skip = new LabelNode();
        int functionLocal = method.maxLocals++;
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "getProperties", "()Ljava/util/Properties;", false));
        code.add(new LdcInsnNode(key));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/util/Properties", "get", "(Ljava/lang/Object;)Ljava/lang/Object;", false));
        code.add(new VarInsnNode(Opcodes.ASTORE, functionLocal));
        code.add(new VarInsnNode(Opcodes.ALOAD, functionLocal));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, "java/util/function/Function"));
        code.add(new JumpInsnNode(Opcodes.IFEQ, skip));
        if (inputVector) code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        else code.add(new FieldInsnNode(Opcodes.GETSTATIC, "java/lang/Boolean", "TRUE", "Ljava/lang/Boolean;"));
        code.add(new VarInsnNode(Opcodes.ALOAD, functionLocal));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/util/function/Function"));
        String descriptor = hook.callback().substring(hook.callback().indexOf('('));
        if (Type.getArgumentTypes(descriptor).length == 0) {
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        } else {
            Type[] args = Type.getArgumentTypes(method.desc);
            int local = 1;
            for (int i = 0; i < hook.callbackArg(); i++) local += args[i].getSize();
            code.add(new VarInsnNode(Opcodes.ALOAD, local));
        }
        code.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/function/Function", "apply", "(Ljava/lang/Object;)Ljava/lang/Object;", true));
        if (inputVector) {
            code.add(new TypeInsnNode(Opcodes.CHECKCAST, "net/minecraft/world/phys/Vec2"));
            code.add(new FieldInsnNode(Opcodes.PUTFIELD, "net/minecraft/client/player/ClientInput", "moveVector", "Lnet/minecraft/world/phys/Vec2;"));
        } else {
            code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Boolean", "equals", "(Ljava/lang/Object;)Z", false));
            code.add(new JumpInsnNode(Opcodes.IFEQ, skip));
            code.add(new InsnNode(Opcodes.RETURN));
        }
        code.add(skip);
        return code;
    }
}
