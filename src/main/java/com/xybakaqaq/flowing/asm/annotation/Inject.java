package com.xybakaqaq.flowing.asm.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Injects into the target method, optionally gated by a module's enabled state.
 *
 * <p>Default mode (no {@link #invoke}): head/return-injects a constant return:
 * <pre>
 * if (module.isEmpty() || ModuleManager.getInstance().getModule(module).isEnabled()) return returnValue;
 * </pre>
 *
 * <p>Redirect mode ({@link #invoke} set): replaces the value produced by the
 * matched method call with {@link #returnValue} (keeping the original call when
 * the gate fails).
 *
 * The agent jar is appended to the system class loader search by flowing.dll,
 * so patched vanilla code can call the client directly and the patch always
 * follows the module toggle with no extra wiring.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Inject {
    /** Target method name, e.g. "forceBrightLightmap" */
    String method();

    /** Target method descriptor, e.g. "()Z" */
    String desc();

    At at() default At.HEAD;

    /**
     * Redirect mode: invocation to replace, as "owner/internal/Name.methodName()desc",
     * e.g. "java/lang/Double.floatValue()F". Empty = constant-return injection.
     */
    String invoke() default "";

    /** Which matching invocation to redirect (0 = first). Only used with {@link #invoke}. */
    int invokeOrdinal() default 0;

    /**
     * Callback mode: static hook invoked at HEAD with a method parameter,
     * "owner/internal/Name.methodName()desc", e.g.
     * "com/xybakaqaq/flowing/bridge/PacketHooks.onSend(Ljava/lang/Object;)Z".
     * When the hook returns true, the target method returns {@link #returnValue}
     * (void methods just return). Empty = callback mode off.
     */
    String callback() default "";

    /** Which method parameter (0-based) is passed to the {@link #callback}. */
    int callbackArg() default 0;

    /** Gate: name of the backing module, e.g. "FullBright". Empty = unconditional. */
    String module() default "";

    /** Constant to return, parsed according to the target method's return type ("true", "1.0", "null", ...). */
    String returnValue();

    enum At {
        HEAD,
        RETURN
    }
}
