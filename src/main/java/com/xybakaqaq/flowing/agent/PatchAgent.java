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
import java.util.HashSet;
import java.util.Set;

import com.xybakaqaq.flowing.utils.system.FileLogger;

/** JDK-only attach entry; game types are loaded solely by the private client loader. */
public final class PatchAgent {
    private static final String INSTRUMENTATION_KEY = "flowing.instrumentation";
    private static ClassFileTransformer transformer;
    private static URLClassLoader clientLoader;

    private PatchAgent() {
    }

    public static void agentmain(String args, Instrumentation instrumentation) {
        prepareInstrumentation(instrumentation);
        startClient(args, instrumentation);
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
            ClassLoader gameLoader = findGameClassLoader(instrumentation);
            if (gameLoader == null) throw new IllegalStateException("Minecraft client class loader was not found");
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
            FileLogger.INSTANCE.error("Flowing attach failed", cause);
            throw new IllegalStateException("Flowing attach failed: " + cause.getMessage(), cause);
        }
    }

    private static ClassLoader findGameClassLoader(Instrumentation instrumentation) {
        for (Class<?> type : instrumentation.getAllLoadedClasses()) {
            if (type.getName().equals("net.minecraft.client.Minecraft") && canSeeGame(type.getClassLoader())) {
                return type.getClassLoader();
            }
        }
        Set<ClassLoader> checked = new HashSet<>();
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            ClassLoader loader = thread.getContextClassLoader();
            if (loader != null && checked.add(loader) && canSeeGame(loader)) return loader;
        }
        return null;
    }

    private static boolean canSeeGame(ClassLoader loader) {
        if (loader == null) return false;
        try {
            Class.forName("net.minecraft.client.Minecraft", false, loader);
            Class.forName("net.neoforged.neoforge.common.NeoForge", false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError ignored) {
            return false;
        }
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
