package com.xybakaqaq.flowing.patch.EaseCation;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.xybakaqaq.flowing.utils.system.FileLogger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.PlayerRenderState;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.resources.model.EquipmentAssetManager;
import net.minecraft.resources.ResourceLocation;

/** Optional EC renderer bridge. All borrowed models/textures remain owned by ViaBedrock. */
public final class Cosmetics {
    private static final String VBU = "org.oryxel.viabedrockutility.";
    private static final PlayerSkin STEVE = new PlayerSkin(ResourceLocation.withDefaultNamespace(
            "textures/entity/player/wide/steve.png"), null, null, null, PlayerSkin.Model.WIDE, true);
    private final Minecraft mc = Minecraft.getInstance();
    private final Map<String, Asset> packAssets = new LinkedHashMap<>();
    private final Map<UUID, SkinAsset> skinAssets = new HashMap<>();
    private final Map<UUID, PlayerSkin> vanillaSkins = new HashMap<>();
    private ClientLevel skinLevel;
    private final Map<String, Asset> assets = new LinkedHashMap<>();
    private final Set<String> reported = new HashSet<>();
    private Bindings bindings;
    private boolean bindingAttempted;
    private LocalPlayer owner;
    private ClientLevel level;
    private Object packs;
    private Object rendererGeneration;
    private long nextScan;
    private Asset selected;
    private EntityRenderer<?, ?> localRenderer;
    private String failedChoice;
    private Asset failedAsset;

    public List<String> choices(String search, String current) {
        refresh();
        String filter = search.strip().toLowerCase(Locale.ROOT);
        LinkedHashSet<String> choices = new LinkedHashSet<>();
        choices.add("Off");
        // Keep a saved selection visible while the server's resources are still loading.
        if (!"Off".equals(current)) choices.add(current);
        assets.entrySet().stream().sorted(Comparator.comparing(entry -> entry.getValue().label(), String.CASE_INSENSITIVE_ORDER))
                .filter(entry -> filter.isEmpty() || entry.getKey().toLowerCase(Locale.ROOT).contains(filter)
                        || entry.getValue().label().toLowerCase(Locale.ROOT).contains(filter))
                .forEach(entry -> choices.add(entry.getKey()));
        return List.copyOf(choices);
    }

    public String displayName(String key) {
        if ("Off".equals(key)) return key;
        Asset asset = assets.get(key);
        return asset == null ? "Waiting: " + key : asset.label();
    }

    public static boolean isValidChoice(String value) {
        if (value == null || value.length() > 512 || value.codePoints().anyMatch(Character::isISOControl)) return false;
        if ("Off".equals(value)) return true;
        if (value.startsWith("pack:")) return value.length() > 6 && value.indexOf('#', 5) > 5;
        if (value.startsWith("skin:")) {
            try {
                return UUID.fromString(value.substring(5)).toString().equals(value.substring(5));
            } catch (IllegalArgumentException ignored) {}
        }
        return false;
    }

    public void tick(String choice) {
        refresh();
        select(choice);
    }

    public Object renderer(EntityRenderDispatcher dispatcher, Object original, Object subject,
                           boolean hideOthers, String choice, boolean nicknameSkin) {
        if (mc.player == null || mc.level == null) return original;
        boolean self;
        PlayerSkin.Model skin;
        if (subject instanceof AbstractClientPlayer player) {
            self = player == mc.player;
            if ((self && "Off".equals(choice) && !nicknameSkin) || (!self && !hideOthers)) return original;
            skin = player.getSkin().model();
        } else if (subject instanceof PlayerRenderState state) {
            self = state.id == mc.player.getId();
            if ((self && "Off".equals(choice) && !nicknameSkin) || (!self && !hideOthers)) return original;
            if (!self) {
                var entity = mc.level.getEntity(state.id);
                state.skin = entity instanceof AbstractClientPlayer player ? skin(player.getUUID(), state.skin) : STEVE;
            }
            skin = state.skin == null ? PlayerSkin.Model.WIDE : state.skin.model();
        } else {
            return original;
        }
        if (self && !"Off".equals(choice)) {
            tick(choice);
            return localRenderer == null ? original : localRenderer;
        }
        // Both dispatcher stages must use the base model, even when EC installed another renderer class.
        EntityRenderer<?, ?> vanilla = dispatcher.getSkinMap().get(skin);
        if (vanilla == null) vanilla = dispatcher.getSkinMap().get(PlayerSkin.Model.WIDE);
        return vanilla == null ? original : vanilla;
    }

    /** Captured before EC substitutes costume textures in PlayerInfo.getSkin(). */
    public void rememberSkin(UUID uuid, PlayerSkin skin) {
        if (skinLevel != mc.level) {
            vanillaSkins.clear();
            skinLevel = mc.level;
        }
        if (mc.player != null && !uuid.equals(mc.player.getUUID())) {
            vanillaSkins.put(uuid, skin.textureUrl() == null ? STEVE : skin);
        }
    }

    public PlayerSkin skin(UUID uuid, PlayerSkin original) {
        if (mc.player == null || mc.level == null || uuid.equals(mc.player.getUUID())) return original;
        return skinLevel == mc.level ? vanillaSkins.getOrDefault(uuid, STEVE) : STEVE;
    }

    private void refresh() {
        if (owner != mc.player || level != mc.level) {
            clear();
            owner = mc.player;
            level = mc.level;
        }
        if (owner == null || level == null || !bind()) return;
        long now = System.nanoTime();
        if (now < nextScan) return;
        nextScan = now + 1_000_000_000L;
        if (mc.getConnection() != null)
            vanillaSkins.keySet().removeIf(uuid -> mc.getConnection().getPlayerInfo(uuid) == null);
        try {
            Object utility = bindings.instance.invoke(null);
            if (utility == null) return;
            Object handler = invoke(utility, "getPayloadHandler");
            Object nextPacks = invoke(utility, "getPackManager");
            Object generation = mc.getEntityRenderDispatcher().getSkinMap().get(PlayerSkin.Model.WIDE);
            if (packs != nextPacks || rendererGeneration != generation) {
                releaseRenderer();
                packAssets.clear();
                skinAssets.clear();
                packs = nextPacks;
                rendererGeneration = generation;
                if (packs != null) readPacks();
            }
            Map<?, ?> skins = asMap(invoke(handler, "getCachedPlayerSkins"));
            skinAssets.keySet().removeIf(uuid -> !skins.containsKey(uuid));
            for (var entry : skins.entrySet()) {
                if (!(entry.getKey() instanceof UUID uuid) || entry.getValue() == null) continue;
                SkinAsset cached = skinAssets.get(uuid);
                if (cached != null && cached.source() == entry.getValue()) continue;
                try {
                    skinAssets.put(uuid, new SkinAsset(entry.getValue(), readSkin(uuid, entry.getValue())));
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    skinAssets.put(uuid, new SkinAsset(entry.getValue(), null));
                    report("skin " + uuid, failure);
                }
            }
            assets.clear();
            assets.putAll(packAssets);
            skinAssets.forEach((uuid, asset) -> {
                if (asset.asset() != null) assets.put("skin:" + uuid, asset.asset());
            });
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            assets.clear();
            releaseRenderer();
            report("loaded resources", failure);
        }
    }

    private boolean bind() {
        if (bindingAttempted) return bindings != null;
        bindingAttempted = true;
        try {
            ClassLoader loader = Cosmetics.class.getClassLoader();
            Class<?> utility = Class.forName(VBU + "ViaBedrockUtility", false, loader);
            Class<?> geometry = Class.forName("org.cube.converter.model.impl.bedrock.BedrockGeometryModel", false, loader);
            Class<?> converter = Class.forName(VBU + "util.GeometryUtil", false, loader);
            Class<?> renderer = Class.forName(VBU + "renderer.CustomPlayerRenderer", false, loader);
            Method build = null;
            for (Method method : converter.getMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (Modifier.isStatic(method.getModifiers()) && parameters.length == 4
                        && parameters[0] == geometry && parameters[1] == boolean.class
                        && parameters[2] == boolean.class && parameters[3] == String.class) {
                    build = method;
                    break;
                }
            }
            if (build == null) throw new NoSuchMethodException("GeometryUtil player model builder");
            Method animate = null;
            for (Method method : renderer.getMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (method.getReturnType() == boolean.class && parameters.length == 2
                        && parameters[0].getName().equals("net.easecation.bedrockmotion.pack.PackManager")
                        && parameters[1] == Map.class) animate = method;
            }
            Method clear = null;
            for (String name : List.of("clearPlayerAnimationRuntime", "ve")) {
                try {
                    Method method = renderer.getMethod(name);
                    if (method.getReturnType() == void.class) { clear = method; break; }
                } catch (NoSuchMethodException ignored) {}
            }
            bindings = new Bindings(utility.getMethod("getInstance"), geometry.getMethod("fromJson", JsonObject.class),
                    build, renderer.getConstructor(EntityRendererProvider.Context.class, PlayerModel.class,
                    boolean.class, ResourceLocation.class), animate, clear);
        } catch (ReflectiveOperationException | LinkageError failure) {
            report("ViaBedrock cosmetics support", failure);
        }
        return bindings != null;
    }

    private void readPacks() throws ReflectiveOperationException {
        Map<?, ?> models = asMap(invoke(invoke(packs, "getModelDefinitions"), "getEntityModels"));
        Map<?, ?> entities = asMap(invoke(invoke(packs, "getEntityDefinitions"), "getEntities"));
        for (var entry : entities.entrySet()) {
            try {
                Object data = invoke(entry.getValue(), "entityData");
                Map<?, ?> geometries = asMap(invoke(data, "getGeometries"));
                Map<?, ?> textures = asMap(invoke(data, "getTextures"));
                Map<String, String> animations = stringMap(invoke(data, "getAnimations"));
                for (var model : geometries.entrySet()) {
                    Object geometry = models.get(model.getValue());
                    if (geometry == null || !humanoid(geometry)) continue;
                    String geometryId = String.valueOf(model.getValue());
                    // Expose named texture variants explicitly instead of guessing a render-controller choice.
                    for (var texture : textures.entrySet()) {
                        if (!(texture.getValue() instanceof String path)) continue;
                        ResourceLocation location = ResourceLocation.tryParse(path.toLowerCase(Locale.ROOT));
                        if (location == null) continue;
                        String key = "pack:" + entry.getKey() + "#" + model.getKey() + "/" + texture.getKey();
                        String label = entry.getKey() + " / " + model.getKey() + " / " + texture.getKey();
                        if (isValidChoice(key)) packAssets.put(key, new Asset(label, geometry, geometryId,
                                location, geometryId.toLowerCase(Locale.ROOT).contains("slim"), animations));
                    }
                }
            } catch (ReflectiveOperationException | RuntimeException failure) {
                report("pack entry " + entry.getKey(), failure);
            }
        }
    }

    private Asset readSkin(UUID uuid, Object cache) throws ReflectiveOperationException {
        JsonObject geometryJson = null;
        JsonObject patch = null;
        // Both supported EC builds expose these two strings; their getter names may be obfuscated.
        for (Method method : cache.getClass().getDeclaredMethods()) {
            if (!Modifier.isPublic(method.getModifiers()) || method.getParameterCount() != 0
                    || method.getReturnType() != String.class) continue;
            String text = (String) method.invoke(cache);
            if (text == null || !text.stripLeading().startsWith("{")) continue;
            JsonObject object = JsonParser.parseString(text).getAsJsonObject();
            if (object.has("geometry") && object.get("geometry").isJsonObject()) patch = object;
            else geometryJson = object;
        }
        if (geometryJson == null) return null;
        List<?> geometries = (List<?>) bindings.parse.invoke(null, geometryJson);
        if (geometries.isEmpty()) return null;
        String required = patch != null && patch.getAsJsonObject("geometry").has("default")
                ? patch.getAsJsonObject("geometry").get("default").getAsString() : "";
        Object geometry = geometries.getFirst();
        for (Object candidate : geometries) {
            if (required.equals(invoke(candidate, "getIdentifier"))) { geometry = candidate; break; }
        }
        if (!humanoid(geometry)) return null;
        ResourceLocation texture = (ResourceLocation) invoke(cache, "getTextureId");
        if (texture == null) return null;
        boolean slim = (Boolean) invoke(cache, "isSlim");
        String geometryId = String.valueOf(invoke(geometry, "getIdentifier"));
        var info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(uuid);
        String name = info == null ? uuid.toString() : info.getProfile().getName();
        Map<String, String> animations = patch != null && patch.has("animations")
                ? jsonStringMap(patch.getAsJsonObject("animations")) : Map.of();
        return new Asset("Skin: " + name + " / " + geometryId, geometry, geometryId, texture, slim, animations);
    }

    private static boolean humanoid(Object geometry) throws ReflectiveOperationException {
        Set<String> bones = new HashSet<>();
        for (Object bone : (List<?>) invoke(geometry, "getParents")) {
            bones.add(String.valueOf(invoke(bone, "getName")).toLowerCase(Locale.ROOT).replace("_", ""));
        }
        return bones.containsAll(List.of("head", "body", "leftarm", "rightarm", "leftleg", "rightleg"));
    }

    private void select(String key) {
        Asset asset = "Off".equals(key) ? null : assets.get(key);
        if (asset == null) {
            releaseRenderer();
            failedChoice = null;
            failedAsset = null;
            return;
        }
        if (asset == selected && localRenderer != null) return;
        releaseRenderer();
        if ((Objects.equals(failedChoice, key) && failedAsset == asset) || bindings == null) return;
        try {
            PlayerModel model = (PlayerModel) bindings.build.invoke(null, asset.geometry(), true, asset.slim(), asset.geometryId());
            EquipmentAssetManager equipment = (EquipmentAssetManager) mc.getEntityRenderDispatcher().getClass()
                    .getMethod("viaBedrockUtility$getEquipmentAssets").invoke(mc.getEntityRenderDispatcher());
            EntityRendererProvider.Context context = new EntityRendererProvider.Context(mc.getEntityRenderDispatcher(),
                    mc.getItemModelResolver(), mc.getMapRenderer(), mc.getBlockRenderer(), mc.getResourceManager(),
                    mc.getEntityModels(), equipment, mc.font);
            localRenderer = (EntityRenderer<?, ?>) bindings.renderer.newInstance(context, model, asset.slim(), asset.texture());
            if (packs != null && bindings.animate != null) bindings.animate.invoke(localRenderer, packs, asset.animations());
            selected = asset;
            failedChoice = null;
            failedAsset = null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            releaseRenderer();
            failedChoice = key;
            failedAsset = asset;
            report("selected costume " + key, failure);
        }
    }

    private void releaseRenderer() {
        if (localRenderer != null && bindings != null && bindings.clear != null) {
            try { bindings.clear.invoke(localRenderer); }
            catch (ReflectiveOperationException | RuntimeException failure) { report("costume cleanup", failure); }
        }
        selected = null;
        localRenderer = null;
    }

    public void clear() {
        releaseRenderer();
        owner = null;
        level = null;
        packs = null;
        rendererGeneration = null;
        nextScan = 0;
        failedChoice = null;
        failedAsset = null;
        assets.clear();
        packAssets.clear();
        skinAssets.clear();
        vanillaSkins.clear();
        skinLevel = null;
    }

    private void report(String context, Throwable failure) {
        while (failure instanceof InvocationTargetException invocation && invocation.getCause() != null) {
            failure = invocation.getCause();
        }
        String key = context + ": " + failure;
        if (reported.add(key)) FileLogger.INSTANCE.warn("EaseCation {} unavailable: {}", context, failure.toString());
    }

    private static Object invoke(Object object, String name) throws ReflectiveOperationException {
        return object == null ? null : object.getClass().getMethod(name).invoke(object);
    }

    private static Map<?, ?> asMap(Object object) {
        return object instanceof Map<?, ?> map ? map : Map.of();
    }

    private static Map<String, String> stringMap(Object object) {
        Map<String, String> result = new LinkedHashMap<>();
        asMap(object).forEach((key, value) -> {
            if (key instanceof String name && value instanceof String text) result.put(name, text);
        });
        return Map.copyOf(result);
    }

    private static Map<String, String> jsonStringMap(JsonObject object) {
        Map<String, String> result = new LinkedHashMap<>();
        object.entrySet().forEach(entry -> {
            if (entry.getValue().isJsonPrimitive() && entry.getValue().getAsJsonPrimitive().isString()) {
                result.put(entry.getKey(), entry.getValue().getAsString());
            }
        });
        return Map.copyOf(result);
    }

    private record Asset(String label, Object geometry, String geometryId, ResourceLocation texture,
                         boolean slim, Map<String, String> animations) {}
    private record SkinAsset(Object source, Asset asset) {}
    private record Bindings(Method instance, Method parse, Method build, Constructor<?> renderer,
                            Method animate, Method clear) {}
}
