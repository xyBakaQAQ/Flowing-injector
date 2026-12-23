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

    /** Replace one argument through a JDK callback without changing the target's schema. */
    public static InsnList propertyArgumentCallback(MethodNode method, String key, int argument, boolean includeArguments) {
        Type[] arguments = Type.getArgumentTypes(method.desc);
        if (argument < 0 || argument >= arguments.length) {
            throw new IllegalArgumentException("Invalid callback argument: " + argument + " for " + method.name);
        }
        int local = (method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        for (int i = 0; i < argument; i++) local += arguments[i].getSize();
        Type type = arguments[argument];
        InsnList code = new InsnList();
        code.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), local));
        code.add(propertyValueCallback(method, key, type, -1, includeArguments));
        code.add(new VarInsnNode(type.getOpcode(Opcodes.ISTORE), local));
        return code;
    }

    /** Pass boxed target arguments to a JDK callback without adding any class members. */
    public static InsnList propertyCallback(MethodNode method, String key) {
        return propertyCallback(method, key, false);
    }

    /** Optionally prepend the receiver so callbacks can distinguish connections. */
    public static InsnList propertyCallback(MethodNode method, String key, boolean includeReceiver) {
        if (!Type.getReturnType(method.desc).equals(Type.VOID_TYPE)) {
            throw new IllegalArgumentException("Property callback requires a void target");
        }
        if (includeReceiver && (method.access & Opcodes.ACC_STATIC) != 0) {
            throw new IllegalArgumentException("Receiver callback requires an instance target");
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
        int argumentOffset = includeReceiver ? 1 : 0;
        code.add(new LdcInsnNode(args.length + argumentOffset));
        code.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
        if (includeReceiver) {
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new InsnNode(Opcodes.ICONST_0));
            code.add(new VarInsnNode(Opcodes.ALOAD, 0));
            code.add(new InsnNode(Opcodes.AASTORE));
        }
        int local = (method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        for (int i = 0; i < args.length; i++) {
            Type arg = args[i];
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new LdcInsnNode(i + argumentOffset));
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
        return patched + PatchEngine.apply(target, new PatchEngine.PatchDef(patch.targetClassName(), ordinary));
    }

    /** Observe receiver and arguments without changing the target's return or control flow. */
    public static InsnList propertyObserver(MethodNode method, String key) {
        InsnList code = new InsnList();
        LabelNode skip = new LabelNode();
        int functionLocal = method.maxLocals++;
        emitPropertyFunction(code, key, functionLocal, skip);
        code.add(new VarInsnNode(Opcodes.ALOAD, functionLocal));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/util/function/Function"));
        Type[] args = Type.getArgumentTypes(method.desc);
        code.add(new LdcInsnNode(args.length + 1));
        code.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
        code.add(new InsnNode(Opcodes.DUP));
        code.add(new InsnNode(Opcodes.ICONST_0));
        emitReceiver(code, method);
        code.add(new InsnNode(Opcodes.AASTORE));
        int local = (method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        for (int i = 0; i < args.length; i++) {
            Type arg = args[i];
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new LdcInsnNode(i + 1));
            code.add(new VarInsnNode(arg.getOpcode(Opcodes.ILOAD), local));
            emitBox(code, arg);
            code.add(new InsnNode(Opcodes.AASTORE));
            local += arg.getSize();
        }
        code.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/function/Function", "apply",
                "(Ljava/lang/Object;)Ljava/lang/Object;", true));
        code.add(new InsnNode(Opcodes.POP));
        code.add(skip);
        return code;
    }

    /** Wrap one value already on the operand stack; absent callbacks retain the original value. */
    public static InsnList propertyValueCallback(MethodNode method, String key, Type type) {
        return propertyValueCallback(method, key, type, -1);
    }

    /** Use a captured invocation receiver, or the target method's receiver when its local is negative. */
    public static InsnList propertyValueCallback(MethodNode method, String key, Type type, int receiverLocal) {
        return propertyValueCallback(method, key, type, receiverLocal, false);
    }

    public static InsnList propertyResultCallback(MethodNode method, String key) {
        return propertyValueCallback(method, key, Type.getReturnType(method.desc), -1, true);
    }

    private static InsnList propertyValueCallback(MethodNode method, String key, Type type,
                                                  int receiverLocal, boolean includeArguments) {
        if (type.equals(Type.VOID_TYPE)) {
            throw new IllegalArgumentException("Value callback requires a non-void value");
        }
        InsnList code = new InsnList();
        LabelNode original = new LabelNode();
        LabelNode end = new LabelNode();
        int valueLocal = method.maxLocals;
        method.maxLocals += type.getSize();
        int functionLocal = method.maxLocals++;
        code.add(new VarInsnNode(type.getOpcode(Opcodes.ISTORE), valueLocal));
        emitPropertyFunction(code, key, functionLocal, original);
        code.add(new VarInsnNode(Opcodes.ALOAD, functionLocal));
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/util/function/Function"));
        Type[] arguments = includeArguments ? Type.getArgumentTypes(method.desc) : new Type[0];
        code.add(new LdcInsnNode(2 + arguments.length));
        code.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
        code.add(new InsnNode(Opcodes.DUP));
        code.add(new InsnNode(Opcodes.ICONST_0));
        if (receiverLocal >= 0) code.add(new VarInsnNode(Opcodes.ALOAD, receiverLocal));
        else emitReceiver(code, method);
        code.add(new InsnNode(Opcodes.AASTORE));
        code.add(new InsnNode(Opcodes.DUP));
        code.add(new InsnNode(Opcodes.ICONST_1));
        code.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), valueLocal));
        emitBox(code, type);
        code.add(new InsnNode(Opcodes.AASTORE));
        int argumentLocal = (method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0;
        for (int i = 0; i < arguments.length; i++) {
            Type argument = arguments[i];
            code.add(new InsnNode(Opcodes.DUP));
            code.add(new LdcInsnNode(i + 2));
            code.add(new VarInsnNode(argument.getOpcode(Opcodes.ILOAD), argumentLocal));
            emitBox(code, argument);
            code.add(new InsnNode(Opcodes.AASTORE));
            argumentLocal += argument.getSize();
        }
        code.add(new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/function/Function", "apply",
                "(Ljava/lang/Object;)Ljava/lang/Object;", true));
        emitUnbox(code, type);
        code.add(new JumpInsnNode(Opcodes.GOTO, end));
        code.add(original);
        code.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), valueLocal));
        code.add(end);
        return code;
    }

    private static void emitPropertyFunction(InsnList code, String key, int functionLocal, LabelNode missing) {
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/System", "getProperties", "()Ljava/util/Properties;", false));
        code.add(new LdcInsnNode(key));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/util/Properties", "get", "(Ljava/lang/Object;)Ljava/lang/Object;", false));
        code.add(new VarInsnNode(Opcodes.ASTORE, functionLocal));
        code.add(new VarInsnNode(Opcodes.ALOAD, functionLocal));
        code.add(new TypeInsnNode(Opcodes.INSTANCEOF, "java/util/function/Function"));
        code.add(new JumpInsnNode(Opcodes.IFEQ, missing));
    }

    private static void emitReceiver(InsnList code, MethodNode method) {
        if ((method.access & Opcodes.ACC_STATIC) == 0) code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        else code.add(new InsnNode(Opcodes.ACONST_NULL));
    }

    private static void emitBox(InsnList code, Type type) {
        if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) return;
        String wrapper = wrapper(type);
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, wrapper, "valueOf",
                "(" + type.getDescriptor() + ")L" + wrapper + ";", false));
    }

    private static void emitUnbox(InsnList code, Type type) {
        if (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY) {
            code.add(new TypeInsnNode(Opcodes.CHECKCAST, type.getInternalName()));
            return;
        }
        String wrapper = wrapper(type);
        String method = switch (type.getSort()) {
            case Type.BOOLEAN -> "booleanValue";
            case Type.BYTE -> "byteValue";
            case Type.CHAR -> "charValue";
            case Type.SHORT -> "shortValue";
            case Type.INT -> "intValue";
            case Type.FLOAT -> "floatValue";
            case Type.LONG -> "longValue";
            case Type.DOUBLE -> "doubleValue";
            default -> throw new IllegalArgumentException("Unsupported value type: " + type);
        };
        code.add(new TypeInsnNode(Opcodes.CHECKCAST, wrapper));
        code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, wrapper, method,
                "()" + type.getDescriptor(), false));
    }

    private static String wrapper(Type type) {
        return switch (type.getSort()) {
            case Type.BOOLEAN -> "java/lang/Boolean";
            case Type.BYTE -> "java/lang/Byte";
            case Type.CHAR -> "java/lang/Character";
            case Type.SHORT -> "java/lang/Short";
            case Type.INT -> "java/lang/Integer";
            case Type.FLOAT -> "java/lang/Float";
            case Type.LONG -> "java/lang/Long";
            case Type.DOUBLE -> "java/lang/Double";
            default -> throw new IllegalArgumentException("Unsupported primitive value: " + type);
        };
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
