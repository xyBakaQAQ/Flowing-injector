package com.xybakaqaq.flowing.config;

import java.io.File;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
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
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.DragState;

/**
 * Persists client state to {@code <gameDir>/flowing/config.json}: module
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
    private static boolean initialized;
    private static volatile boolean dirty;
    private static long lastSave;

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
    public static void init() {
        load();
        initialized = true;
        Runtime.getRuntime().addShutdownHook(new Thread(ConfigManager::save, "flowing-config-save"));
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

    public static void load() {
        File file = configFile();
        if (!file.isFile()) {
            return;
        }
        loading = true;
        try (Reader reader = Files.newBufferedReader(file.toPath())) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();

            JsonObject modules = root.getAsJsonObject("modules");
            if (modules != null) {
                for (Module module : ModuleManager.getInstance().getModules()) {
                    JsonObject moduleObject = modules.getAsJsonObject(module.getName());
                    if (moduleObject != null) {
                        applyModule(module, moduleObject);
                    }
                }
            }

            JsonObject components = root.getAsJsonObject("components");
            if (components != null) {
                for (Map.Entry<String, JsonElement> entry : components.entrySet()) {
                    if (entry.getValue() instanceof JsonObject object
                            && object.has("fx") && object.has("fy")) {
                        pendingComponents.put(entry.getKey(),
                                new double[]{object.get("fx").getAsDouble(), object.get("fy").getAsDouble()});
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

    public static void save() {
        if (!initialized) {
            return;
        }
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

        try {
            File file = configFile();
            Files.createDirectories(file.getParentFile().toPath());
            try (Writer writer = Files.newBufferedWriter(file.toPath())) {
                GSON.toJson(root, writer);
            }
        } catch (Exception e) {
            Flowing.LOGGER.warn("Failed to save flowing config", e);
        }
    }

    private static void applyModule(Module module, JsonObject object) {
        if (object.has("enabled")) {
            module.setEnabled(object.get("enabled").getAsBoolean());
        }
        if (object.has("key")) {
            module.setKey(object.get("key").getAsInt());
        }
        JsonObject settings = object.getAsJsonObject("settings");
        if (settings == null) {
            return;
        }
        for (Setting<?> setting : module.getSettings()) {
            JsonElement value = settings.get(setting.getName());
            if (value != null && value.isJsonPrimitive()) {
                applySetting(setting, value);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void applySetting(Setting<?> setting, JsonElement value) {
        Object current = setting.getValue();
        if (setting instanceof NumberSetting number && current instanceof Double) {
            number.setNumber(value.getAsDouble()); // keeps clamp/snap semantics
        } else if (current instanceof Boolean) {
            ((Setting<Boolean>) setting).setValue(value.getAsBoolean());
        } else if (current instanceof Integer) {
            ((Setting<Integer>) setting).setValue(value.getAsInt());
        } else if (current instanceof String) {
            ((Setting<String>) setting).setValue(value.getAsString());
        }
    }

    private static void writeComponent(JsonObject components, String name, double fx, double fy) {
        JsonObject object = new JsonObject();
        object.addProperty("fx", fx);
        object.addProperty("fy", fy);
        components.add(name, object);
    }

    private static File configFile() {
        return new File(Minecraft.getInstance().gameDirectory, "flowing/config.json");
    }
}
