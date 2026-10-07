package com.xybakaqaq.flowing.asm.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a class as a patch for the given target class (dotted binary name,
 * e.g. "net.minecraft.client.Minecraft"). Patch classes live in
 * {@code com.xybakaqaq.flowing.patch} and must be registered in
 * {@code PatchEngine.PATCH_CLASSES} for hot attachment.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Patch {
    String value();
}
