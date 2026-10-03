package com.xybakaqaq.flowing.agent;

import java.io.File;
import java.lang.instrument.Instrumentation;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Map;
import com.xybakaqaq.flowing.utils.system.FileLogger;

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
    }

    /** @return the Instrumentation stashed at attach, or null when not attached. */
    public static Instrumentation getInstrumentation() {
        Object inst = System.getProperties().get(INSTRUMENTATION_KEY);
        return inst instanceof Instrumentation ? (Instrumentation) inst : null;
    }

    // ---- client bootstrap (module system) ----

    private static synchronized void startClient(String args) {
        try {
            if (System.getProperty("flowing.agent.loaded") != null) {
                return;
            }
            ClassLoader gameLoader = findGameClassLoader();
            if (gameLoader == null) {
                FileLogger.INSTANCE.warn("no game class loader found, modules not started");
                return;
            }
            File jarFile = jarFile();
            // Load the client from a private copy: if the agent jar is rebuilt
            // (replaced on disk) while the game is running, the live ZipFile
            // would read stale offsets and fail with "invalid LOC header" when
            // lazily loading classes.
            File runtimeCopy = File.createTempFile("flowing-agent-", ".jar");
            runtimeCopy.deleteOnExit();
            java.nio.file.Files.copy(jarFile.toPath(), runtimeCopy.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            URL[] urls = {runtimeCopy.toURI().toURL()};
            // NOTE: never closed on purpose — the client keeps loading classes
            // lazily (event handlers, modules) for the rest of the game's life.
            URLClassLoader agentLoader = new URLClassLoader(urls, gameLoader);
            Class<?> agentMain = agentLoader.loadClass("com.xybakaqaq.flowing.agent.AgentMain");
            agentMain.getMethod("onAttach", String.class).invoke(null, args != null ? args : "");
        } catch (Throwable t) {
            FileLogger.INSTANCE.error("failed to start client", t);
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
