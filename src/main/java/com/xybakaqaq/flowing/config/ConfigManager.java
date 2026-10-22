package com.xybakaqaq.flowing.config;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.stream.Stream;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

import com.xybakaqaq.flowing.Flowing;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.modules.settings.StringSetting;
import com.xybakaqaq.flowing.render.ui.Draggable;
import com.xybakaqaq.flowing.utils.input.KeyUtil;
import com.xybakaqaq.flowing.utils.system.ClientFiles;

/**
 * Persists client state to {@code %APPDATA%/Flowing/config.json}: module
 * enabled states, keybinds and setting values, client appearance, plus the draggable HUD
 * components' positions (stored as screen anchors and GUI-pixel offsets).
 * Legacy fraction positions remain readable and are converted by each draggable
 * once its layout is available.
 *
 * <p>Writes are debounced: callers mark the config dirty via
 * {@link #requestSave()} and {@link #onTick()} coalesces snapshots once per tick.
 * A serial background writer flushes at most once a second; a shutdown hook
 * flushes the latest immutable snapshot captured on the game thread.
 * Named profiles in {@code configs/} are explicit snapshots; {@code default.txt}
 * selects the profile loaded at the next bootstrap before falling back to config.json.
 */
public final class ConfigManager {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static volatile boolean loading;
    private static volatile boolean initialized;
    private static volatile boolean dirty;
    private static long lastSave;
    private static volatile boolean savingAllowed = true;
    // Shutdown must not traverse mutable game state from its own thread.
    private static JsonObject lastSnapshot;
    private static boolean snapshotDirty;
    private static long stateRevision;
    private static long snapshotRevision;
    private static volatile long saveGeneration;
    private static boolean writeInFlight;
    private static ExecutorService saveExecutor;
    private static final Object WRITE_LOCK = new Object();
    private static volatile Thread shutdownHook;
    private static String defaultProfile;
    private static String loadedProfile;

    public record ProfileResult(boolean success, String message) {
    }

    // Loaded component positions waiting for their Draggable to register
    // (widget classes load lazily, possibly after the config is read).
    private static final Map<String, JsonObject> pendingComponents = new HashMap<>();

    private ConfigManager() {
    }

    public static boolean isLoading() {
        return loading;
    }

    /** Named snapshots are only written by the explicit profile actions. */
    public static synchronized List<String> listProfiles() {
        List<String> names = new ArrayList<>();
        try {
            Path directory = profileDirectory(false);
            if (!Files.exists(directory)) return List.of();
            try (Stream<Path> files = Files.list(directory)) {
                for (Path file : files.toList()) {
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                    String filename = file.getFileName().toString();
                    if (!filename.toLowerCase(Locale.ROOT).endsWith(".json")) continue;
                    String name = filename.substring(0, filename.length() - 5);
                    try {
                        if (canonicalName(name).equals(name)) names.add(name);
                    } catch (IllegalArgumentException ignored) {
                        // Files that cannot safely be selected are not profile entries.
                    }
                }
            }
            names.sort(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()));
            return List.copyOf(names);
        } catch (Exception failure) {
            Flowing.LOGGER.warn("Failed to list flowing profiles", failure);
            return List.of();
        }
    }

    public static synchronized String getDefaultProfile() {
        return defaultProfile;
    }

    public static synchronized String getLoadedProfile() {
        return loadedProfile;
    }

    public static synchronized ProfileResult createProfile(String name) {
        return storeProfile(name, false);
    }

    public static synchronized ProfileResult saveProfile(String name) {
        return storeProfile(name, true);
    }

    private static ProfileResult storeProfile(String name, boolean replace) {
        ProfileResult unavailable = profileActionUnavailable();
        if (unavailable != null) return unavailable;
        try {
            String canonical = canonicalName(name);
            Path file = profileFile(canonical, true);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                if (!replace) return new ProfileResult(false, "A profile named " + canonical + " already exists.");
                canonical = existingProfileName(file);
                // A corrupt snapshot must remain available for recovery.
                validateProfile(readConfig(file.toFile()));
            } else if (replace) {
                return new ProfileResult(false, "Profile " + canonical + " does not exist. Create it first.");
            }
            writeAtomic(file, GSON.toJson(snapshot()), replace);
            return new ProfileResult(true, (replace ? "Saved " : "Created ") + canonical + ".");
        } catch (Exception failure) {
            return profileFailure(replace ? "Could not save profile" : "Could not create profile", failure);
        }
    }

    public static synchronized ProfileResult loadProfile(String name) {
        ProfileResult unavailable = profileActionUnavailable();
        if (unavailable != null) return unavailable;
        JsonObject previous = null;
        boolean wasDirty = dirty;
        try {
            String canonical = canonicalName(name);
            Path file = profileFile(canonical, false);
            canonical = existingProfileName(file);
            JsonObject root = readConfig(file.toFile());
            validateProfile(root);
            previous = snapshot();
            loading = true;
            applyConfig(root, true);
            stateRevision++;
            snapshotDirty = true;
            if (!captureSnapshot()) throw new IllegalStateException("Could not capture the loaded state");
            if (savingAllowed) dirty = true;
            loadedProfile = canonical;
            return new ProfileResult(true, "Loaded " + canonical + ".");
        } catch (Exception | LinkageError failure) {
            if (previous != null) {
                try {
                    applyConfig(previous, true);
                    dirty = wasDirty;
                    captureSnapshot();
                } catch (Exception | LinkageError restoreFailure) {
                    failure.addSuppressed(restoreFailure);
                    // Preserve the previous game-thread snapshot if rollback is incomplete.
                    savingAllowed = false;
                    return profileFailure("Profile load failed and the previous state could not be fully restored", failure);
                }
            }
            return profileFailure("Could not load profile", failure);
        } finally {
            loading = false;
        }
    }

    public static synchronized ProfileResult setDefaultProfile(String name) {
        ProfileResult unavailable = profileActionUnavailable();
        if (unavailable != null) return unavailable;
        try {
            Path file = profileFile(canonicalName(name), false);
            String canonical = existingProfileName(file);
            validateProfile(readConfig(file.toFile()));
            writeAtomic(ClientFiles.defaultProfile(), canonical + "\n", true);
            defaultProfile = canonical;
            return new ProfileResult(true, "Startup profile set to " + canonical + ".");
        } catch (Exception failure) {
            return profileFailure("Could not set startup profile", failure);
        }
    }

    private static ProfileResult profileActionUnavailable() {
        if (!Minecraft.getInstance().isSameThread()) {
            return new ProfileResult(false, "Profile actions must run on the game thread.");
        }
        if (!initialized || loading) {
            return new ProfileResult(false, "Configuration is not ready.");
        }
        return null;
    }

    private static ProfileResult profileFailure(String action, Throwable failure) {
        Flowing.LOGGER.warn(action, failure);
        String detail = failure.getMessage();
        if (detail == null || detail.isBlank()) detail = failure.getClass().getSimpleName();
        return new ProfileResult(false, action + ": " + detail);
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
        Thread hook = new Thread(ConfigManager::saveOnShutdown, "flowing-config-save");
        Runtime.getRuntime().addShutdownHook(hook);
        shutdownHook = hook;
        if (dirty) save();
    }

    /** Disarms saving when injection rolls back; never persists a partial initialization. */
    public static void close() {
        Thread hook;
        ExecutorService writer;
        // Wait for a current atomic write before disarming; old queued work cannot
        // publish after a new bootstrap. The worker never holds this lock while
        // acquiring ConfigManager's monitor.
        synchronized (WRITE_LOCK) {
            synchronized (ConfigManager.class) {
                saveGeneration++;
                initialized = false;
                loading = false;
                dirty = false;
                snapshotDirty = false;
                lastSnapshot = null;
                lastSave = 0L;
                stateRevision = snapshotRevision = 0L;
                writeInFlight = false;
                defaultProfile = null;
                loadedProfile = null;
                pendingComponents.clear();
                hook = shutdownHook;
                shutdownHook = null;
                writer = saveExecutor;
                saveExecutor = null;
            }
        }
        if (writer != null) writer.shutdownNow();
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
            snapshotDirty = true;
            stateRevision++;
        }
    }

    /** Debounced flush, driven by the client tick. */
    public static synchronized void onTick() {
        if (!initialized || loading || !savingAllowed) return;
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(ConfigManager::onTick);
            return;
        }
        if (snapshotDirty && !captureSnapshot()) return;
        if (!dirty || writeInFlight) return;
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
        loadedProfile = null;
        defaultProfile = null;
        loading = true;
        try {
            if (loadDefaultProfile()) {
                // A usable startup profile does not authorize replacing a corrupt autosave.
                if (unifiedFile.exists()) {
                    try {
                        readConfig(unifiedFile);
                    } catch (Exception failure) {
                        savingAllowed = false;
                        Flowing.LOGGER.warn("Startup profile loaded, but config.json is unreadable; autosaving is disabled",
                                failure);
                    }
                }
                if (savingAllowed) dirty = true;
                return;
            }
            JsonObject root = unifiedFile.exists() ? readConfig(unifiedFile) : readLegacyConfig();
            if (root == null) return;
            applyConfig(root, false);
        } catch (Exception e) {
            // Keep an existing unreadable file intact instead of replacing it with defaults.
            savingAllowed = false;
            Flowing.LOGGER.warn("Failed to load flowing config {}; saving is disabled to preserve the file",
                    unifiedFile, e);
        } finally {
            loading = false;
            if (initialized && savingAllowed) {
                stateRevision++;
                snapshotDirty = true;
                dirty = true;
                captureSnapshot();
            }
        }
    }

    private static boolean loadDefaultProfile() throws Exception {
        Path selector = ClientFiles.defaultProfile();
        if (!Files.exists(selector, LinkOption.NOFOLLOW_LINKS)) return false;
        JsonObject previous = null;
        try {
            if (!Files.isRegularFile(selector, LinkOption.NOFOLLOW_LINKS)) {
                throw new IOException("The startup selector is not a regular file");
            }
            String name = canonicalName(Files.readString(selector, StandardCharsets.UTF_8));
            Path file = profileFile(name, false);
            name = existingProfileName(file);
            JsonObject root = readConfig(file.toFile());
            validateProfile(root);
            previous = snapshot();
            applyConfig(root, true);
            defaultProfile = name;
            loadedProfile = name;
            Flowing.LOGGER.info("Loaded startup profile {}", name);
            return true;
        } catch (Exception | LinkageError failure) {
            Flowing.LOGGER.warn("Could not load the startup profile; falling back to config.json", failure);
            if (previous != null) applyConfig(previous, true);
            return false;
        }
    }

    private static void applyConfig(JsonObject root, boolean strict) {
        pendingComponents.clear();
        JsonObject client = clientValues(root);
        for (Setting<?> setting : ClientSettings.getInstance().getSettings()) {
            JsonElement value = client.get(setting.getName());
            if (value == null) continue;
            try {
                applySetting(setting, value);
            } catch (RuntimeException failure) {
                if (strict) throw new IllegalArgumentException("Invalid client setting " + setting.getName(), failure);
                Flowing.LOGGER.warn("Skipping invalid client setting {}", setting.getName(), failure);
            }
        }
        JsonObject modules = objectValue(root.get("modules"));
        if (modules != null) {
            for (Module module : ModuleManager.getInstance().getModules()) {
                JsonObject moduleObject = moduleValues(modules, module);
                if (moduleObject == null) continue;
                try {
                    applyModule(module, moduleObject, strict);
                } catch (RuntimeException failure) {
                    if (strict) throw failure;
                    Flowing.LOGGER.warn("Failed to apply config for module {}", module.getName(), failure);
                }
            }
        }
        JsonObject components = objectValue(root.get("components"));
        if (components != null) {
            for (Map.Entry<String, JsonElement> entry : components.entrySet()) {
                if (!(entry.getValue() instanceof JsonObject object)) continue;
                try {
                    validateComponentPosition(object);
                    pendingComponents.put(entry.getKey(), object.deepCopy());
                } catch (RuntimeException failure) {
                    if (strict) throw failure;
                    Flowing.LOGGER.warn("Skipping invalid config position for {}", entry.getKey(), failure);
                }
            }
            // Previously registered widgets change immediately; lazy widgets read the pending map.
            for (Map.Entry<String, Draggable> entry : Draggable.all().entrySet()) {
                onComponentRegistered(entry.getKey(), entry.getValue());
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
        if ((snapshotDirty || lastSnapshot == null) && !captureSnapshot()) return;
        if (!dirty || writeInFlight) return;
        if (saveExecutor == null) {
            saveExecutor = Executors.newSingleThreadExecutor(task -> {
                Thread writer = new Thread(task, "flowing-config-writer");
                writer.setDaemon(true);
                return writer;
            });
        }
        JsonObject captured = lastSnapshot;
        long revision = snapshotRevision;
        long generation = saveGeneration;
        writeInFlight = true;
        lastSave = System.currentTimeMillis();
        try {
            // Only one task is queued or running; newer states remain dirty until
            // the next flush, rather than growing the executor queue.
            saveExecutor.execute(() -> {
                boolean saved = writeSnapshot(captured, generation);
                synchronized (ConfigManager.class) {
                    if (generation != saveGeneration) return;
                    writeInFlight = false;
                    if (saved && revision == stateRevision) dirty = false;
                }
            });
        } catch (RejectedExecutionException failure) {
            writeInFlight = false;
            dirty = true;
            Flowing.LOGGER.warn("Could not schedule flowing config save", failure);
        }
    }

    private static boolean captureSnapshot() {
        try {
            // snapshot() creates detached JSON values. Neither the game nor the
            // writer mutates this object after publishing it.
            lastSnapshot = snapshot();
            snapshotRevision = stateRevision;
            snapshotDirty = false;
            return true;
        } catch (Exception e) {
            dirty = true;
            Flowing.LOGGER.warn("Failed to capture flowing config", e);
            return false;
        }
    }

    private static void saveOnShutdown() {
        JsonObject captured;
        long revision;
        long generation;
        ExecutorService writer;
        synchronized (ConfigManager.class) {
            if (!initialized || !savingAllowed || !dirty || lastSnapshot == null) return;
            captured = lastSnapshot;
            revision = snapshotRevision;
            // Any old queued save must not replace this final snapshot afterwards.
            generation = ++saveGeneration;
            writer = saveExecutor;
            saveExecutor = null;
            writeInFlight = false;
        }
        if (writer != null) writer.shutdown();
        boolean saved = writeSnapshot(captured, generation);
        synchronized (ConfigManager.class) {
            if (saved && generation == saveGeneration && revision == stateRevision) dirty = false;
        }
    }

    private static boolean writeSnapshot(JsonObject snapshot, long generation) {
        synchronized (WRITE_LOCK) {
            if (generation != saveGeneration || !initialized || !savingAllowed || shutdownHook == null) return false;
            try {
                writeAtomic(configFile().toPath(), GSON.toJson(snapshot), true);
                return true;
            } catch (Exception e) {
                Flowing.LOGGER.warn("Failed to save flowing config", e);
                return false;
            }
        }
    }

    private static void writeAtomic(Path file, String contents, boolean replace) throws IOException {
        Path temporaryFile = null;
        try {
            Files.createDirectories(file.getParent());
            if (Files.isSymbolicLink(file)) throw new IOException("Refusing to overwrite a symbolic link");
            if (!replace && Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new FileAlreadyExistsException(file.getFileName().toString());
            }
            temporaryFile = Files.createTempFile(file.getParent(), "flowing-", ".tmp");
            try (Writer writer = Files.newBufferedWriter(temporaryFile, StandardCharsets.UTF_8)) {
                writer.write(contents);
            }
            if (!replace) {
                // Publish a complete file atomically only if its name is still unused.
                // ATOMIC_MOVE can replace an existing destination even without REPLACE_EXISTING.
                try {
                    Files.createLink(file, temporaryFile);
                } catch (UnsupportedOperationException failure) {
                    throw new IOException("The filesystem does not support atomic profile creation", failure);
                }
                return;
            }
            try {
                Files.move(temporaryFile, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException failure) {
                Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
            }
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
        root.add("client", settingValues(ClientSettings.getInstance().getSettings()));
        JsonObject modules = new JsonObject();
        for (Module module : ModuleManager.getInstance().getModules()) {
            JsonObject moduleObject = new JsonObject();
            moduleObject.addProperty("enabled", module.isPersistentlyEnabled());
            moduleObject.addProperty("key", module.getKey());
            moduleObject.addProperty("bindMode", module.getBindMode().name());
            moduleObject.add("settings", settingValues(module.getSettings()));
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

    private static JsonObject settingValues(List<Setting<?>> values) {
        JsonObject settings = new JsonObject();
        for (Setting<?> setting : values) {
            Object value = setting.getValue();
            if (value instanceof Boolean b) settings.addProperty(setting.getName(), b);
            else if (value instanceof Number n) settings.addProperty(setting.getName(), n);
            else if (value != null) settings.addProperty(setting.getName(), value.toString());
        }
        return settings;
    }

    /** Read pre-Settings profiles without discarding their HUD appearance preferences. */
    private static JsonObject clientValues(JsonObject root) {
        JsonObject saved = objectValue(root.get("client"));
        JsonObject client = saved == null ? new JsonObject() : saved.deepCopy();
        JsonObject modules = objectValue(root.get("modules"));
        JsonObject hud = modules == null ? null : objectValue(modules.get("HUD"));
        JsonObject legacy = hud == null ? null : objectValue(hud.get("settings"));
        if (legacy != null) {
            for (String name : List.of("Background", "BlurStrength")) {
                if (!client.has(name) && legacy.has(name)) client.add(name, legacy.get(name).deepCopy());
            }
        }
        return client;
    }

    private static void applyModule(Module module, JsonObject object, boolean strict) {
        module.onBindReleased();
        if (object.has("bindMode")) {
            try {
                module.setBindMode(bindModeValue(object.get("bindMode")));
            } catch (Exception e) {
                if (strict) throw new IllegalArgumentException("Invalid bind mode for " + module.getName(), e);
                Flowing.LOGGER.warn("Skipping invalid config bind mode for {}", module.getName(), e);
            }
        } else {
            // Profiles created before binding modes retain the module's original key behavior.
            module.setBindMode(module.getDefaultBindMode());
        }
        if (object.has("key")) {
            try {
                module.setKey(keyValue(object.get("key")));
            } catch (Exception e) {
                if (strict) throw new IllegalArgumentException("Invalid key for " + module.getName(), e);
                Flowing.LOGGER.warn("Skipping invalid config key for {}", module.getName(), e);
            }
        }
        JsonObject settings = objectValue(object.get("settings"));
        if (settings != null) {
            var appliedRanges = new HashSet<NumberSetting>();
            for (Setting<?> setting : module.getSettings()) {
                if (appliedRanges.contains(setting)) continue;
                JsonElement value = moduleSettingValue(module, settings, setting);
                if (value != null) {
                    try {
                        if (setting instanceof NumberSetting number && number.getMaximumSetting() != null
                                && settings.has(number.getMaximumSetting().getName())) {
                            NumberSetting maximum = number.getMaximumSetting();
                            number.setRange(finiteNumber(value), finiteNumber(settings.get(maximum.getName())));
                            appliedRanges.add(maximum);
                        } else {
                            applySetting(setting, value);
                        }
                    } catch (Exception e) {
                        if (strict) throw new IllegalArgumentException("Could not apply " + module.getName()
                                + "." + setting.getName() + ": " + e.getMessage(), e);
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

    private static JsonElement moduleSettingValue(Module module, JsonObject settings, Setting<?> setting) {
        JsonElement value = settings.get(setting.getName());
        JsonElement oldEspMode = module.getName().equals("ESP") ? settings.get("Mode") : null;
        if (oldEspMode != null && oldEspMode.isJsonPrimitive() && oldEspMode.getAsJsonPrimitive().isString()
                && oldEspMode.getAsString().equalsIgnoreCase("lb2d")) {
            if (setting.getName().equals("Mode")) return new JsonPrimitive("2D");
            if (setting.getName().equals("LBStyle") && value == null) return new JsonPrimitive(true);
        }
        // KillAura called its close-target range AimRange in older profiles.
        if (value == null && module.getName().equals("KillAura") && setting.getName().equals("Range")) {
            return settings.get("AimRange");
        }
        // Surroundings remains the normal layer-by-layer behavior. Only the old
        // Entrance/WallRange options enabled reaching through an obstruction.
        if (value == null && module.getName().equals("Fucker") && setting.getName().equals("ThroughWalls")
                && (settings.has("Surroundings") || settings.has("Entrance") || settings.has("WallRange"))) {
            JsonElement entrance = settings.get("Entrance");
            boolean enabled = entrance != null && entrance.isJsonPrimitive()
                    && entrance.getAsJsonPrimitive().isBoolean() && entrance.getAsBoolean();
            JsonElement walls = settings.get("WallRange");
            if (walls != null && walls.isJsonPrimitive() && walls.getAsJsonPrimitive().isNumber()) {
                double distance = walls.getAsDouble();
                enabled |= Double.isFinite(distance) && distance > 0;
            }
            return new JsonPrimitive(enabled);
        }
        return value;
    }

    private static JsonObject moduleValues(JsonObject modules, Module module) {
        JsonObject values = objectValue(modules.get(module.getName()));
        if (values == null && module.getName().equals("AntiFireballs")) {
            values = objectValue(modules.get("ProjectilePuncher"));
        }
        return values;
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
            ((Setting<String>) setting).setValue(stringValue(setting, value));
        }
    }

    private static String stringValue(Setting<?> setting, JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a string");
        }
        String text = value.getAsString();
        if (setting instanceof ModeSetting mode && !mode.getModes().contains(text)) {
            throw new IllegalArgumentException("Unknown setting mode");
        }
        if (setting instanceof StringSetting string && !string.isValid(text)) {
            throw new IllegalArgumentException("Expected at most " + string.getMaxLength()
                    + " characters without control or formatting codes");
        }
        return text;
    }

    private static JsonObject objectValue(JsonElement value) {
        return value instanceof JsonObject object ? object : null;
    }

    private static double finiteNumber(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected a number");
        }
        double number = value.getAsDouble();
        if (!Double.isFinite(number)) {
            throw new IllegalArgumentException("Expected a finite number");
        }
        return number;
    }

    private static int integerValue(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected an integer");
        }
        return value.getAsBigDecimal().intValueExact();
    }

    private static boolean booleanValue(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Expected a boolean");
        }
        return value.getAsBoolean();
    }

    private static int keyValue(JsonElement value) {
        int key = integerValue(value);
        if (key != GLFW.GLFW_KEY_UNKNOWN && !KeyUtil.isKnownKey(key)) {
            throw new IllegalArgumentException("Invalid key code");
        }
        return key;
    }

    private static Module.BindMode bindModeValue(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a bind mode string");
        }
        return Module.BindMode.valueOf(value.getAsString().toUpperCase(Locale.ROOT));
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

    /** Validate every known value before a named profile can alter live state or be replaced. */
    private static void validateProfile(JsonObject root) {
        JsonObject client = clientValues(root);
        for (Setting<?> setting : ClientSettings.getInstance().getSettings()) {
            JsonElement value = client.get(setting.getName());
            if (value == null) continue;
            try {
                validateSetting(setting, value);
            } catch (RuntimeException failure) {
                throw new IllegalArgumentException("Invalid client setting " + setting.getName()
                        + ": " + failure.getMessage(), failure);
            }
        }
        JsonObject modules = objectValue(root.get("modules"));
        if (modules != null) {
            for (Module module : ModuleManager.getInstance().getModules()) {
                JsonObject values = moduleValues(modules, module);
                if (values == null) continue;
                if (values.has("enabled")) booleanValue(values.get("enabled"));
                if (values.has("key")) keyValue(values.get("key"));
                if (values.has("bindMode")) bindModeValue(values.get("bindMode"));
                JsonObject settings = objectValue(values.get("settings"));
                if (settings == null) continue;
                for (Setting<?> setting : module.getSettings()) {
                    JsonElement value = moduleSettingValue(module, settings, setting);
                    if (value == null) continue;
                    try {
                        validateSetting(setting, value);
                    } catch (RuntimeException failure) {
                        throw new IllegalArgumentException("Invalid setting " + module.getName() + "."
                                + setting.getName() + ": " + failure.getMessage(), failure);
                    }
                }
            }
        }
        JsonObject components = objectValue(root.get("components"));
        if (components != null) {
            for (Map.Entry<String, JsonElement> entry : components.entrySet()) {
                if (!(entry.getValue() instanceof JsonObject position)) {
                    throw new IllegalArgumentException("Expected a position object for " + entry.getKey());
                }
                try {
                    validateComponentPosition(position);
                } catch (RuntimeException failure) {
                    throw new IllegalArgumentException("Invalid position for " + entry.getKey() + ": "
                            + failure.getMessage(), failure);
                }
            }
        }
    }

    private static void validateSetting(Setting<?> setting, JsonElement value) {
        Object current = setting.getValue();
        if (setting instanceof NumberSetting && current instanceof Double) {
            finiteNumber(value);
        } else if (current instanceof Boolean) {
            booleanValue(value);
        } else if (current instanceof Integer) {
            integerValue(value);
        } else if (current instanceof String) {
            stringValue(setting, value);
        }
    }

    private static String canonicalName(String name) {
        if (name == null) throw new IllegalArgumentException("Enter a profile name");
        String canonical = name.strip();
        while (canonical.toLowerCase(Locale.ROOT).endsWith(".json")) {
            canonical = canonical.substring(0, canonical.length() - 5);
        }
        if (canonical.isBlank() || canonical.equals(".") || canonical.equals("..")) {
            throw new IllegalArgumentException("Enter a profile name");
        }
        if (canonical.length() > 64) {
            throw new IllegalArgumentException("Profile names may contain at most 64 characters");
        }
        if (canonical.endsWith(".") || canonical.endsWith(" ")) {
            throw new IllegalArgumentException("Profile names cannot end with a dot or space");
        }
        for (int index = 0; index < canonical.length(); index++) {
            char character = canonical.charAt(index);
            if (Character.isISOControl(character) || "<>:\"/\\|?*".indexOf(character) >= 0) {
                throw new IllegalArgumentException("Profile names cannot contain control characters or <>:\"/\\|?*");
            }
        }
        String base = canonical.split("\\.", 2)[0].stripTrailing().toUpperCase(Locale.ROOT);
        if (base.matches("CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|COM[1-9¹²³]|LPT[1-9¹²³]")) {
            throw new IllegalArgumentException("This name is reserved by Windows");
        }
        return canonical;
    }

    private static Path profileDirectory(boolean create) throws IOException {
        Path directory = ClientFiles.profiles().toAbsolutePath().normalize();
        if (create) Files.createDirectories(directory);
        if (!Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) return directory;
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                || !directory.toRealPath().getParent().equals(ClientFiles.directory().toRealPath())) {
            throw new IOException("The configs directory must be inside the Flowing directory");
        }
        return directory;
    }

    private static Path profileFile(String name, boolean createDirectory) throws IOException {
        Path directory = profileDirectory(createDirectory);
        Path file = directory.resolve(name + ".json").normalize();
        if (!file.getParent().equals(directory) || Files.isSymbolicLink(file)) {
            throw new IOException("The profile must be a regular file inside the configs directory");
        }
        return file;
    }

    private static String existingProfileName(Path file) throws IOException {
        if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Profile " + file.getFileName() + " does not exist");
        }
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("The profile is not a regular file");
        }
        Path real = file.toRealPath();
        if (!real.getParent().equals(file.getParent().toRealPath())) {
            throw new IOException("The profile is outside the configs directory");
        }
        String filename = real.getFileName().toString();
        return canonicalName(filename.substring(0, filename.length() - 5));
    }

    private static File configFile() {
        return ClientFiles.config().toFile();
    }

    private static JsonObject readConfig(File source) throws Exception {
        try (Reader reader = Files.newBufferedReader(source.toPath())) {
            JsonObject root = objectValue(JsonParser.parseReader(reader));
            if (root == null || (!root.has("client") && !root.has("modules") && !root.has("components"))
                    || (root.has("client") && objectValue(root.get("client")) == null)
                    || (root.has("modules") && objectValue(root.get("modules")) == null)
                    || (root.has("components") && objectValue(root.get("components")) == null)) {
                throw new IllegalArgumentException("Expected a config object with client settings, modules or components");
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
