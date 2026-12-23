package com.xybakaqaq.flowing.asm.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Injects into the target method, optionally gated by a module's enabled state.
 *
 * <p>Default mode (no {@link #invoke}): head/return-injects a constant return.
 * Ordinary module hooks are installed or removed on toggle. A module value of
 * {@code prop:key} additionally checks {@code Boolean.getBoolean(key)} before
 * applying the injected return.
 *
 * <p>Redirect mode ({@link #invoke} set): replaces the value produced by the
 * matched method call with {@link #returnValue} (keeping the original call when
 * the gate fails).
 *
 * <p>Property callbacks let patched vanilla code reach runtime hooks without
 * linking directly to client classes across module layers.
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

    /** Value callback: field read to wrap, as "owner/internal/Name.fieldName:desc". */
    String field() default "";

    /** Which matching invocation to redirect (0 = first). Only used with {@link #invoke}. */
    int invokeOrdinal() default 0;

    /**
     * Callback mode: static hook invoked at HEAD with a method parameter,
     * "owner/internal/Name.methodName()desc", e.g.
     * "com/xybakaqaq/flowing/bridge/PacketHooks.onSend(Ljava/lang/Object;)Z".
     * When the hook returns true, the target method returns {@link #returnValue}
     * (void methods just return). "prop-value:key" wraps a matching invocation
     * or field read, passing Object[]{targetReceiver, originalValue} to a JDK Function.
     * "prop-field:key" also writes the result back to a field owned by the target.
     * "prop-receiver:key" wraps a zero-argument instance invocation and passes
     * Object[]{invocationReceiver, originalValue} instead. "prop-observe:key"
     * observes without cancelling the method.
     * "prop-argument:key" replaces {@link #callbackArg} at the method head,
     * passing Object[]{targetReceiver, originalArgument} to a JDK Function.
     * "prop-argument-all:key" also appends the original method arguments.
     * "prop-result:key" wraps each return value at RETURN, passing
     * Object[]{targetReceiver, originalResult, methodArguments...} to a JDK Function.
     * Empty = callback mode off.
     */
    String callback() default "";

    /** Which method parameter (0-based) is passed to the {@link #callback}. */
    int callbackArg() default 0;

    /** Backing module name, or "prop:key" for a runtime property gate. Empty = unconditional. */
    String module() default "";

    /** Constant to return, parsed according to the target method's return type ("true", "1.0", "null", ...). */
    String returnValue();

    enum At {
        HEAD,
        RETURN
    }
}
