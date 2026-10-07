package com.xybakaqaq.flowing.config;

import java.io.File;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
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
import com.xybakaqaq.flowing.render.ui.Draggable;
import com.xybakaqaq.flowing.utils.system.ClientFiles;

/**
 * Persists client state to {@code %APPDATA%/Flowing/config.json}: module
 * enabled states, keybinds and setting values, plus the draggable HUD
 * components' positions (stored as screen anchors and GUI-pixel offsets).
 * Legacy fraction positions remain readable and are converted by each draggable
 * once its layout is available.
 *
 * <p>Writes are debounced: callers mark the config dirty via
 * {@link #requestSave()} and {@link #onTick()} flushes at most once a second;
 * a shutdown hook flushes the latest snapshot captured on the game thread.
 */
public final class ConfigManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile boolean loading;
    private static volatile boolean initialized;
    private static volatile boolean dirty;
    private static long lastSave;
    private static boolean savingAllowed = true;
    // Shutdown must not traverse mutable game state from its own thread.
    private static String lastSnapshot;
    private static Thread shutdownHook;

    // Loaded component positions waiting for their Draggable to register
    // (widget classes load lazily, possibly after the config is read).
    private static final Map<String, JsonObject> pendingComponents = new HashMap<>();

    private ConfigManager() {
    }

    public static boolean isLoading() {
        return loading;
    }

    /** Applies a stored position when its draggable component registers. */
    public static void onComponentRegistered(String name, Draggable drag) {
        JsonObject pending = pendingComponents.get(name);
        if (pending == null) {
            return;
        }
        try {
            validateComponentPosition(pending);
            if (isAnchoredPosition(pending)) {
                drag.setPosition(anchorValue(pending.get("anchorX")), anchorValue(pending.get("anchorY")),
                        finiteNumber(pending.get("x")), finiteNumber(pending.get("y")));
            } else {
                drag.setFraction(finiteNumber(pending.get("fx")), finiteNumber(pending.get("fy")));
            }
        } catch (Exception e) {
            Flowing.LOGGER.warn("Skipping invalid config position for {}", name, e);
        }
    }

    /** Loads state before patch installation; saving starts after a successful bootstrap. */
    public static synchronized void init() {
        if (initialized) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(ConfigManager::init);
            return;
        }
        boolean needsSave = !configFile().exists();
        load();
        initialized = true;
        if (savingAllowed) {
            captureSnapshot();
        }
        if (needsSave && savingAllowed) {
            dirty = true;
        }
    }

    /** Commits saving only after patches and event listeners are ready. */
    public static synchronized void startSaving() {
        if (!initialized || !savingAllowed || shutdownHook != null) return;
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(ConfigManager::startSaving);
            return;
        }
        shutdownHook = new Thread(ConfigManager::saveOnShutdown, "flowing-config-save");
        Runtime.getRuntime().addShutdownHook(shutdownHook);
        if (dirty) save();
    }

    /** Disarms saving when injection rolls back; never persists a partial initialization. */
    public static synchronized void close() {
        initialized = false;
        loading = false;
        dirty = false;
        lastSnapshot = null;
        lastSave = 0L;
        pendingComponents.clear();
        Thread hook = shutdownHook;
        shutdownHook = null;
        if (hook != null) {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException ignored) {
                // The JVM is already shutting down; the cleared state disarms the hook.
            }
        }
    }

    /** Marks the config dirty; the next {@link #onTick()} flush writes it. */
    public static synchronized void requestSave() {
        if (initialized && !loading && savingAllowed) {
            dirty = true;
            Minecraft mc = Minecraft.getInstance();
            if (mc.isSameThread()) {
                captureSnapshot();
            } else {
                mc.execute(ConfigManager::requestSave);
            }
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
        lastSave = now;
        save();
    }

    public static synchronized void load() {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(ConfigManager::load);
            return;
        }
        File unifiedFile = configFile();
        savingAllowed = true;
        loading = true;
        try {
            JsonObject root = unifiedFile.exists() ? readConfig(unifiedFile) : readLegacyConfig();
            if (root == null) return;
            pendingComponents.clear();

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
                    if (entry.getValue() instanceof JsonObject object) {
                        try {
                            validateComponentPosition(object);
                            pendingComponents.put(entry.getKey(), object.deepCopy());
                        } catch (Exception e) {
                            Flowing.LOGGER.warn("Skipping invalid config position for {}", entry.getKey(), e);
                        }
                    }
                }
                // Widgets that already registered before the load get their position now
                for (Map.Entry<String, Draggable> entry : Draggable.all().entrySet()) {
                    onComponentRegistered(entry.getKey(), entry.getValue());
                }
            }
        } catch (Exception e) {
            // Keep an existing unreadable file intact instead of replacing it with defaults.
            savingAllowed = false;
            Flowing.LOGGER.warn("Failed to load flowing config {}; saving is disabled to preserve the file",
                    unifiedFile, e);
        } finally {
            loading = false;
            if (initialized && savingAllowed) {
                captureSnapshot();
            }
        }
    }

    public static synchronized void save() {
        if (!initialized || !savingAllowed || shutdownHook == null) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(ConfigManager::save);
            return;
        }
        if (!captureSnapshot()) return;
        if (writeSnapshot(lastSnapshot)) {
            dirty = false;
            lastSave = System.currentTimeMillis();
        } else {
            dirty = true;
        }
    }

    private static boolean captureSnapshot() {
        try {
            lastSnapshot = GSON.toJson(snapshot());
            return true;
        } catch (Exception e) {
            dirty = true;
            Flowing.LOGGER.warn("Failed to capture flowing config", e);
            return false;
        }
    }

    private static synchronized void saveOnShutdown() {
        if (initialized && savingAllowed && dirty && lastSnapshot != null && writeSnapshot(lastSnapshot)) {
            dirty = false;
        }
    }

    private static boolean writeSnapshot(String snapshot) {
        Path temporaryFile = null;
        try {
            Path file = configFile().toPath();
            Files.createDirectories(file.getParent());
            temporaryFile = Files.createTempFile(file.getParent(), "config-", ".tmp");
            try (Writer writer = Files.newBufferedWriter(temporaryFile)) {
                writer.write(snapshot);
            }
            try {
                Files.move(temporaryFile, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Exception e) {
            Flowing.LOGGER.warn("Failed to save flowing config", e);
            return false;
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
        for (Map.Entry<String, JsonObject> entry : pendingComponents.entrySet()) {
            components.add(entry.getKey(), entry.getValue().deepCopy());
        }
        for (Map.Entry<String, Draggable> entry : Draggable.all().entrySet()) {
            writeComponent(components, entry.getKey(), entry.getValue());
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

    private static boolean isAnchoredPosition(JsonObject object) {
        return object.has("anchorX") || object.has("anchorY") || object.has("x") || object.has("y");
    }

    private static void validateComponentPosition(JsonObject object) {
        if (isAnchoredPosition(object)) {
            anchorValue(object.get("anchorX"));
            anchorValue(object.get("anchorY"));
            finiteNumber(object.get("x"));
            finiteNumber(object.get("y"));
        } else if (finiteNumber(object.get("fx")) < 0.0 || finiteNumber(object.get("fy")) < 0.0) {
            throw new IllegalArgumentException("Expected nonnegative position fractions");
        }
    }

    private static Draggable.Anchor anchorValue(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a screen anchor");
        }
        return Draggable.Anchor.valueOf(value.getAsString());
    }

    private static void writeComponent(JsonObject components, String name, Draggable drag) {
        JsonObject object = new JsonObject();
        if (drag.hasLegacyPosition()) {
            object.addProperty("fx", drag.fractionX());
            object.addProperty("fy", drag.fractionY());
        } else {
            object.addProperty("anchorX", drag.anchorX().name());
            object.addProperty("anchorY", drag.anchorY().name());
            object.addProperty("x", drag.offsetX());
            object.addProperty("y", drag.offsetY());
        }
        components.add(name, object);
    }

    private static File configFile() {
        return ClientFiles.config().toFile();
    }

    private static JsonObject readConfig(File source) throws Exception {
        try (Reader reader = Files.newBufferedReader(source.toPath())) {
            JsonObject root = objectValue(JsonParser.parseReader(reader));
            if (root == null || (!root.has("modules") && !root.has("components"))
                    || (root.has("modules") && objectValue(root.get("modules")) == null)
                    || (root.has("components") && objectValue(root.get("components")) == null)) {
                throw new IllegalArgumentException("Expected a config object with modules or components");
            }
            JsonObject modules = objectValue(root.get("modules"));
            if (modules != null) {
                for (Map.Entry<String, JsonElement> entry : modules.entrySet()) {
                    JsonObject module = objectValue(entry.getValue());
                    if (module == null) throw new IllegalArgumentException("Expected a module object");
                    if (module.has("settings") && objectValue(module.get("settings")) == null) {
                        throw new IllegalArgumentException("Expected a settings object");
                    }
                }
            }
            return root;
        }
    }

    private static JsonObject readLegacyConfig() {
        File[] candidates = configFile().getParentFile().listFiles(candidate -> candidate.isFile()
                && candidate.getName().endsWith(".json")
                && !candidate.getName().equalsIgnoreCase("config.json"));
        if (candidates == null) return null;
        Arrays.sort(candidates, Comparator.comparingLong(File::lastModified).reversed()
                .thenComparing(File::getName));
        for (File candidate : candidates) {
            try {
                JsonObject root = readConfig(candidate);
                Flowing.LOGGER.info("Migrating legacy config {} into config.json", candidate.getName());
                return root;
            } catch (Exception e) {
                Flowing.LOGGER.warn("Skipping unreadable legacy config {}", candidate.getName(), e);
            }
        }
        return null;
    }
}
