package com.xybakaqaq.flowing.utils.EaseCation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.ReadOnlyScoreInfo;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/** Reads EC's visible identity without changing its encoded profile or packet identifiers. */
public final class PlayerAdapter {
    private static final Minecraft mc = Minecraft.getInstance();
    private static final Pattern LATENCY = Pattern.compile("(?i)\\s*\\[\\s*\\d+\\s*ms\\s*]\\s*$");
    private static final Pattern LEVEL = Pattern.compile("(?i)\\[\\s*Lv\\.?\\s*\\d+\\s*]");
    private static final Pattern BADGES = Pattern.compile("^(?:\\s*\\[[^\\]\\r\\n]{1,32}\\]\\s*)+");
    private static final Pattern LEGACY = Pattern.compile("\u00A7.", Pattern.DOTALL);
    private static final Pattern HEALTH = Pattern.compile("(?:^|\\R)\\s*\uE110\\s*(\\d+(?:\\.\\d+)?)(?:\\s*/\\s*(\\d+(?:\\.\\d+)?))?\\s*$");
    private static final Set<UUID> listedPlayers = new HashSet<>();
    private static final Map<UUID, Label> labels = new HashMap<>();
    private static LocalPlayer owner;
    private static ClientLevel level;
    private static ClientPacketListener connection;
    private static int checkedTick = Integer.MIN_VALUE;
    private static boolean active;

    private PlayerAdapter() {}

    private record TagHealth(float value, float maximum) {}
    private record Label(Component custom, Component prefix, Component tab, String name, TagHealth health) {}

    /** The bridge encodes eight bytes as eight section-sign pairs in the profile name. */
    private static boolean encodedProfile(String name) {
        if (name == null || name.length() != 16) return false;
        for (int i = 0; i < name.length(); i += 2) if (name.charAt(i) != '\u00A7') return false;
        return true;
    }

    public static boolean isActive() {
        LocalPlayer current = mc.player;
        ClientPacketListener currentConnection = mc.getConnection();
        int tick = current == null ? Integer.MIN_VALUE : current.tickCount;
        if (owner == current && level == mc.level && connection == currentConnection && checkedTick == tick) return active;
        if (owner != current || level != mc.level || connection != currentConnection) labels.clear();
        owner = current;
        level = mc.level;
        connection = currentConnection;
        checkedTick = tick;
        active = false;
        listedPlayers.clear();
        if (owner == null || level == null || connection == null) return false;
        for (PlayerInfo info : connection.getOnlinePlayers()) {
            if (encodedProfile(info.getProfile().getName())) active = true;
        }
        if (active) {
            for (PlayerInfo info : connection.getListedOnlinePlayers()) listedPlayers.add(info.getProfile().getId());
        }
        return active;
    }

    /** EC also creates unlisted player entities; presence in getOnlinePlayers alone is insufficient. */
    public static boolean isBot(Player player, boolean vanillaResult) {
        if (player == null || player.getGameProfile() == null) return vanillaResult;
        return isActive() ? !listedPlayers.contains(player.getUUID()) : vanillaResult;
    }

    /** Called only from Player.getName; consumers retain the vanilla name API. */
    public static String resolveName(Player player, String original) {
        if (!clientPlayer(player)) return original;
        String name = label(player).name;
        return name.isEmpty() ? encodedProfile(original) ? "Player #" + player.getId() : original : name;
    }

    /** Keep the server's full world tag; decoding getName must not append the username twice. */
    public static MutableComponent resolveDisplayName(Player player, MutableComponent original) {
        if (!clientPlayer(player)) return original;
        Component custom = player.getCustomName();
        if (custom != null && !custom.getString().isBlank()) return custom.copy();
        PlayerTeam team = scoreboardTeam(player);
        Component prefix = team == null ? null : team.getPlayerPrefix();
        return prefix == null || prefix.getString().isBlank() ? original : prefix.copy();
    }

    /** Tab-only entries can still supply a readable name to the debug exporter. */
    public static String tabName(PlayerInfo info) {
        Player player = mc.level == null ? null : mc.level.getPlayerByUUID(info.getProfile().getId());
        if (player != null) return player.getName().getString();
        if (isActive() || encodedProfile(info.getProfile().getName())) {
            String name = tabName(info.getTabListDisplayName());
            if (!name.isEmpty()) return name;
            PlayerTeam team = mc.level == null ? null
                    : mc.level.getScoreboard().getPlayersTeam(info.getProfile().getName());
            name = team == null ? "" : nameLine(team.getPlayerPrefix());
            if (!name.isEmpty()) return name;
        }
        String name = readable(info.getProfile().getName());
        return name.isEmpty() ? info.getProfile().getId().toString() : name;
    }

    private static boolean clientPlayer(Player player) {
        // LivingEntity's constructor calls getMaxHealth before Player assigns gameProfile.
        // Only adapt fully initialized entities that are already part of this client world.
        return mc.isSameThread() && mc.player != null && mc.level != null
                && player.getGameProfile() != null && player.level() == mc.level
                && (player == mc.player || mc.level.getEntity(player.getId()) == player) && isActive();
    }

    private static Label label(Player player) {
        Component custom = player.getCustomName();
        PlayerTeam team = scoreboardTeam(player);
        Component prefix = team == null ? null : team.getPlayerPrefix();
        PlayerInfo info = info(player);
        Component tab = info == null ? null : info.getTabListDisplayName();
        Label cached = labels.get(player.getUUID());
        if (cached != null && cached.custom == custom && cached.prefix == prefix && cached.tab == tab) return cached;
        // Tab supplies the username without the multi-line titles used in world tags.
        String name = tabName(tab);
        if (name.isEmpty()) name = nameLine(custom);
        if (name.isEmpty()) name = nameLine(prefix);
        TagHealth health = tagHealth(custom);
        if (health == null) health = tagHealth(prefix);
        Label result = new Label(custom, prefix, tab, name, health);
        if (labels.size() >= 256) labels.clear();
        labels.put(player.getUUID(), result);
        return result;
    }

    /** The local entity and Tab entry may use different profile names for the same UUID. */
    public static PlayerTeam scoreboardTeam(Player player) {
        if (player == null || player.getGameProfile() == null) return null;
        if (isActive() && mc.level != null) {
            PlayerInfo info = info(player);
            if (info != null) {
                PlayerTeam team = mc.level.getScoreboard().getPlayersTeam(info.getProfile().getName());
                if (team != null) return team;
            }
        }
        return player.getTeam();
    }

    /** Use the username's color; rank badges and latency colors are unrelated to teams. */
    public static Integer teamColor(Player player) {
        if (player == null || player.getGameProfile() == null) return null;
        PlayerTeam team = scoreboardTeam(player);
        Integer explicit = team == null ? null : team.getColor().getColor();
        if (explicit != null) return explicit & 0xFFFFFF;
        if (!isActive()) return null;
        String name = label(player).name;
        Integer color = nameColor(player.getCustomName(), name);
        if (color != null) return color;
        color = team == null ? null : nameColor(team.getPlayerPrefix(), name);
        if (color != null) return color;
        PlayerInfo info = info(player);
        return info == null ? null : nameColor(info.getTabListDisplayName(), name);
    }

    /** Values are adapted at LivingEntity's getters, without changing synced metadata. */
    public static float resolveHealth(LivingEntity entity, float original) {
        if (!(entity instanceof Player player) || entity == mc.player || !clientPlayer(player)) return original;
        TagHealth tagged = label(player).health;
        if (tagged != null) return tagged.value;
        Float scored = scoredHealth(player);
        return scored == null ? original : scored;
    }

    public static double resolveMaxHealth(LivingEntity entity, double original) {
        if (!(entity instanceof Player player) || entity == mc.player || !clientPlayer(player)) return original;
        TagHealth tagged = label(player).health;
        if (tagged == null) return original;
        if (tagged.maximum > 0) return tagged.maximum;
        // EC omits remote max-health attributes. This health-tag format uses 40 HP;
        // prefer the local player's synchronized larger cap when one is available.
        return Math.max(original, Math.max(40, mc.player == null ? 0 : mc.player.getMaxHealth()));
    }

    public static String healthSource(Player player) {
        if (player != mc.player && clientPlayer(player)) {
            if (label(player).health != null) return "ec_name_tag";
            if (scoredHealth(player) != null) return "health_scoreboard";
        }
        return "entity_metadata";
    }

    private static Float scoredHealth(Player player) {
        var scoreboard = mc.level.getScoreboard();
        for (DisplaySlot slot : new DisplaySlot[]{DisplaySlot.BELOW_NAME, DisplaySlot.LIST}) {
            Float scored = healthScore(player, scoreboard.getDisplayObjective(slot));
            if (scored != null) return scored;
        }
        for (Objective objective : scoreboard.getObjectives()) {
            Float scored = healthScore(player, objective);
            if (scored != null) return scored;
        }
        return null;
    }

    private static Float healthScore(Player player, Objective objective) {
        // Ordinary integer objectives can be kills, coins or a player count. Never guess from them.
        if (objective == null || objective.getRenderType() != ObjectiveCriteria.RenderType.HEARTS
                && objective.getCriteria() != ObjectiveCriteria.HEALTH) return null;
        var scoreboard = mc.level.getScoreboard();
        PlayerInfo info = info(player);
        ReadOnlyScoreInfo score = info == null ? null : scoreboard.getPlayerScoreInfo(
                ScoreHolder.forNameOnly(info.getProfile().getName()), objective);
        if (score == null) score = scoreboard.getPlayerScoreInfo(player, objective);
        if (score == null && !label(player).name.isEmpty()) {
            score = scoreboard.getPlayerScoreInfo(ScoreHolder.forNameOnly(label(player).name), objective);
        }
        if (score == null || score.value() < 0) return null;
        // Vanilla's health objective includes absorption; the HUD displays it separately.
        return Math.max(0, score.value() - player.getAbsorptionAmount());
    }

    private static Integer nameColor(Component component, String name) {
        if (component == null) return null;
        return component.<Integer>visit((style, text) -> {
            String visible = readable(text);
            if (visible.isEmpty() || name == null || name.isEmpty() || !visible.contains(name)) return Optional.empty();
            TextColor color = style.getColor();
            if (color == null) return Optional.empty();
            int rgb = color.getValue() & 0xFFFFFF;
            // EC's lobby gives every username a neutral white style, not a shared team.
            return rgb == 0xFFFFFF || rgb == 0xAAAAAA || rgb == 0x555555 ? Optional.empty() : Optional.of(rgb);
        }, Style.EMPTY).orElse(null);
    }

    private static PlayerInfo info(Player player) {
        return player == null || player.getGameProfile() == null || mc.getConnection() == null
                ? null : mc.getConnection().getPlayerInfo(player.getUUID());
    }

    private static String tabName(Component component) {
        String text = component == null ? "" : LEGACY.matcher(component.getString()).replaceAll("");
        String name = LATENCY.matcher(text).replaceFirst("").strip();
        return nameLine(name);
    }

    private static String nameLine(Component component) {
        return component == null ? "" : nameLine(component.getString());
    }

    private static String nameLine(String text) {
        // Titles precede the username; health occupies a separate final line.
        String[] lines = LEGACY.matcher(text).replaceAll("").split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            String name = lines[i];
            int health = name.indexOf('\uE110');
            if (health >= 0) name = name.substring(0, health);
            var level = LEVEL.matcher(name);
            int end = -1;
            while (level.find()) end = level.end();
            if (end >= 0) name = name.substring(end);
            name = readable(BADGES.matcher(name).replaceFirst(""));
            if (!name.isEmpty()) return name;
        }
        return "";
    }

    private static TagHealth tagHealth(Component component) {
        if (component == null) return null;
        var match = HEALTH.matcher(LEGACY.matcher(component.getString()).replaceAll(""));
        if (!match.find()) return null;
        try {
            float value = Float.parseFloat(match.group(1));
            float maximum = match.group(2) == null ? 0 : Float.parseFloat(match.group(2));
            if (!Float.isFinite(value) || !Float.isFinite(maximum) || maximum > 0 && value > maximum) return null;
            return new TagHealth(value, maximum);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static String readable(Component component) {
        return component == null ? "" : readable(component.getString());
    }

    private static String readable(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder result = new StringBuilder(text.length());
        for (int offset = 0; offset < text.length();) {
            int point = text.codePointAt(offset);
            offset += Character.charCount(point);
            if (point == '\u00A7') {
                if (offset < text.length()) offset += Character.charCount(text.codePointAt(offset));
                continue;
            }
            if (!Character.isISOControl(point) && Character.getType(point) != Character.FORMAT) result.appendCodePoint(point);
        }
        return result.toString().strip();
    }
}
