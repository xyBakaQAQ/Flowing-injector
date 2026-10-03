package com.xybakaqaq.flowing.config;

import java.io.File;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.client.Minecraft;

import com.xybakaqaq.flowing.Flowing;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.render.DragState;
import com.xybakaqaq.flowing.utils.system.WindowTitle;

/**
 * Persists client state to {@code %APPDATA%/Flowing/<version-server>.json}: module
 * enabled states, keybinds and setting values, plus the draggable HUD
 * components' positions (stored as resolution-independent fractions).
 *
 * <p>Writes are debounced: callers mark the config dirty via
 * {@link #requestSave()} and {@link #onTick()} flushes at most once a second;
 * a shutdown hook catches the final state.
 */
public final class ConfigManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static boolean loading;
    private static volatile boolean initialized;
    private static volatile boolean dirty;
    private static long lastSave;
    private static File profileFile;

    // Loaded component positions waiting for their DragState to register
    // (widget classes load lazily, possibly after the config is read).
    private static final Map<String, double[]> pendingComponents = new HashMap<>();

    private ConfigManager() {
    }

    public static boolean isLoading() {
        return loading;
    }

    /** Applies a stored position when its component registers. Called from DragState's constructor. */
    public static void onComponentRegistered(String name, DragState drag) {
        double[] pending = pendingComponents.get(name);
        if (pending != null && pending[0] >= 0.0 && pending[1] >= 0.0) {
            drag.setFraction(pending[0], pending[1]);
        }
    }

    /** Loads the config (if any) and arms saving. Called from AgentMain after module init. */
    public static synchronized void init() {
        if (initialized) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(ConfigManager::init);
            return;
        }
        boolean needsSave = !configFile().isFile();
        load();
        initialized = true;
        Runtime.getRuntime().addShutdownHook(new Thread(ConfigManager::save, "flowing-config-save"));
        if (needsSave) {
            dirty = true;
        }
    }

    /** Marks the config dirty; the next {@link #onTick()} flush writes it. */
    public static void requestSave() {
        if (initialized && !loading) {
            dirty = true;
        }
    }

    /** Debounced flush, driven by the client tick. */
    public static void onTick() {
        if (!dirty) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastSave < 1000L) {
            return;
        }
        dirty = false;
        lastSave = now;
        save();
    }

    public static synchronized void load() {
        File file = profileFileForLoad();
        if (!file.isFile()) {
            return;
        }
        loading = true;
        try (Reader reader = Files.newBufferedReader(file.toPath())) {
            JsonObject root = objectValue(JsonParser.parseReader(reader));
            if (root == null) {
                throw new IllegalArgumentException("Config root must be an object");
            }

            JsonObject modules = objectValue(root.get("modules"));
            if (modules != null) {
                for (Module module : ModuleManager.getInstance().getModules()) {
                    JsonObject moduleObject = objectValue(modules.get(module.getName()));
                    if (moduleObject != null) {
                        try {
                            applyModule(module, moduleObject);
                        } catch (Exception e) {
                            Flowing.LOGGER.warn("Failed to apply config for module {}", module.getName(), e);
                        }
                    }
                }
            }

            JsonObject components = objectValue(root.get("components"));
            if (components != null) {
                for (Map.Entry<String, JsonElement> entry : components.entrySet()) {
                    if (entry.getValue() instanceof JsonObject object
                            && object.has("fx") && object.has("fy")) {
                        try {
                            pendingComponents.put(entry.getKey(),
                                    new double[]{finiteNumber(object.get("fx")), finiteNumber(object.get("fy"))});
                        } catch (Exception e) {
                            Flowing.LOGGER.warn("Skipping invalid config position for {}", entry.getKey(), e);
                        }
                    }
                }
                // Widgets that already registered before the load get their position now
                for (Map.Entry<String, DragState> entry : DragState.all().entrySet()) {
                    onComponentRegistered(entry.getKey(), entry.getValue());
                }
            }
        } catch (Exception e) {
            Flowing.LOGGER.warn("Failed to load flowing config", e);
        } finally {
            loading = false;
        }
    }

    public static synchronized void save() {
        if (!initialized) {
            return;
        }
        Path temporaryFile = null;
        try {
            JsonObject root = snapshot();
            Path file = configFile().toPath();
            Files.createDirectories(file.getParent());
            temporaryFile = Files.createTempFile(file.getParent(), "config-", ".tmp");
            try (Writer writer = Files.newBufferedWriter(temporaryFile)) {
                GSON.toJson(root, writer);
            }
            try {
                Files.move(temporaryFile, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            dirty = true;
            Flowing.LOGGER.warn("Failed to save flowing config", e);
        } finally {
            if (temporaryFile != null) {
                try {
                    Files.deleteIfExists(temporaryFile);
                } catch (Exception e) {
                    Flowing.LOGGER.warn("Failed to remove temporary config file", e);
                }
            }
        }
    }

    private static JsonObject snapshot() {
        JsonObject root = new JsonObject();
        JsonObject modules = new JsonObject();
        for (Module module : ModuleManager.getInstance().getModules()) {
            JsonObject moduleObject = new JsonObject();
            moduleObject.addProperty("enabled", module.isEnabled());
            moduleObject.addProperty("key", module.getKey());
            JsonObject settings = new JsonObject();
            for (Setting<?> setting : module.getSettings()) {
                Object value = setting.getValue();
                if (value instanceof Boolean b) {
                    settings.addProperty(setting.getName(), b);
                } else if (value instanceof Number n) {
                    settings.addProperty(setting.getName(), n);
                } else if (value != null) {
                    settings.addProperty(setting.getName(), value.toString());
                }
            }
            moduleObject.add("settings", settings);
            modules.add(module.getName(), moduleObject);
        }
        root.add("modules", modules);

        JsonObject components = new JsonObject();
        // Live positions override the loaded-but-unregistered ones, which are
        // kept so a widget that never loaded this run doesn't lose its spot.
        for (Map.Entry<String, double[]> entry : pendingComponents.entrySet()) {
            writeComponent(components, entry.getKey(), entry.getValue()[0], entry.getValue()[1]);
        }
        for (Map.Entry<String, DragState> entry : DragState.all().entrySet()) {
            DragState drag = entry.getValue();
            if (drag.fractionX() >= 0.0 && drag.fractionY() >= 0.0) {
                writeComponent(components, entry.getKey(), drag.fractionX(), drag.fractionY());
            }
        }
        root.add("components", components);
        return root;
    }

    private static void applyModule(Module module, JsonObject object) {
        if (object.has("key")) {
            try {
                module.setKey(integerValue(object.get("key")));
            } catch (Exception e) {
                Flowing.LOGGER.warn("Skipping invalid config key for {}", module.getName(), e);
            }
        }
        JsonObject settings = objectValue(object.get("settings"));
        if (settings != null) {
            for (Setting<?> setting : module.getSettings()) {
                JsonElement value = settings.get(setting.getName());
                if (value != null) {
                    try {
                        applySetting(setting, value);
                    } catch (Exception e) {
                        Flowing.LOGGER.warn("Skipping invalid config setting {}.{}",
                                module.getName(), setting.getName(), e);
                    }
                }
            }
        }
        // onEnable must see the stored settings rather than their defaults.
        if (object.has("enabled")) {
            module.setEnabled(booleanValue(object.get("enabled")));
        }
    }

    @SuppressWarnings("unchecked")
    private static void applySetting(Setting<?> setting, JsonElement value) {
        Object current = setting.getValue();
        if (setting instanceof NumberSetting number && current instanceof Double) {
            number.setNumber(finiteNumber(value)); // keeps clamp/snap semantics
        } else if (current instanceof Boolean) {
            ((Setting<Boolean>) setting).setValue(booleanValue(value));
        } else if (current instanceof Integer) {
            ((Setting<Integer>) setting).setValue(integerValue(value));
        } else if (current instanceof String) {
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Expected a string");
            }
            String mode = value.getAsString();
            if (setting instanceof ModeSetting modeSetting && !modeSetting.getModes().contains(mode)) {
                throw new IllegalArgumentException("Unknown setting mode");
            }
            ((Setting<String>) setting).setValue(mode);
        }
    }

    private static JsonObject objectValue(JsonElement value) {
        return value instanceof JsonObject object ? object : null;
    }

    private static double finiteNumber(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected a number");
        }
        double number = value.getAsDouble();
        if (!Double.isFinite(number)) {
            throw new IllegalArgumentException("Expected a finite number");
        }
        return number;
    }

    private static int integerValue(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected an integer");
        }
        return value.getAsBigDecimal().intValueExact();
    }

    private static boolean booleanValue(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Expected a boolean");
        }
        return value.getAsBoolean();
    }

    private static void writeComponent(JsonObject components, String name, double fx, double fy) {
        JsonObject object = new JsonObject();
        object.addProperty("fx", fx);
        object.addProperty("fy", fy);
        components.add(name, object);
    }

    private static File configFile() {
        if (profileFile == null) {
            String appData = System.getenv("APPDATA");
            File directory = appData != null && !appData.isBlank()
                    ? new File(appData, "Flowing")
                    : new File(System.getProperty("user.home"), "AppData/Roaming/Flowing");
            String title = WindowTitle.get(Minecraft.getInstance().getWindow().getWindow());
            profileFile = new File(directory, ConfigProfileName.fromTitle(title) + ".json");
        }
        return profileFile;
    }

    private static File profileFileForLoad() {
        File stableFile = configFile();
        if (stableFile.isFile()) {
            return stableFile;
        }
        String stableName = stableFile.getName().substring(0, stableFile.getName().length() - 5);
        File[] candidates = stableFile.getParentFile().listFiles(file -> file.isFile()
                && file.getName().length() > 5
                && file.getName().endsWith(".json")
                && ConfigProfileName.fromTitle(file.getName().substring(0, file.getName().length() - 5))
                        .equals(stableName));
        File newest = null;
        if (candidates != null) {
            for (File candidate : candidates) {
                if (newest == null || candidate.lastModified() > newest.lastModified()
                        || (candidate.lastModified() == newest.lastModified()
                                && candidate.getName().compareTo(newest.getName()) < 0)) {
                    newest = candidate;
                }
            }
        }
        // Saving always targets stableFile; leave older per-lobby files untouched.
        if (newest != null) {
            Flowing.LOGGER.info("Loading legacy config {} into server profile {}",
                    newest.getName(), stableFile.getName());
            return newest;
        }
        return stableFile;
    }
}
