package com.sandrone.cs2grenade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.Command;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class GrenadeAudioConfig {
    private static final String FILE = "cs2grenade-audio.json";
    private static final Map<String, Profile> BUILTIN = Map.ofEntries(
            Map.entry("he", grenadeBands(200, 1000)), Map.entry("impact", grenadeBands(80, 600)),
            Map.entry("flash", grenadeBands(50, 300)),
            Map.entry("fire", new Profile(12.8f)), Map.entry("bounce_light", new Profile(12)), Map.entry("bounce_heavy", new Profile(24)),
            Map.entry("smoke_hiss", new Profile(12.8f)), Map.entry("smoke_end", new Profile(12.8f)), Map.entry("flash_ring", new Profile(1)),
            Map.entry("draw", new Profile(9.6f)), Map.entry("pin", new Profile(11.2f)), Map.entry("fuse", new Profile(8.8f)));
    private static Snapshot current = new Snapshot(BUILTIN, Map.of());

    record Profile(float range, float near, float far, float nearTransition, float farTransition, float gain, boolean enabled) {
        Profile(float range) { this(range, range * .25f, range * .5f, 0, 0, 1, true); }

        float attenuation(double distance) {
            if (!enabled || distance >= range) return 0;
            double ratio = distance / range;
            return (float)(gain * (1 - ratio * ratio));
        }

        int band(double distance) {
            return distance < near ? 0 : distance < far ? 1 : 2;
        }
    }

    private static Profile grenadeBands(float range, float originalRange) {
        // grenadeBlendOptions crossfades at 10–30 and 60–200. Store each interval as centre and width.
        float scale = range / originalRange;
        return new Profile(range, 20 * scale, 130 * scale, 20 * scale, 140 * scale, 1, true);
    }

    private record Snapshot(Map<String, Profile> profiles, Map<ResourceLocation, Map<String, Profile>> types) {}

    private GrenadeAudioConfig() {}

    static Profile get(String profile, ResourceLocation type) {
        var overrides = type == null ? null : current.types.get(type);
        if (overrides != null && overrides.containsKey(profile)) return overrides.get(profile);
        return current.profiles.get(profile);
    }

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("cs2grenade").then(Commands.literal("audio")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("reload").executes(context -> {
                    boolean clean = reload(FMLPaths.CONFIGDIR.get().resolve(FILE));
                    context.getSource().sendSuccess(() -> Component.literal(clean ? "投掷物音效配置已重载。"
                            : "投掷物音效配置已重载，无效项使用默认值。详情见服务端日志。"), true);
                    return Command.SINGLE_SUCCESS;
                }))));
    }

    static void load() { reload(FMLPaths.CONFIGDIR.get().resolve(FILE)); }

    static boolean reload(Path path) {
        try {
            if (Files.notExists(path)) {
                Cs2Grenade.LOGGER.info("[cs2] 音效配置 {} 缺失，写入默认配置。", path);
                try (var resource = GrenadeAudioConfig.class.getResourceAsStream("/" + FILE)) {
                    if (resource == null) throw new IOException("missing bundled " + FILE);
                    Files.copy(resource, path);
                }
            }
            try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                return read(JsonParser.parseReader(reader).getAsJsonObject());
            }
        } catch (IOException | IllegalArgumentException | IllegalStateException | com.google.gson.JsonParseException error) {
            Cs2Grenade.LOGGER.warn("[cs2] 无法读取音效配置 {}，使用默认值。", path, error);
            current = new Snapshot(BUILTIN, Map.of());
            return false;
        }
    }

    private static boolean read(JsonObject root) {
        var defaults = new HashMap<>(BUILTIN);
        var overrides = new HashMap<ResourceLocation, Map<String, Profile>>();
        boolean clean = readProfiles(object(root, "profiles"), defaults, BUILTIN, "profiles");
        for (var entry : object(root, "types").entrySet()) {
            var id = ResourceLocation.tryParse(entry.getKey());
            if (id == null || !entry.getValue().isJsonObject()) {
                invalid("types." + entry.getKey());
                clean = false;
                continue;
            }
            var profiles = new HashMap<String, Profile>();
            clean &= readProfiles(entry.getValue().getAsJsonObject(), profiles, defaults, "types." + id);
            overrides.put(id, Map.copyOf(profiles));
        }
        current = new Snapshot(Map.copyOf(defaults), Map.copyOf(overrides));
        return clean;
    }

    private static boolean readProfiles(JsonObject input, Map<String, Profile> output, Map<String, Profile> defaults, String section) {
        boolean clean = true;
        for (var entry : input.entrySet()) {
            String name = entry.getKey();
            var fallback = defaults.get(name);
            try {
                if (fallback == null || !entry.getValue().isJsonObject()) throw new IllegalArgumentException("unknown profile");
                output.put(name, parse(entry.getValue().getAsJsonObject(), fallback));
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                invalid(section + "." + name);
                clean = false;
            }
        }
        return clean;
    }

    private static void invalid(String key) {
        Cs2Grenade.LOGGER.warn("[cs2] 投掷物音效配置 {} 无效，使用默认值。", key);
    }

    private static Profile parse(JsonObject input, Profile fallback) {
        float range = number(input, "range", fallback.range);
        float near = number(input, "near", range * (fallback.near / fallback.range));
        float far = number(input, "far", range * (fallback.far / fallback.range));
        float nearTransition = number(input, "near_transition", input.has("transition")
                ? number(input, "transition", 0) : range * (fallback.nearTransition / fallback.range));
        float farTransition = number(input, "far_transition", input.has("transition")
                ? number(input, "transition", 0) : range * (fallback.farTransition / fallback.range));
        float gain = number(input, "gain", fallback.gain);
        var enabled = input.get("enabled");
        if (enabled != null && (!enabled.isJsonPrimitive() || !enabled.getAsJsonPrimitive().isBoolean()))
            throw new IllegalArgumentException("enabled");
        if (range < 1 || range > 512 || near <= 0 || far <= near || far >= range
                || nearTransition < 0 || nearTransition > 2 * near
                || farTransition < 0 || farTransition > 2 * (range - far)
                || (nearTransition + farTransition) * .5f > far - near || gain < 0 || gain > 2)
            throw new IllegalArgumentException("range, bands, transition or gain");
        return new Profile(range, near, far, nearTransition, farTransition, gain, enabled == null ? fallback.enabled : enabled.getAsBoolean());
    }

    private static JsonObject object(JsonObject parent, String field) {
        var value = parent.get(field);
        if (value == null) return new JsonObject();
        if (!value.isJsonObject()) throw new IllegalArgumentException(field + " must be an object");
        return value.getAsJsonObject();
    }

    private static float number(JsonObject obj, String field, float fallback) {
        JsonElement value = obj.get(field);
        if (value == null) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber() || !Float.isFinite(value.getAsFloat()))
            throw new IllegalArgumentException(field);
        return value.getAsFloat();
    }
}
