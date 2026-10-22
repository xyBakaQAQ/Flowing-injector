package com.xybakaqaq.flowing.agent;

import java.io.File;
import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.Set;

import com.xybakaqaq.flowing.utils.system.FileLogger;

/** JDK-only attach entry; game types are loaded solely by the private client loader. */
public final class PatchAgent {
    private static final String INSTRUMENTATION_KEY = "flowing.instrumentation";
    private static ClassFileTransformer transformer;
    private static URLClassLoader clientLoader;

    private PatchAgent() {
    }

    public static synchronized void agentmain(String args, Instrumentation instrumentation) {
        // Reattaching to an active client must not erase its current session's diagnostics.
        if (System.getProperty("flowing.agent.loaded") != null) return;
        FileLogger.INSTANCE.startSession();
        System.clearProperty("flowing.agent.error");
        try {
            prepareInstrumentation(instrumentation);
            startClient(args, instrumentation);
        } catch (RuntimeException | LinkageError failure) {
            System.setProperty("flowing.agent.phase", "failed");
            System.setProperty("flowing.agent.error", failure.toString());
            FileLogger.INSTANCE.error("Flowing attach failed", failure);
            // The JVM prints uncaught agentmain failures to the game's stderr.
            // Native and official attach helpers read our explicit readiness state instead.
        }
    }

    private static synchronized void prepareInstrumentation(Instrumentation instrumentation) {
        if (!instrumentation.isRetransformClassesSupported()) {
            throw new IllegalStateException("This JVM does not support class retransformation");
        }
        System.getProperties().put(INSTRUMENTATION_KEY, instrumentation);
    }

    public static Instrumentation getInstrumentation() {
        Object value = System.getProperties().get(INSTRUMENTATION_KEY);
        return value instanceof Instrumentation instrumentation ? instrumentation : null;
    }

    private static synchronized void startClient(String args, Instrumentation instrumentation) {
        if (System.getProperty("flowing.agent.loaded") != null) return;
        if (System.getProperty("flowing.agent.rollback.failed") != null) {
            throw new IllegalStateException("Previous rollback failed; restart the game before attaching again");
        }
        File runtimeCopy = null;
        URLClassLoader loader = null;
        ClassFileTransformer candidate = null;
        try {
            FileLogger.INSTANCE.info("Attaching to JVM {}, Java {}", ProcessHandle.current().pid(), System.getProperty("java.version"));
            ClassLoader gameLoader = findGameClassLoader(instrumentation);
            File jar = new File(PatchAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            if (!jar.isFile()) throw new IllegalStateException("Attach requires the packaged flowing-agent.jar: " + jar);
            // Keep lazy class reads stable when a later build replaces the original jar.
            runtimeCopy = File.createTempFile("flowing-agent-", ".jar");
            runtimeCopy.deleteOnExit();
            Files.copy(jar.toPath(), runtimeCopy.toPath(), StandardCopyOption.REPLACE_EXISTING);
            loader = new ClientClassLoader(runtimeCopy.toURI().toURL(), gameLoader);
            // The client and its patch definitions must come from the same immutable jar copy.
            candidate = (ClassFileTransformer) loader.loadClass("com.xybakaqaq.flowing.agent.FlowingTransformer")
                    .getConstructor().newInstance();
            instrumentation.addTransformer(candidate, true);
            transformer = candidate;
            Class<?> entry = loader.loadClass("com.xybakaqaq.flowing.agent.AgentMain");
            entry.getMethod("onAttach", String.class).invoke(null, args != null ? args : "");
            clientLoader = loader;
        } catch (Exception | LinkageError failure) {
            Throwable cause = failure instanceof InvocationTargetException invocation ? invocation.getCause() : failure;
            boolean rollbackFailed = System.getProperty("flowing.agent.rollback.failed") != null;
            if (!rollbackFailed && candidate != null) {
                try {
                    instrumentation.removeTransformer(candidate);
                    transformer = null;
                } catch (RuntimeException removeFailure) {
                    cause.addSuppressed(removeFailure);
                    System.setProperty("flowing.agent.rollback.failed", "true");
                    rollbackFailed = true;
                }
            }
            if (rollbackFailed) {
                // An event listener or method hook may still need this loader until process exit.
                clientLoader = loader;
            } else if (loader != null) {
                try {
                    loader.close();
                } catch (Exception closeFailure) {
                    cause.addSuppressed(closeFailure);
                }
            }
            if (!rollbackFailed && runtimeCopy != null) {
                try {
                    Files.deleteIfExists(runtimeCopy.toPath());
                } catch (Exception deleteFailure) {
                    cause.addSuppressed(deleteFailure);
                }
            }
            throw new IllegalStateException("Flowing attach failed: " + cause.getMessage(), cause);
        }
    }

    private static ClassLoader findGameClassLoader(Instrumentation instrumentation) {
        Class<?>[] loaded = instrumentation.getAllLoadedClasses();
        Set<ClassLoader> candidates = new LinkedHashSet<>();
        for (Class<?> type : loaded) {
            if (type.getName().equals("net.minecraft.client.Minecraft")) candidates.add(type.getClassLoader());
        }
        // Some launchers do not retain the game loader as a thread's context loader.
        for (Class<?> type : loaded) {
            String name = type.getName();
            if (name.startsWith("net.minecraft.") || name.startsWith("net.neoforged.")) {
                candidates.add(type.getClassLoader());
            }
        }
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            candidates.add(thread.getContextClassLoader());
        }

        Throwable minecraftFailure = null;
        Throwable neoForgeFailure = null;
        for (ClassLoader loader : candidates) {
            if (loader == null) continue;
            try {
                Class.forName("net.minecraft.client.Minecraft", false, loader);
            } catch (ClassNotFoundException | LinkageError failure) {
                if (failure instanceof LinkageError) minecraftFailure = failure;
                continue;
            }
            try {
                Class.forName("net.neoforged.neoforge.common.NeoForge", false, loader);
                FileLogger.INSTANCE.info("Using game class loader {} ({})", loader.getName(), loader.getClass().getName());
                return loader;
            } catch (ClassNotFoundException | LinkageError failure) {
                // Keep the actual resolution failure instead of reporting the JVM as a launcher.
                if (neoForgeFailure == null) neoForgeFailure = failure;
            }
        }
        long pid = ProcessHandle.current().pid();
        if (neoForgeFailure != null) {
            throw new IllegalStateException("Minecraft was found in JVM " + pid
                    + ", but its class loaders cannot resolve NeoForge. Flowing requires Minecraft 1.21.8 with NeoForge.",
                    neoForgeFailure);
        }
        throw new IllegalStateException("Minecraft client class loader was not found in JVM " + pid
                + ". Select the game JVM instead of HMCL or another launcher, and wait until the game has started.",
                minecraftFailure);
    }

    /** Client classes come from the attached jar; Minecraft/NeoForge remain owned by the game. */
    private static final class ClientClassLoader extends URLClassLoader {
        static {
            registerAsParallelCapable();
        }

        private ClientClassLoader(URL jar, ClassLoader parent) {
            super("Flowing client", new URL[]{jar}, parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("com.xybakaqaq.flowing.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                if (type == null) type = findClass(name);
                if (resolve) resolveClass(type);
                return type;
            }
        }

        @Override
        public URL getResource(String name) {
            // Patch metadata must match the jar that supplied the client classes.
            if (isClientResource(name)) return findResource(name);
            return super.getResource(name);
        }

        @Override
        public Enumeration<URL> getResources(String name) throws IOException {
            return isClientResource(name) ? findResources(name) : super.getResources(name);
        }

        private static boolean isClientResource(String name) {
            return name.startsWith("com/xybakaqaq/flowing/") || name.startsWith("assets/flowing/");
        }
    }
}
