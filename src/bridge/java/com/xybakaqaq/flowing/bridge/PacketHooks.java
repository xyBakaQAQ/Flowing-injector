package com.xybakaqaq.flowing.bridge;

import java.util.function.Function;

/**
 * Link bridge between patched vanilla classes and the Flowing client. This
 * class is appended to the BOOTSTRAP class loader search at attach time (and
 * the minecraft module gets a reads-edge to it), so woven vanilla bytecode can
 * call it directly. It must stay free of ANY non-java.base references: the
 * bootstrap loader cannot see Minecraft classes, which is why packets pass
 * through as plain {@link Object}.
 */
public final class PacketHooks {
    /** Set by the client (PacketInterceptor). Object packet -> true = consume (skip vanilla send). */
    public static volatile Function<Object, Boolean> sendHandler;

    private PacketHooks() {
    }

    /** Called from the patched net.minecraft.network.Connection#send. */
    public static boolean onSend(Object packet) {
        Function<Object, Boolean> handler = sendHandler;
        try {
            return handler != null && Boolean.TRUE.equals(handler.apply(packet));
        } catch (Throwable t) {
            return false; // never break the game's network pipeline
        }
    }
}
