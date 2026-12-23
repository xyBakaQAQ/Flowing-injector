package com.xybakaqaq.flowing.modules.impl.misc;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.io.IOException;

import com.mojang.blaze3d.platform.NativeImage;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.StringDecomposer;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.StringSetting;
import com.xybakaqaq.flowing.utils.system.FileLogger;

/** Replaces only the local player's displayed name; the game profile stays untouched. */
public final class Nickname extends Module {
    private final NameReplacer names = new NameReplacer(this);
    private final SkinResolver skins = new SkinResolver(this);
    private final StringSetting nickname = addSetting(new StringSetting("Nickname", "Flowing", 32) {
        @Override
        public void setValue(String value) {
            String previous = getValue();
            super.setValue(value);
            if (!Objects.equals(previous, getValue())) {
                refreshIdentity();
            }
        }
    });
    private final BooleanSetting replaceSkin = addSetting(new BooleanSetting("ReplaceSkin", false) {
        @Override
        public void setValue(Boolean value) {
            Boolean previous = getValue();
            super.setValue(value);
            if (!Objects.equals(previous, getValue())) skins.settingsChanged();
        }
    });
    private String lastIdentity;

    public Nickname() {
        super("Nickname", "Replace your displayed username with a local nickname", Category.MISC);
    }

    String nickname() {
        String value = nickname.getValue().strip();
        return value.isEmpty() ? "Flowing" : value;
    }

    boolean replacesSkin() {
        return replaceSkin.isEnabled();
    }

    /** Installs all display callbacks owned by this module. */
    public void installHooks() {
        names.install();
    }

    public PlayerSkin skin(UUID playerId, PlayerSkin original) {
        return skins.displaySkin(playerId, original);
    }

    public boolean hasSkinOverride() {
        SkinResolver.SkinOverride skin = skins.override;
        return skin != null && skins.matchesCurrent(mc, skin.id, skin.player);
    }

    /** Drops cached results and invalidates pending skin lookups during client rollback. */
    public void clearRuntime() {
        lastIdentity = null;
        names.clear();
        skins.clear();
    }

    public static String displayName(String original) {
        Nickname module = ModuleManager.getInstance().getModule(Nickname.class);
        return module == null ? original : module.names.replace(original);
    }

    /** Editable controls keep their original text and cursor metrics. */
    public static void renderOriginalText(Runnable action) {
        NameReplacer.renderOriginalText(action);
    }

    public static <T> T withOriginalText(Supplier<T> action) {
        return NameReplacer.withOriginalText(action);
    }

    /** Preserves original text through deferred GUI rendering. */
    public static FormattedCharSequence originalSequence(FormattedCharSequence original) {
        return NameReplacer.originalSequence(original);
    }

    @Override
    protected void onEnable() {
        refreshIdentity();
    }

    @Override
    protected void onDisable() {
        refreshIdentity();
    }

    private void refreshIdentity() {
        lastIdentity = null;
        names.clear();
        names.refreshChat();
        skins.settingsChanged();
    }

    @Override
    public void onTick() {
        skins.tick();
        String playerName = mc.player == null ? "" : mc.player.getName().getString();
        String identity = mc.getUser().getName() + '\0' + playerName + '\0' + nickname();
        if (!Objects.equals(lastIdentity, identity)) {
            lastIdentity = identity;
            names.refreshChat();
        }
    }

    /** Display-only name protection, shared by text rendering, measurement and wrapping. */
    private static final class NameReplacer {
        private static final int CACHE_SIZE = 256;
        private static final ThreadLocal<Boolean> originalText = new ThreadLocal<>();
        private final Nickname module;
        private volatile Identity lastIdentity;

        NameReplacer(Nickname module) {
            this.module = Objects.requireNonNull(module);
        }

        /** Editable controls need their original text and metrics to keep cursor positions aligned. */
        static void renderOriginalText(Runnable action) {
            withOriginalText(() -> {
                action.run();
                return null;
            });
        }

        static <T> T withOriginalText(Supplier<T> action) {
            Boolean previous = originalText.get();
            originalText.set(true);
            try {
                return action.get();
            } finally {
                if (previous == null) originalText.remove();
                else originalText.set(previous);
            }
        }

        void install() {
            bind("string", value -> replace((String) value));
            bind("sequence", value -> wrap((FormattedCharSequence) value));
            bind("text", value -> replace((FormattedText) value));
        }

        private void bind(String kind, Function<Object, Object> transform) {
            System.getProperties().put("flowing.callback.nickname." + kind, (Function<Object, Object>) value -> {
                Object[] arguments = (Object[]) value;
                return transform.apply(arguments[1]);
            });
        }

        /** Rebuild cached chat lines from their original components after the display identity changes. */
        void refreshChat() {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                Boolean previous = originalText.get();
                originalText.remove();
                try {
                    mc.gui.getChat().rescaleChat();
                } finally {
                    if (previous != null) originalText.set(previous);
                }
            });
        }

        void clear() {
            lastIdentity = null;
        }

        String replace(String original) {
            Identity identity = activeIdentity();
            if (original == null || original.isEmpty() || identity == null) return original;
            synchronized (identity.cache) {
                String cached = identity.cache.get(original);
                if (cached != null) return cached;
            }
            String result = replaceString(original, identity);
            synchronized (identity.cache) {
                if (identity.cache.size() >= CACHE_SIZE) identity.cache.remove(identity.cache.keySet().iterator().next());
                identity.cache.put(original, result);
            }
            return result;
        }

        /** Matches the flattened text so usernames split across style parts are still hidden. */
        FormattedCharSequence wrap(FormattedCharSequence original) {
            return wrap(original, activeIdentity());
        }

        private static FormattedCharSequence wrap(FormattedCharSequence original, Identity identity) {
            if (original instanceof OriginalSequence) return original;
            if (original instanceof ProtectedSequence protectedSequence) {
                if (protectedSequence.identity == identity) return original;
                original = protectedSequence.original;
            }
            if (original == null || identity == null) return original;
            StringBuilder plain = new StringBuilder();
            original.accept((index, style, codePoint) -> {
                plain.appendCodePoint(codePoint);
                return true;
            });
            List<Match> matches = findMatches(plain.toString(), identity);
            return matches.isEmpty() ? original : new ProtectedSequence(original, matches, identity);
        }

        /** Editable text can carry its bypass through deferred GUI text preparation. */
        static FormattedCharSequence originalSequence(FormattedCharSequence original) {
            if (original == null || original instanceof OriginalSequence) return original;
            if (original instanceof ProtectedSequence protectedSequence) original = protectedSequence.original;
            return new OriginalSequence(original);
        }

        FormattedText replace(FormattedText original) {
            Identity identity = activeIdentity();
            if (original instanceof ProtectedText protectedText) {
                if (protectedText.identity == identity) return original;
                original = protectedText.original;
            }
            if (original == null || identity == null) return original;
            String plain = StringDecomposer.getPlainText(original);
            List<Match> matches = findMatches(plain, identity);
            return matches.isEmpty() ? original : new ProtectedText(original, matches, identity);
        }

        private Identity activeIdentity() {
            if (Boolean.TRUE.equals(originalText.get())) return null;
            if (!module.isEnabled()) return null;
            Minecraft mc = Minecraft.getInstance();
            String account = mc.getUser().getName();
            String player = mc.player == null ? account : mc.player.getName().getString();
            if (player == null || player.isEmpty()) player = account;
            String nickname = module.nickname();
            Identity identity = lastIdentity;
            if (identity == null || !identity.player.equals(player) || !identity.account.equals(account)
                    || !identity.nickname.equals(nickname)) {
                identity = new Identity(player, account, nickname);
                lastIdentity = identity;
            }
            return identity;
        }

        private static String replaceString(String original, Identity identity) {
            if (original.indexOf('\u00A7') < 0) {
                List<Match> matches = findMatches(original, identity);
                if (matches.isEmpty()) return original;
                StringBuilder result = new StringBuilder(original.length());
                int copied = 0;
                for (Match match : matches) {
                    result.append(original, copied, match.start).append(identity.nickname);
                    copied = match.end;
                }
                return result.append(original, copied, original.length()).toString();
            }
            // Keep legacy formatting around the replacement and restore any style changes inside it.
            StringBuilder plain = new StringBuilder(original.length());
            int[] sourcePositions = new int[original.length()];
            for (int i = 0; i < original.length(); i++) {
                if (original.charAt(i) == '\u00A7') {
                    i++;
                } else {
                    sourcePositions[plain.length()] = i;
                    plain.append(original.charAt(i));
                }
            }
            List<Match> matches = findMatches(plain.toString(), identity);
            if (matches.isEmpty()) return original;
            StringBuilder result = new StringBuilder(original.length());
            int copied = 0;
            for (Match match : matches) {
                int start = sourcePositions[match.start];
                int end = sourcePositions[match.end - 1] + 1;
                result.append(original, copied, start).append(identity.nickname);
                for (int i = start; i < end; i++) {
                    if (original.charAt(i) == '\u00A7' && i + 1 < end) {
                        result.append(original.charAt(i)).append(original.charAt(++i));
                    }
                }
                copied = end;
            }
            return result.append(original, copied, original.length()).toString();
        }

        private static List<Match> findMatches(String text, Identity identity) {
            List<Match> matches = null;
            for (int offset = 0; offset < text.length();) {
                int length = 0;
                if (!identity.player.isEmpty() && text.startsWith(identity.player, offset)) length = identity.player.length();
                if (!identity.account.isEmpty() && identity.account.length() > length
                        && text.startsWith(identity.account, offset)) length = identity.account.length();
                // A nickname may contain the actual username. Shield its full span so repeated
                // render/measure/layout passes never expand the replacement a second time.
                // A longer real name must win when the nickname is only its prefix.
                if (text.startsWith(identity.nickname, offset) && identity.nickname.length() >= length) {
                    offset += identity.nickname.length();
                    continue;
                }
                if (length == 0) {
                    offset++;
                } else {
                    if (matches == null) matches = new ArrayList<>();
                    matches.add(new Match(offset, offset + length));
                    offset += length;
                }
            }
            return matches == null ? List.of() : List.copyOf(matches);
        }

        private static final class Identity {
            private final String player;
            private final String account;
            private final String nickname;
            private final Map<String, String> cache = new LinkedHashMap<>();

            private Identity(String player, String account, String nickname) {
                this.player = player;
                this.account = account;
                this.nickname = nickname;
            }
        }

        private record Match(int start, int end) {}

        private record OriginalSequence(FormattedCharSequence original) implements FormattedCharSequence {
            @Override
            public boolean accept(FormattedCharSink sink) {
                return original.accept(sink);
            }
        }

        private record ProtectedSequence(FormattedCharSequence original, List<Match> matches, Identity identity)
                implements FormattedCharSequence {
            @Override
            public boolean accept(FormattedCharSink output) {
                // Each acceptance owns its cursor, allowing cached sequences to be reused safely.
                return original.accept(new FormattedCharSink() {
                    private int sourceIndex;
                    private int outputIndex;
                    private int matchIndex;
                    private int skippedUntil;

                    @Override
                    public boolean accept(int ignoredIndex, Style style, int codePoint) {
                        int count = Character.charCount(codePoint);
                        if (sourceIndex < skippedUntil) {
                            sourceIndex += count;
                            return true;
                        }
                        Match match = matchIndex < matches.size() ? matches.get(matchIndex) : null;
                        if (match != null && sourceIndex == match.start) {
                            skippedUntil = match.end;
                            matchIndex++;
                            for (int offset = 0; offset < identity.nickname.length();) {
                                int replacement = identity.nickname.codePointAt(offset);
                                if (!output.accept(outputIndex, style, replacement)) return false;
                                int replacementCount = Character.charCount(replacement);
                                offset += replacementCount;
                                outputIndex += replacementCount;
                            }
                            sourceIndex += count;
                            return true;
                        }
                        if (!output.accept(outputIndex, style, codePoint)) return false;
                        sourceIndex += count;
                        outputIndex += count;
                        return true;
                    }
                });
            }
        }

        private record ProtectedText(FormattedText original, List<Match> matches, Identity identity) implements FormattedText {
            @Override
            public <T> Optional<T> visit(ContentConsumer<T> acceptor) {
                StringBuilder text = new StringBuilder();
                sequence(Style.EMPTY).accept((index, style, codePoint) -> {
                    text.appendCodePoint(codePoint);
                    return true;
                });
                return acceptor.accept(text.toString());
            }

            @Override
            public <T> Optional<T> visit(StyledContentConsumer<T> acceptor, Style baseStyle) {
                SegmentCollector collector = new SegmentCollector();
                sequence(baseStyle).accept(collector);
                collector.flush();
                for (Segment segment : collector.segments) {
                    Optional<T> result = acceptor.accept(segment.style, segment.text);
                    if (result.isPresent()) return result;
                }
                return Optional.empty();
            }

            private FormattedCharSequence sequence(Style baseStyle) {
                FormattedCharSequence source = sink -> StringDecomposer.iterateFormatted(original, baseStyle, sink);
                return new ProtectedSequence(source, matches, identity);
            }
        }

        private record Segment(Style style, String text) {}

        private static final class SegmentCollector implements FormattedCharSink {
            private final List<Segment> segments = new ArrayList<>();
            private final StringBuilder text = new StringBuilder();
            private Style style;

            @Override
            public boolean accept(int index, Style nextStyle, int codePoint) {
                if (!Objects.equals(style, nextStyle)) {
                    flush();
                    style = nextStyle;
                }
                text.appendCodePoint(codePoint);
                return true;
            }

            private void flush() {
                if (!text.isEmpty()) {
                    segments.add(new Segment(style, text.toString()));
                    text.setLength(0);
                }
            }
        }
    }

    /** Loads the nickname account's skin asynchronously and changes only the local display. */
    private static final class SkinResolver {
        private static final HttpClient HTTP = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NORMAL)
                .version(HttpClient.Version.HTTP_1_1).build();
        private static final PlayerSkin STEVE = new PlayerSkin(ResourceLocation.withDefaultNamespace(
                "textures/entity/player/wide/steve.png"), null, null, null, PlayerSkin.Model.WIDE, true);
        private static final long DEBOUNCE_NANOS = 750_000_000L;
        private static final int CACHE_SIZE = 32;
        private static final int MAX_ATTEMPTS = 3;
        private final Nickname module;
        // These request fields are updated on the game thread; render readers use the immutable snapshot.
        private final Map<String, CompletableFuture<PlayerSkin>> requests = new LinkedHashMap<>();
        private final AtomicLong generation = new AtomicLong();
        private String candidateId = "";
        private LocalPlayer candidatePlayer;
        private long changedAt;
        private long retryAt;
        private int attempts;
        private boolean requested;
        private volatile SkinOverride override;

        SkinResolver(Nickname module) {
            this.module = Objects.requireNonNull(module);
        }

        /** Settings invalidate the visible result immediately, then allow the edited ID to settle. */
        void settingsChanged() {
            override = null;
            long token = generation.incrementAndGet();
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                if (generation.get() == token) updateCandidate(mc, true);
            });
        }

        void tick() {
            Minecraft mc = Minecraft.getInstance();
            updateCandidate(mc, false);
            long now = System.nanoTime();
            if (candidateId.isEmpty() || requested || now - changedAt < DEBOUNCE_NANOS || now < retryAt) return;
            requested = true;
            int attempt = ++attempts;
            String id = candidateId;
            LocalPlayer player = candidatePlayer;
            long token = generation.get();
            CompletableFuture<PlayerSkin> activeRequest = requests.get(id);
            if (activeRequest == null) activeRequest = request(mc, id);
            CompletableFuture<PlayerSkin> request = activeRequest;
            activeRequest.whenComplete((skin, failure) -> mc.execute(() -> {
                if (failure != null) requests.remove(id, request);
                if (generation.get() != token || !matchesCurrent(mc, id, player)) return;
                override = failure == null && skin != null ? new SkinOverride(id, player, skin) : null;
                if (failure != null) {
                    Throwable reason = failure;
                    while (reason instanceof CompletionException && reason.getCause() != null) reason = reason.getCause();
                    FileLogger.INSTANCE.warn("Nickname skin lookup failed for {} (attempt {}/{}): {}",
                            id, attempt, MAX_ATTEMPTS, reason.toString());
                    if (attempt < MAX_ATTEMPTS) {
                        retryAt = System.nanoTime() + attempt * 10_000_000_000L;
                        requested = false;
                    }
                }
            }));
        }

        /** Called on bootstrap rollback before callbacks and patched method bodies are restored. */
        void clear() {
            override = null;
            generation.incrementAndGet();
            candidateId = "";
            candidatePlayer = null;
            requested = false;
            retryAt = 0;
            attempts = 0;
            var oldRequests = List.copyOf(requests.entrySet());
            requests.clear();
            oldRequests.forEach(entry -> release(entry.getValue()));
        }

        private void updateCandidate(Minecraft mc, boolean settingsChanged) {
            String id = currentId(mc);
            LocalPlayer player = id.isEmpty() ? null : mc.player;
            if (!settingsChanged && candidateId.equals(id) && candidatePlayer == player) return;
            generation.incrementAndGet();
            candidateId = id;
            candidatePlayer = player;
            changedAt = System.nanoTime();
            retryAt = 0;
            attempts = 0;
            requested = false;
            override = null;
        }

        private String currentId(Minecraft mc) {
            if (!module.isEnabled() || !module.replacesSkin() || mc.player == null || mc.level == null) return "";
            String id = module.nickname();
            if (id.isEmpty() || id.length() > 16) return "";
            for (int i = 0; i < id.length(); i++) {
                char character = id.charAt(i);
                if (!(character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
                        || character >= '0' && character <= '9' || character == '_')) return "";
            }
            return id.toLowerCase(Locale.ROOT);
        }

        private boolean matchesCurrent(Minecraft mc, String id, LocalPlayer player) {
            return !id.isEmpty() && id.equals(currentId(mc)) && player != null && mc.player == player;
        }

        private CompletableFuture<PlayerSkin> request(Minecraft mc, String id) {
            if (requests.size() >= CACHE_SIZE) {
                String first = requests.keySet().iterator().next();
                release(requests.remove(first));
            }
            CompletableFuture<PlayerSkin> result = new CompletableFuture<>();
            requests.put(id, result);
            load(id, false).exceptionallyCompose(failure -> load(id, true))
                    .whenComplete((download, failure) -> mc.execute(() -> {
                        // Evicted requests and rolled-back clients must never register a late texture.
                        if (requests.get(id) != result) { result.cancel(false); return; }
                        if (failure != null) { result.completeExceptionally(failure); return; }
                        try {
                            PlayerSkin skin = register(mc, id, download);
                            result.complete(skin);
                            FileLogger.INSTANCE.info("Nickname skin loaded for {} via {}", id, download.source);
                        } catch (IOException | RuntimeException failureToRegister) {
                            result.completeExceptionally(failureToRegister);
                        }
                    }));
            return result;
        }

        private static CompletableFuture<DownloadedSkin> load(String id, boolean backup) {
            String lookup = backup ? "https://api.minetools.eu/uuid/" :
                    "https://api.minecraftservices.com/minecraft/profile/lookup/name/";
            return json(lookup + id).thenCompose(account -> {
                String uuid = uuid(account.get("id").getAsString());
                if (!id.equalsIgnoreCase(account.get("name").getAsString()))
                    throw new IllegalArgumentException("Skin account name mismatch");
                String profileUrl = backup ? "https://api.minetools.eu/profile/" + uuid
                        : "https://sessionserver.mojang.com/session/minecraft/profile/" + uuid + "?unsigned=false";
                return json(profileUrl).thenApply(profile -> texture(backup ? profile.getAsJsonObject("raw") : profile, uuid));
            }).thenCompose(texture -> {
                String source = backup ? "MineTools" : "Mojang";
                if (texture.url == null)
                    return CompletableFuture.completedFuture(new DownloadedSkin(null, texture.model, null, source));
                return bytes(texture.url).thenApply(png -> new DownloadedSkin(texture.url, texture.model, png, source));
            });
        }

        private static String uuid(String value) {
            String id = value.replace("-", "");
            if (!id.matches("[0-9a-fA-F]{32}")) throw new IllegalArgumentException("Invalid skin account UUID");
            return id;
        }

        private static CompletableFuture<JsonObject> json(String url) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/json").header("User-Agent", "Flowing/1.21.8").GET().build();
            return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
                if (response.statusCode() != 200) throw new IllegalStateException(
                        "Skin lookup HTTP " + response.statusCode() + " from " + request.uri().getHost());
                if (response.body().length() > 1_048_576) throw new IllegalArgumentException("Skin profile response too large");
                return JsonParser.parseString(response.body()).getAsJsonObject();
            });
        }

        private static CompletableFuture<byte[]> bytes(String url) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(12))
                    .header("User-Agent", "Flowing/1.21.8").GET().build();
            return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).thenApply(response -> {
                if (response.statusCode() != 200) throw new IllegalStateException("Skin texture HTTP " + response.statusCode());
                byte[] png = response.body();
                if (png.length < 24 || png.length > 1_048_576) throw new IllegalArgumentException("Invalid skin image size");
                return png;
            });
        }

        private static Texture texture(JsonObject response, String expectedId) {
            if (response == null || !expectedId.equalsIgnoreCase(uuid(response.get("id").getAsString())))
                throw new IllegalArgumentException("Skin profile UUID mismatch");
            for (var entry : response.getAsJsonArray("properties")) {
                JsonObject property = entry.getAsJsonObject();
                if (!"textures".equals(property.get("name").getAsString())) continue;
                JsonObject payload = JsonParser.parseString(new String(Base64.getDecoder().decode(
                        property.get("value").getAsString()), StandardCharsets.UTF_8)).getAsJsonObject();
                if (payload.has("profileId") && !expectedId.equalsIgnoreCase(uuid(payload.get("profileId").getAsString())))
                    throw new IllegalArgumentException("Skin texture UUID mismatch");
                JsonObject textures = payload.getAsJsonObject("textures");
                if (textures == null || !textures.has("SKIN")) return new Texture(null, PlayerSkin.Model.WIDE);
                JsonObject skin = textures.getAsJsonObject("SKIN");
                URI uri = URI.create(skin.get("url").getAsString());
                if (!"textures.minecraft.net".equalsIgnoreCase(uri.getHost())
                        || !uri.getPath().matches("/texture/[0-9a-fA-F]{32,64}"))
                    throw new IllegalArgumentException("Unexpected skin texture URL");
                JsonObject metadata = skin.getAsJsonObject("metadata");
                PlayerSkin.Model model = metadata != null && metadata.has("model")
                        && "slim".equals(metadata.get("model").getAsString()) ? PlayerSkin.Model.SLIM : PlayerSkin.Model.WIDE;
                return new Texture("https://textures.minecraft.net" + uri.getPath(), model);
            }
            throw new IllegalArgumentException("Skin profile has no textures property");
        }

        private static PlayerSkin register(Minecraft mc, String id, DownloadedSkin download) throws IOException {
            if (download.png == null) return STEVE;
            // This local-only path avoids EC/authlib skin substitution and unrelated cape download failures.
            NativeImage image = normalize(NativeImage.read(download.png));
            ResourceLocation location = ResourceLocation.fromNamespaceAndPath("flowing", "nickname/" + id);
            DynamicTexture texture = null;
            try {
                texture = new DynamicTexture(() -> "Nickname " + id, image);
                mc.getTextureManager().register(location, texture);
            } catch (RuntimeException failure) {
                if (texture == null) image.close(); else texture.close();
                throw failure;
            }
            return new PlayerSkin(location, download.url, null, null, download.model, false);
        }

        /** The same 64x32 conversion and opaque base layers used by vanilla's skin downloader. */
        private static NativeImage normalize(NativeImage image) {
            int height = image.getHeight();
            if (image.getWidth() != 64 || height != 32 && height != 64) {
                image.close();
                throw new IllegalArgumentException("Expected a 64x32 or 64x64 Java skin");
            }
            if (height == 32) {
                NativeImage converted = new NativeImage(64, 64, true);
                converted.copyFrom(image);
                image.close();
                image = converted;
                image.fillRect(0, 32, 64, 32, 0);
                int[][] copies = {{4,16,16,32,4,4}, {8,16,16,32,4,4}, {0,20,24,32,4,12},
                        {4,20,16,32,4,12}, {8,20,8,32,4,12}, {12,20,16,32,4,12},
                        {44,16,-8,32,4,4}, {48,16,-8,32,4,4}, {40,20,0,32,4,12},
                        {44,20,-8,32,4,12}, {48,20,-16,32,4,12}, {52,20,-8,32,4,12}};
                for (int[] copy : copies)
                    image.copyRect(copy[0], copy[1], copy[2], copy[3], copy[4], copy[5], true, false);
                boolean opaque = true;
                for (int x = 32; x < 64; x++) for (int y = 0; y < 32; y++)
                    if ((image.getPixel(x, y) >>> 24) < 128) opaque = false;
                if (opaque) for (int x = 32; x < 64; x++) for (int y = 0; y < 32; y++)
                    image.setPixel(x, y, image.getPixel(x, y) & 0xFFFFFF);
            }
            for (int[] area : new int[][]{{0,0,32,16}, {0,16,64,32}, {16,48,48,64}})
                for (int x = area[0]; x < area[2]; x++) for (int y = area[1]; y < area[3]; y++)
                    image.setPixel(x, y, image.getPixel(x, y) | 0xFF000000);
            return image;
        }

        private static void release(CompletableFuture<PlayerSkin> request) {
            if (!request.isDone()) { request.cancel(false); return; }
            if (request.isCompletedExceptionally()) return;
            PlayerSkin skin = request.getNow(null);
            if (skin != null && "flowing".equals(skin.texture().getNamespace())
                    && skin.texture().getPath().startsWith("nickname/"))
                Minecraft.getInstance().getTextureManager().release(skin.texture());
        }

        private PlayerSkin displaySkin(UUID playerId, PlayerSkin original) {
            SkinOverride current = override;
            Minecraft mc = Minecraft.getInstance();
            if (current == null || !current.player.getUUID().equals(playerId) || !matchesCurrent(mc, current.id, current.player)) return original;
            PlayerSkin skin = current.skin;
            if (original.texture().equals(skin.texture()) && original.model() == skin.model()) return original;
            return new PlayerSkin(skin.texture(), skin.textureUrl(), original.capeTexture(), original.elytraTexture(),
                    skin.model(), skin.secure());
        }

        private record Texture(String url, PlayerSkin.Model model) {}
        private record DownloadedSkin(String url, PlayerSkin.Model model, byte[] png, String source) {}
        private record SkinOverride(String id, LocalPlayer player, PlayerSkin skin) {}
    }
}
