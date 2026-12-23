package com.xybakaqaq.flowing.modules.impl.misc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.Supplier;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.PlayerSkin;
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
        skins.install();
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
                .connectTimeout(Duration.ofSeconds(5)).build();
        private static final long DEBOUNCE_NANOS = 750_000_000L;
        private static final int CACHE_SIZE = 32;
        private final Nickname module;
        // These request fields are updated on the game thread; render readers use the immutable snapshot.
        private final Map<String, CompletableFuture<Optional<PlayerSkin>>> requests = new LinkedHashMap<>();
        private final AtomicLong generation = new AtomicLong();
        private String candidateId = "";
        private LocalPlayer candidatePlayer;
        private long changedAt;
        private boolean requested;
        private volatile SkinOverride override;

        SkinResolver(Nickname module) {
            this.module = Objects.requireNonNull(module);
        }

        void install() {
            System.getProperties().put("flowing.callback.nickname.playerSkin", (Function<Object, Object>) value -> {
                Object[] arguments = (Object[]) value;
                AbstractClientPlayer player = (AbstractClientPlayer) arguments[0];
                return displaySkin(player.getUUID(), (PlayerSkin) arguments[1]);
            });
            System.getProperties().put("flowing.callback.nickname.tabSkin", (Function<Object, Object>) value -> {
                Object[] arguments = (Object[]) value;
                PlayerInfo info = (PlayerInfo) arguments[0];
                return displaySkin(info.getProfile().getId(), (PlayerSkin) arguments[1]);
            });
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
            if (candidateId.isEmpty() || requested || System.nanoTime() - changedAt < DEBOUNCE_NANOS) return;
            requested = true;
            String id = candidateId;
            LocalPlayer player = candidatePlayer;
            long token = generation.get();
            CompletableFuture<Optional<PlayerSkin>> request = requests.get(id);
            if (request == null) {
                if (requests.size() >= CACHE_SIZE) requests.remove(requests.keySet().iterator().next());
                request = load(mc, id);
                requests.put(id, request);
            }
            CompletableFuture<Optional<PlayerSkin>> activeRequest = request;
            activeRequest.whenComplete((skin, failure) -> mc.execute(() -> {
                if (failure != null || skin == null || skin.isEmpty()) {
                    // A settled candidate still has requested=true, so this never retries each tick.
                    // A deliberate setting edit or off/on toggle can try a transient failure again.
                    requests.remove(id, activeRequest);
                }
                if (generation.get() != token || !matchesCurrent(mc, id, player)) return;
                override = failure == null && skin != null && skin.isPresent()
                        ? new SkinOverride(id, player, skin.get()) : null;
            }));
        }

        /** Called on bootstrap rollback before callbacks and patched method bodies are restored. */
        void clear() {
            override = null;
            generation.incrementAndGet();
            candidateId = "";
            candidatePlayer = null;
            requested = false;
            requests.clear();
        }

        private void updateCandidate(Minecraft mc, boolean settingsChanged) {
            String id = currentId(mc);
            LocalPlayer player = id.isEmpty() ? null : mc.player;
            if (!settingsChanged && candidateId.equals(id) && candidatePlayer == player) return;
            generation.incrementAndGet();
            candidateId = id;
            candidatePlayer = player;
            changedAt = System.nanoTime();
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

        private static CompletableFuture<Optional<PlayerSkin>> load(Minecraft mc, String id) {
            try {
                // Query the online account directly, independently of the current server's offline profile cache.
                return json("https://api.minecraftservices.com/minecraft/profile/lookup/name/" + id)
                        .thenCompose(account -> {
                            String uuid = account.get("id").getAsString();
                            if (!uuid.matches("[0-9a-fA-F]{32}")) throw new IllegalArgumentException("Invalid Mojang UUID");
                            return json("https://sessionserver.mojang.com/session/minecraft/profile/" + uuid + "?unsigned=false");
                        }).thenApply(SkinResolver::onlineProfile).thenComposeAsync(profile -> {
                    if (profile.isEmpty() || !hasTextures(profile.get())) {
                        return CompletableFuture.<Optional<PlayerSkin>>completedFuture(Optional.empty());
                    }
                    return mc.getSkinManager().getOrLoad(profile.get());
                }, mc).exceptionally(failure -> Optional.empty());
            } catch (RuntimeException failure) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
        }

        private static CompletableFuture<JsonObject> json(String url) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8))
                    .header("Accept", "application/json").header("User-Agent", "Flowing/1.21.8").GET().build();
            return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
                if (response.statusCode() != 200) throw new IllegalStateException("Mojang lookup HTTP " + response.statusCode());
                return JsonParser.parseString(response.body()).getAsJsonObject();
            });
        }

        private static Optional<GameProfile> onlineProfile(JsonObject response) {
            String id = response.get("id").getAsString();
            if (!id.matches("[0-9a-fA-F]{32}")) return Optional.empty();
            UUID uuid = UUID.fromString(id.substring(0, 8) + "-" + id.substring(8, 12) + "-"
                    + id.substring(12, 16) + "-" + id.substring(16, 20) + "-" + id.substring(20));
            GameProfile profile = new GameProfile(uuid, response.get("name").getAsString());
            for (var entry : response.getAsJsonArray("properties")) {
                JsonObject property = entry.getAsJsonObject();
                if ("textures".equals(property.get("name").getAsString()) && property.has("signature")) {
                    profile.getProperties().put("textures", new Property("textures",
                            property.get("value").getAsString(), property.get("signature").getAsString()));
                }
            }
            return hasTextures(profile) ? Optional.of(profile) : Optional.empty();
        }

        private static boolean hasTextures(GameProfile profile) {
            // Invalid names can produce vanilla offline fallback profiles. They must not replace
            // the real skin with an unrelated default texture when online lookup fails.
            return profile.getProperties().containsKey("textures");
        }

        private PlayerSkin displaySkin(UUID playerId, PlayerSkin original) {
            SkinOverride current = override;
            Minecraft mc = Minecraft.getInstance();
            if (current == null || !current.player.getUUID().equals(playerId) || !matchesCurrent(mc, current.id, current.player)) return original;
            PlayerSkin skin = current.skin;
            if (original.texture().equals(skin.texture()) && original.model() == skin.model()) return original;
            return new PlayerSkin(skin.texture(), skin.textureUrl(), original.capeTexture(), original.elytraTexture(),
                    skin.model(), original.secure());
        }

        private record SkinOverride(String id, LocalPlayer player, PlayerSkin skin) {}
    }
}
