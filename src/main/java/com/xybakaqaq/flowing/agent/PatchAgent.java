package com.xybakaqaq.flowing.agent;

import java.io.File;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarFile;

/**
 * Java-agent entry point of flowing-agent.jar. Runs on a JVM-owned thread
 * (attach listener / agent startup), so the whole client bootstrap happens
 * here in pure Java: install the patch transformer, then start the client
 * (AgentMain) through a URLClassLoader parented on the game class loader.
 *
 * <p>Must stay free of Minecraft/NeoForge references: this class loads on the
 * system class loader, which cannot see game classes.
 */
public final class PatchAgent {
    private static final String INSTRUMENTATION_KEY = "flowing.instrumentation";
    private static volatile boolean transformerInstalled;

    private PatchAgent() {
    }

    public static void premain(String args, Instrumentation inst) {
        bootstrap(args, inst);
    }

    public static void agentmain(String args, Instrumentation inst) {
        bootstrap(args, inst);
    }

    private static void bootstrap(String args, Instrumentation inst) {
        install(inst);
        startClient(args);
    }

    private static synchronized void install(Instrumentation inst) {
        System.getProperties().put(INSTRUMENTATION_KEY, inst);
        if (!transformerInstalled) {
            inst.addTransformer(new FlowingTransformer(), true);
            transformerInstalled = true;
        }
        appendBridge(inst);
    }

    /** @return the Instrumentation stashed at attach, or null when not attached. */
    public static Instrumentation getInstrumentation() {
        Object inst = System.getProperties().get(INSTRUMENTATION_KEY);
        return inst instanceof Instrumentation ? (Instrumentation) inst : null;
    }

    private static volatile boolean bridgeReady;

    /** @return whether the bootstrap link bridge is ready for callback patches. */
    public static boolean isBridgeReady() {
        return bridgeReady;
    }

    // Appends flowing-bridge.jar to the bootstrap loader search and grants the
    // minecraft module a reads-edge to it: woven vanilla bytecode calls the
    // bridge directly, and named modules cannot link against unnamed-module
    // classes (bootstrap) without that edge. In classpath (dev) runtimes the
    // game is unnamed itself and reads everything anyway.
    private static void appendBridge(Instrumentation inst) {
        if (bridgeReady) {
            return;
        }
        try {
            File bridge = new File(jarFile().getParentFile(), "flowing-bridge.jar");
            if (!bridge.isFile()) {
                System.err.println("[flowing-agent] flowing-bridge.jar missing, packet interception disabled");
                return;
            }
            inst.appendToBootstrapClassLoaderSearch(new JarFile(bridge));
            Module bridgeModule = Class.forName("com.xybakaqaq.flowing.bridge.PacketHooks").getModule();
            ModuleLayer.boot().findModule("minecraft").ifPresent(minecraft -> {
                if (!minecraft.canRead(bridgeModule)) {
                    try {
                        inst.redefineModule(minecraft, Set.of(bridgeModule), Map.of(), Map.of(), Set.of(), Map.of());
                    } catch (Throwable t) {
                        throw new IllegalStateException("redefineModule failed", t);
                    }
                }
            });
            bridgeReady = true;
        } catch (Throwable t) {
            System.err.println("[flowing-agent] bridge setup failed: " + t);
        }
    }

    // ---- client bootstrap (module system) ----

    private static void startClient(String args) {
        try {
            ClassLoader gameLoader = findGameClassLoader();
            if (gameLoader == null) {
                System.err.println("[flowing-agent] no game class loader found, modules not started");
                return;
            }
            File jarFile = jarFile();
            URL[] urls = {jarFile.toURI().toURL()};
            // NOTE: never closed on purpose — the client keeps loading classes
            // lazily (event handlers, modules) for the rest of the game's life.
            URLClassLoader agentLoader = new URLClassLoader(urls, gameLoader);
            Class<?> agentMain = agentLoader.loadClass("com.xybakaqaq.flowing.agent.AgentMain");
            agentMain.getMethod("onAttach", String.class).invoke(null, args != null ? args : "");
        } catch (Throwable t) {
            System.err.println("[flowing-agent] failed to start client: " + t);
        }
    }

    /** The jar this class was loaded from. */
    private static File jarFile() throws Exception {
        return new File(PatchAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    /** Finds a class loader that can see Minecraft classes, by probing thread context loaders. */
    private static ClassLoader findGameClassLoader() {
        for (Map.Entry<Thread, StackTraceElement[]> entry : Thread.getAllStackTraces().entrySet()) {
            ClassLoader loader = entry.getKey().getContextClassLoader();
            if (loader == null) {
                continue;
            }
            try {
                loader.loadClass("net.minecraft.client.Minecraft");
                return loader;
            } catch (Throwable ignored) {
            }
        }
        return null;
    }
}
