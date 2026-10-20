package com.xybakaqaq.flowing.modules.impl.misc;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.authlib.GameProfile;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;

import net.minecraft.ChatFormatting;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.ScoreHolder;
import io.netty.buffer.Unpooled;

import com.xybakaqaq.flowing.Flowing;
import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.utils.system.ClientFiles;
import com.xybakaqaq.flowing.utils.EaseCation.PlayerAdapter;

/** One activation captures every client-known player, then writes the detached snapshot off-thread. */
public final class Debug extends Module {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private volatile boolean exporting;

    public Debug() {
        super("Debug", "Export all client-known player data to Flowing/debug, once per activation", Category.MISC);
    }

    @Override
    public boolean supportsHoldBinding() { return false; }

    @Override
    public boolean isPersistentlyEnabled() { return false; }

    @Override
    public void onTick() {
        try {
            if (exporting) {
                message("A player export is already in progress.");
                return;
            }
            if (mc.level == null || mc.player == null || mc.getConnection() == null) {
                message("Join a world before exporting players.");
                return;
            }
            // Entity serialization and registry access must stay on the game thread.
            JsonObject snapshot = finiteNumbers(snapshot()).getAsJsonObject();
            var connection = mc.getConnection();
            exporting = true;
            try {
                CompletableFuture.runAsync(() -> writeSnapshot(snapshot, connection));
            } catch (RuntimeException failure) {
                exporting = false;
                throw failure;
            }
        } catch (RuntimeException failure) {
            Flowing.LOGGER.error("Could not capture player debug data", failure);
            message("Could not capture players; see flowing-agent.log.");
        } finally {
            setEnabled(false);
        }
    }

    private static void message(String text) {
        mc.gui.getChat().addMessage(Component.literal("[Debug] " + text));
    }

    private void writeSnapshot(JsonObject snapshot, ClientPacketListener connection) {
        Path file = null;
        Component notice;
        try {
            Path directory = ClientFiles.directory().resolve("debug");
            Files.createDirectories(directory);
            file = Files.createTempFile(directory, "players-" + FILE_TIME.format(LocalDateTime.now()) + "-", ".json");
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                GSON.toJson(snapshot, writer);
            }
            Path result = file;
            Flowing.LOGGER.info("Exported {} players to {}", snapshot.get("playerCount"), result);
            notice = Component.literal("[Debug] Exported " + snapshot.get("playerCount").getAsInt() + " players: ")
                    .append(Component.literal(result.toString()).withStyle(style -> style
                            .withColor(ChatFormatting.AQUA).withUnderlined(true)
                            .withClickEvent(new ClickEvent.OpenFile(result))));
        } catch (IOException | RuntimeException failure) {
            if (file != null) {
                try { Files.deleteIfExists(file); }
                catch (IOException cleanupFailure) { failure.addSuppressed(cleanupFailure); }
            }
            Flowing.LOGGER.error("Player export failed", failure);
            notice = Component.literal("[Debug] Export failed; see flowing-agent.log.");
        } finally {
            exporting = false;
        }
        Component resultNotice = notice;
        try {
            mc.execute(() -> {
                if (mc.getConnection() == connection) mc.gui.getChat().addMessage(resultNotice);
            });
        } catch (RuntimeException failure) {
            Flowing.LOGGER.warn("Could not display export result", failure);
        }
    }

    private static JsonObject snapshot() {
        DynamicOps<JsonElement> ops = mc.level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", 1);
        root.addProperty("capturedAt", Instant.now().toString());
        root.addProperty("dimension", mc.level.dimension().location().toString());
        root.addProperty("gameTime", mc.level.getGameTime());
        root.addProperty("localPlayerUuid", mc.player.getUUID().toString());
        root.addProperty("scope", "All client-known Tab entries and loaded player entities, including the local player.");
        root.addProperty("availability", "Only data present on this client is exported. Unloaded players have no entity data. "
                + "Remote inventories, health and other server-private values may be missing or client defaults.");
        JsonArray objectives = new JsonArray();
        for (var objective : mc.level.getScoreboard().getObjectives()) {
            JsonObject item = new JsonObject();
            item.addProperty("name", objective.getName());
            item.addProperty("renderType", objective.getRenderType().name());
            item.add("displayName", encode(ComponentSerialization.CODEC, objective.getDisplayName(), ops));
            objectives.add(item);
        }
        root.add("scoreboardObjectives", objectives);

        Map<UUID, Player> entities = new HashMap<>();
        for (Player player : mc.level.players()) entities.put(player.getUUID(), player);
        entities.put(mc.player.getUUID(), mc.player);
        Map<UUID, PlayerInfo> info = new HashMap<>();
        Map<UUID, GameProfile> profiles = new LinkedHashMap<>();
        for (PlayerInfo entry : mc.getConnection().getOnlinePlayers()) {
            info.put(entry.getProfile().getId(), entry);
            profiles.put(entry.getProfile().getId(), entry.getProfile());
        }
        for (Player player : entities.values()) profiles.putIfAbsent(player.getUUID(), player.getGameProfile());
        var ordered = new ArrayList<>(profiles.values());
        ordered.sort(Comparator.comparing(GameProfile::getName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(profile -> profile.getId().toString()));
        var listed = mc.getConnection().getListedOnlinePlayers();
        JsonArray players = new JsonArray();
        for (GameProfile profile : ordered) {
            JsonObject entry = new JsonObject();
            entry.add("profile", profile(profile));
            entry.addProperty("localPlayer", profile.getId().equals(mc.player.getUUID()));
            PlayerInfo network = info.get(profile.getId());
            entry.addProperty("hasTabEntry", network != null);
            entry.addProperty("listedInTab", network != null && listed.contains(network));
            Player player = entities.get(profile.getId());
            entry.addProperty("resolvedName", player != null ? player.getName().getString()
                    : network != null ? PlayerAdapter.tabName(network) : profile.getName());
            entry.addProperty("entityLoaded", player != null);
            try {
                if (network != null) {
                    JsonObject tab = new JsonObject();
                    tab.addProperty("latency", network.getLatency());
                    tab.addProperty("gameMode", network.getGameMode().getName());
                    tab.addProperty("order", network.getTabListOrder());
                    tab.addProperty("showHat", network.showHat());
                    tab.addProperty("hasVerifiableChat", network.hasVerifiableChat());
                    tab.add("displayName", encode(ComponentSerialization.CODEC, network.getTabListDisplayName(), ops));
                    entry.add("tab", tab);
                }
                PlayerTeam team = mc.level.getScoreboard().getPlayersTeam(profile.getName());
                entry.add("team", team == null ? JsonNull.INSTANCE : encode(PlayerTeam.Packed.CODEC, team.pack(), ops));
                JsonObject scores = new JsonObject();
                for (var objective : mc.level.getScoreboard().getObjectives()) {
                    var score = mc.level.getScoreboard().getPlayerScoreInfo(ScoreHolder.forNameOnly(profile.getName()), objective);
                    if (score != null) scores.addProperty(objective.getName(), score.value());
                }
                entry.add("scores", scores);
                entry.add("entity", player == null ? JsonNull.INSTANCE : entity(player, ops));
            } catch (RuntimeException failure) {
                entry.addProperty("captureError", failure.toString());
                Flowing.LOGGER.warn("Could not fully export player {}", profile.getName(), failure);
            }
            players.add(entry);
        }
        root.addProperty("playerCount", players.size());
        root.addProperty("loadedPlayerCount", entities.size());
        root.addProperty("tabPlayerCount", info.size());
        root.add("players", players);
        return root;
    }

    private static JsonObject profile(GameProfile profile) {
        JsonObject result = new JsonObject();
        result.addProperty("uuid", profile.getId().toString());
        result.addProperty("name", profile.getName());
        JsonArray properties = new JsonArray();
        for (var property : profile.getProperties().values()) {
            JsonObject item = new JsonObject();
            item.addProperty("name", property.name());
            item.addProperty("value", property.value());
            item.addProperty("signature", property.signature());
            properties.add(item);
        }
        result.add("properties", properties);
        return result;
    }

    private static JsonObject entity(Player player, DynamicOps<JsonElement> ops) {
        JsonObject result = new JsonObject();
        result.addProperty("id", player.getId());
        result.addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(player.getType()).toString());
        result.addProperty("class", player.getClass().getName());
        result.add("profile", profile(player.getGameProfile()));
        result.add("name", encode(ComponentSerialization.CODEC, player.getName(), ops));
        result.add("displayName", encode(ComponentSerialization.CODEC, player.getDisplayName(), ops));
        result.add("customName", encode(ComponentSerialization.CODEC, player.getCustomName(), ops));
        result.add("position", vector(player.position()));
        result.add("previousPosition", vector(new Vec3(player.xo, player.yo, player.zo)));
        result.add("eyePosition", vector(player.getEyePosition()));
        result.add("velocity", vector(player.getDeltaMovement()));
        result.add("lookDirection", vector(player.getLookAngle()));
        result.addProperty("yaw", player.getYRot());
        result.addProperty("pitch", player.getXRot());
        result.addProperty("headYaw", player.getYHeadRot());
        result.addProperty("bodyYaw", player.yBodyRot);
        result.addProperty("pose", player.getPose().name());
        AABB bounds = player.getBoundingBox();
        JsonObject box = new JsonObject();
        box.add("min", vector(new Vec3(bounds.minX, bounds.minY, bounds.minZ)));
        box.add("max", vector(new Vec3(bounds.maxX, bounds.maxY, bounds.maxZ)));
        result.add("boundingBox", box);
        result.addProperty("age", player.tickCount);
        result.addProperty("health", player.getHealth());
        JsonObject health = new JsonObject();
        health.addProperty("value", player.getHealth());
        health.addProperty("maximum", player.getMaxHealth());
        health.addProperty("absorption", player.getAbsorptionAmount());
        health.addProperty("source", PlayerAdapter.healthSource(player));
        result.add("resolvedHealth", health);
        result.addProperty("maxHealth", player.getMaxHealth());
        result.addProperty("absorption", player.getAbsorptionAmount());
        result.addProperty("armorValue", player.getArmorValue());
        result.addProperty("hurtTime", player.hurtTime);
        result.addProperty("deathTime", player.deathTime);
        result.addProperty("alive", player.isAlive());
        result.addProperty("onGround", player.onGround());
        result.addProperty("sprinting", player.isSprinting());
        result.addProperty("crouching", player.isCrouching());
        result.addProperty("swimming", player.isSwimming());
        result.addProperty("inWater", player.isInWater());
        result.addProperty("inLava", player.isInLava());
        result.addProperty("fallFlying", player.isFallFlying());
        result.addProperty("invisible", player.isInvisible());
        result.addProperty("glowing", player.isCurrentlyGlowing());
        result.addProperty("onFire", player.isOnFire());
        result.addProperty("spectator", player.isSpectator());
        result.addProperty("creative", player.isCreative());
        result.addProperty("sleeping", player.isSleeping());
        result.addProperty("usingItem", player.isUsingItem());
        result.addProperty("useItemRemainingTicks", player.getUseItemRemainingTicks());
        result.addProperty("mainArm", player.getMainArm().name());
        result.addProperty("selectedSlot", player.getInventory().getSelectedSlot());
        result.addProperty("attackStrength", player.getAttackStrengthScale(0));
        result.addProperty("entityInteractionRange", player.entityInteractionRange());
        result.addProperty("blockInteractionRange", player.blockInteractionRange());
        result.addProperty("distanceToLocalPlayer", player.distanceTo(mc.player));
        result.addProperty("visibleToLocalPlayer", mc.player.hasLineOfSight(player));
        result.add("vehicle", reference(player.getVehicle()));
        JsonArray passengers = new JsonArray();
        for (Entity passenger : player.getPassengers()) passengers.add(reference(passenger));
        result.add("passengers", passengers);
        result.add("tags", GSON.toJsonTree(player.getTags()));

        JsonObject equipment = new JsonObject();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            equipment.add(slot.getName(), encode(ItemStack.OPTIONAL_CODEC, player.getItemBySlot(slot), ops));
        }
        result.add("equipment", equipment);
        JsonArray inventory = new JsonArray();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            JsonObject item = new JsonObject();
            item.addProperty("slot", slot);
            item.add("stack", encode(ItemStack.OPTIONAL_CODEC, player.getInventory().getItem(slot), ops));
            inventory.add(item);
        }
        result.add("clientInventory", inventory);
        result.add("activeEffects", encode(MobEffectInstance.CODEC.listOf(), new ArrayList<>(player.getActiveEffects()), ops));
        JsonArray attributes = new JsonArray();
        for (AttributeInstance attribute : player.getAttributes().getSyncableAttributes()) {
            JsonObject value = new JsonObject();
            value.add("data", encode(AttributeInstance.Packed.CODEC, attribute.pack(), ops));
            value.addProperty("effectiveValue", attribute.getValue());
            attributes.add(value);
        }
        result.add("syncableAttributes", attributes);
        JsonArray metadata = new JsonArray();
        var values = player.getEntityData().getNonDefaultValues();
        if (values != null) for (var value : values) {
            JsonObject data = new JsonObject();
            data.addProperty("id", value.id());
            data.addProperty("serializer", EntityDataSerializers.getSerializedId(value.serializer()));
            data.addProperty("value", String.valueOf(value.value()));
            data.addProperty("valueClass", value.value() == null ? null : value.value().getClass().getName());
            RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), player.registryAccess());
            try {
                // Preserve complex values exactly, including components absent from toString().
                value.write(buffer);
                byte[] bytes = new byte[buffer.readableBytes()];
                buffer.readBytes(bytes);
                data.addProperty("packetBase64", Base64.getEncoder().encodeToString(bytes));
            } catch (RuntimeException failure) {
                data.addProperty("packetEncodingError", failure.toString());
            } finally {
                buffer.release();
            }
            metadata.add(data);
        }
        result.add("nonDefaultSyncedData", metadata);

        ProblemReporter.Collector problems = new ProblemReporter.Collector();
        TagValueOutput output = TagValueOutput.createWithContext(problems, player.registryAccess());
        player.saveWithoutId(output);
        var nbt = output.buildResult();
        result.add("nbt", NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, nbt));
        result.addProperty("snbt", nbt.toString());
        if (!problems.isEmpty()) result.addProperty("serializationWarnings", problems.getTreeReport());
        return result;
    }

    private static JsonObject vector(Vec3 vector) {
        JsonObject result = new JsonObject();
        result.addProperty("x", vector.x);
        result.addProperty("y", vector.y);
        result.addProperty("z", vector.z);
        return result;
    }

    private static JsonElement reference(Entity entity) {
        if (entity == null) return JsonNull.INSTANCE;
        JsonObject result = new JsonObject();
        result.addProperty("id", entity.getId());
        result.addProperty("uuid", entity.getUUID().toString());
        result.addProperty("type", BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString());
        return result;
    }

    private static <T> JsonElement encode(Codec<T> codec, T value, DynamicOps<JsonElement> ops) {
        if (value == null) return JsonNull.INSTANCE;
        var encoded = codec.encodeStart(ops, value);
        if (encoded.error().isEmpty()) return encoded.result().orElse(JsonNull.INSTANCE);
        JsonObject failure = new JsonObject();
        failure.addProperty("serializationError", encoded.error().get().message());
        encoded.resultOrPartial().ifPresent(partial -> failure.add("partial", partial));
        return failure;
    }

    /** Broken entity values should remain inspectable without making the JSON invalid. */
    private static JsonElement finiteNumbers(JsonElement value) {
        if (value.isJsonObject()) {
            for (var entry : value.getAsJsonObject().entrySet()) entry.setValue(finiteNumbers(entry.getValue()));
        } else if (value.isJsonArray()) {
            JsonArray array = value.getAsJsonArray();
            for (int i = 0; i < array.size(); i++) array.set(i, finiteNumbers(array.get(i)));
        } else if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                && !Double.isFinite(value.getAsDouble())) {
            return new JsonPrimitive(value.getAsString());
        }
        return value;
    }
}
