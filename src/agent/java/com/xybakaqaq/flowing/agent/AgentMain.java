package com.xybakaqaq.flowing.agent;

import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import net.minecraft.client.Minecraft;

import com.xybakaqaq.flowing.Flowing;
import com.xybakaqaq.flowing.asm.PatchController;
import com.xybakaqaq.flowing.config.ConfigManager;
import com.xybakaqaq.flowing.events.EventManager;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;

/** Game-side bootstrap, loaded privately by the JDK-only PatchAgent. */
public final class AgentMain {
    private static final String LOADED = "flowing.agent.loaded";
    private static final String LOADING = "flowing.agent.loading";
    private static final String ROLLBACK_FAILED = "flowing.agent.rollback.failed";

    private AgentMain() {
    }

    /** Returns only after the client is ready, or throws the initialization failure. */
    public static void onAttach(String options) {
        Properties properties = System.getProperties();
        synchronized (properties) {
            if (properties.containsKey(LOADED)) return;
            if (properties.containsKey(ROLLBACK_FAILED)) {
                throw new IllegalStateException("Previous patch rollback failed; restart the game before attaching again");
            }
            if (properties.containsKey(LOADING)) {
                throw new IllegalStateException("Flowing is already initializing");
            }
            properties.setProperty(LOADING, "true");
        }

        BootstrapTask task = new BootstrapTask(options);
        try {
            phase("waiting-for-game-thread");
            Minecraft mc = Minecraft.getInstance();
            if (mc.isSameThread()) task.run();
            else mc.execute(task);
            task.await();
        } catch (RuntimeException | Error failure) {
            // A queued task must never initialize later after attach was reported as failed.
            if (task.cancelIfPending(failure)) {
                System.clearProperty(LOADING);
                phase("failed");
            }
            throw failure;
        }
    }

    private static void initialize(String options) {
        Map<String, Object> previousProperties = snapshotRuntimeProperties();
        boolean modulesInitialized = false;
        try {
            phase("modules-and-callbacks");
            EventManager.initialize();
            modulesInitialized = true;
            phase("configuration");
            ConfigManager.init();
            phase("patches");
            PatchController.install();
            phase("events");
            EventManager.register();
            ConfigManager.startSaving();
            System.setProperty(LOADED, "true");
            phase("ready");
            Flowing.LOGGER.info("Flowing initialized, options: {}", options);
        } catch (RuntimeException | Error failure) {
            String failedPhase = System.getProperty("flowing.agent.phase");
            boolean restored = cleanup(failure, EventManager::unregister);
            restored &= cleanup(failure, ConfigManager::close);
            restored &= cleanup(failure, PatchController::shutdown);
            if (modulesInitialized) {
                for (Module module : ModuleManager.getInstance().getModules()) {
                    restored &= cleanup(failure, () -> module.setEnabled(false));
                }
            }
            restoreRuntimeProperties(previousProperties);
            if (!restored) System.setProperty(ROLLBACK_FAILED, "true");
            System.clearProperty(LOADED);
            phase("failed");
            Flowing.LOGGER.error("Flowing initialization failed during {}", failedPhase, failure);
            throw failure;
        } finally {
            System.clearProperty(LOADING);
        }
    }

    private static boolean cleanup(Throwable failure, Runnable action) {
        try {
            action.run();
            return true;
        } catch (RuntimeException | Error cleanupFailure) {
            failure.addSuppressed(cleanupFailure);
            return false;
        }
    }

    private static boolean isRuntimeProperty(Object key) {
        return key instanceof String name && (name.startsWith("flowing.callback.") || name.startsWith("flowing.camera."));
    }

    private static Map<String, Object> snapshotRuntimeProperties() {
        Map<String, Object> snapshot = new HashMap<>();
        Properties properties = System.getProperties();
        synchronized (properties) {
            properties.forEach((key, value) -> {
                if (isRuntimeProperty(key)) snapshot.put((String) key, value);
            });
        }
        return snapshot;
    }

    private static void restoreRuntimeProperties(Map<String, Object> snapshot) {
        Properties properties = System.getProperties();
        synchronized (properties) {
            properties.keySet().removeIf(AgentMain::isRuntimeProperty);
            properties.putAll(snapshot);
        }
    }

    private static void phase(String phase) {
        System.setProperty("flowing.agent.phase", phase);
        Flowing.LOGGER.info("Bootstrap phase: {}", phase);
    }

    private static final class BootstrapTask implements Runnable {
        private final String options;
        private final CompletableFuture<Void> completion = new CompletableFuture<>();
        private boolean started;
        private boolean cancelled;

        private BootstrapTask(String options) {
            this.options = options;
        }

        @Override
        public void run() {
            synchronized (this) {
                if (cancelled) return;
                started = true;
            }
            try {
                initialize(options);
                completion.complete(null);
            } catch (RuntimeException | Error failure) {
                completion.completeExceptionally(failure);
            }
        }

        private synchronized boolean cancelIfPending(Throwable failure) {
            if (started) return false;
            cancelled = true;
            completion.completeExceptionally(failure);
            return true;
        }

        private void await() {
            try {
                completion.get(30, TimeUnit.SECONDS);
            } catch (TimeoutException timeout) {
                IllegalStateException failure = new IllegalStateException("Game thread did not start Flowing within 30 seconds", timeout);
                if (cancelIfPending(failure)) throw failure;
                // Keep the loader alive until an in-progress commit or rollback finishes.
                completion.join();
            } catch (InterruptedException interrupted) {
                IllegalStateException failure = new IllegalStateException("Flowing attach interrupted", interrupted);
                try {
                    if (cancelIfPending(failure)) throw failure;
                    completion.join();
                } finally {
                    Thread.currentThread().interrupt();
                }
            } catch (ExecutionException failure) {
                Throwable cause = failure.getCause();
                if (cause instanceof RuntimeException runtime) throw runtime;
                if (cause instanceof Error error) throw error;
                throw new IllegalStateException("Flowing initialization failed", cause);
            }
        }
    }
}
