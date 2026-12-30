package com.sandrone.cs2coopmodels;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Data-driven appearance & TaCZ hitbox profile per Co-op enemy variant.
 * Loaded from config/cs2/cs2coopmodels-profiles.json and hot-reloadable via /cs2coop reload.
 */
public record CoopProfile(
        String id,
        float scale,
        float bodyWidth,
        float bodyHeight,
        float eyeHeight,
        float headMinX,
        float headMinY,
        float headMinZ,
        float headMaxX,
        float headMaxY,
        float headMaxZ,
        boolean rotateHeadWithBody,
        boolean useCustomHitbox,
        boolean suppressSunBurn,
        boolean hideVanillaArmor) {

    public static final String CONFIG_FILE = "cs2coopmodels-profiles.json";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private static volatile Map<String, CoopProfile> active = defaultProfiles();

    private static Path configPath() {
        return Cs2ConfigLayout.prepare(CONFIG_FILE);
    }

    public static CoopProfile defaultBiped(String id) {
        float scale = switch (id) {
            case CoopVariant.QUICK -> 0.88f;
            case CoopVariant.HUNT_RUNNER -> 0.90f;
            case CoopVariant.SHADE -> 0.98f;
            case CoopVariant.SCREAMER, CoopVariant.HEALER -> 1.02f;
            case CoopVariant.SPORE, CoopVariant.HUNT_SPITTER -> 1.04f;
            case CoopVariant.SPLITTER -> 1.08f;
            case CoopVariant.HUNT_BOOMER -> 1.12f;
            case CoopVariant.HEAVY -> 1.18f;
            case CoopVariant.HUNT_BRUTE -> 1.22f;
            case CoopVariant.ELITE -> 1.32f;
            case CoopVariant.HUNT_ELITE -> 1.34f;
            case CoopVariant.BOSS -> 1.60f;
            default -> 1.0f;
        };
        // Biped soles at y=24px, head at -8..0px, center at -4px.
        return new CoopProfile(
                id, scale, 0.60f, 2.0f, 1.75f,
                -0.25f, 1.50f, -0.25f,
                0.25f, 2.00f, 0.25f,
                false,
                true,
                true,
                true);
    }

    public static Map<String, CoopProfile> defaultProfiles() {
        var map = new LinkedHashMap<String, CoopProfile>();
        for (String id : CoopVariant.BUILT_IN) {
            map.put(id, defaultBiped(id));
        }
        return Collections.unmodifiableMap(map);
    }

    public static Map<String, CoopProfile> all() {
        return active;
    }

    public static CoopProfile get(String variantId) {
        String key = CoopVariant.normalize(variantId);
        if (key.isEmpty()) return null;
        return active.getOrDefault(key, defaultBiped(key));
    }

    public CoopProfile sanitized() {
        String cleanId = CoopVariant.normalize(id);
        if (cleanId.isEmpty()) cleanId = CoopVariant.NORMAL;
        float s = clampFinite(scale, 0.35f, 3.0f, 1.0f);
        float bw = clampFinite(bodyWidth, 0.30f, 3.0f, 0.60f);
        float bh = clampFinite(bodyHeight, 0.40f, 4.5f, 1.95f);
        float eh = clampFinite(eyeHeight, 0.20f, bh, Math.min(1.74f, bh * 0.88f));
        float minX = clampFinite(headMinX, -2.0f, 2.0f, -0.25f);
        float maxX = clampFinite(headMaxX, -2.0f, 2.0f, 0.25f);
        if (minX > maxX) { float t = minX; minX = maxX; maxX = t; }
        float minY = clampFinite(headMinY, 0.0f, 4.5f, 1.45f);
        float maxY = clampFinite(headMaxY, 0.0f, 4.5f, 1.98f);
        if (minY > maxY) { float t = minY; minY = maxY; maxY = t; }
        float minZ = clampFinite(headMinZ, -2.0f, 2.0f, -0.25f);
        float maxZ = clampFinite(headMaxZ, -2.0f, 2.0f, 0.25f);
        if (minZ > maxZ) { float t = minZ; minZ = maxZ; maxZ = t; }
        return new CoopProfile(cleanId, s, bw, bh, eh, minX, minY, minZ, maxX, maxY, maxZ,
                rotateHeadWithBody, useCustomHitbox, suppressSunBurn, hideVanillaArmor);
    }

    public static int reloadFromDisk() {
        Path path = configPath();
        try {
            if (Files.notExists(path)) {
                saveDefaults(path);
                active = defaultProfiles();
                return active.size();
            }
            String text = Files.readString(path, StandardCharsets.UTF_8);
            active = parseJson(text);
            return active.size();
        } catch (IOException | RuntimeException ex) {
            Cs2CoopModels.LOGGER.warn("Failed to load {}, keeping current profiles", path, ex);
            return -1;
        }
    }

    public static void saveDefaults(Path target) throws IOException {
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        Files.writeString(target, toJson(defaultProfiles()), StandardCharsets.UTF_8);
    }

    public static String toJson(Map<String, CoopProfile> profiles) {
        var root = new JsonObject();
        root.addProperty("version", 2);
        root.addProperty("_comment",
                "Dimensions are in blocks (1 block = 16 Blockbench pixels) at scale 1.0. "
                        + "When rotateHeadWithBody=true, +Z is forward facing the entity's front.");
        var entries = new JsonObject();
        for (var entry : profiles.entrySet()) {
            CoopProfile p = entry.getValue().sanitized();
            var obj = new JsonObject();
            obj.addProperty("scale", p.scale);
            obj.addProperty("bodyWidth", p.bodyWidth);
            obj.addProperty("bodyHeight", p.bodyHeight);
            obj.addProperty("eyeHeight", p.eyeHeight);
            obj.addProperty("headMinX", p.headMinX);
            obj.addProperty("headMinY", p.headMinY);
            obj.addProperty("headMinZ", p.headMinZ);
            obj.addProperty("headMaxX", p.headMaxX);
            obj.addProperty("headMaxY", p.headMaxY);
            obj.addProperty("headMaxZ", p.headMaxZ);
            obj.addProperty("rotateHeadWithBody", p.rotateHeadWithBody);
            obj.addProperty("useCustomHitbox", p.useCustomHitbox);
            obj.addProperty("suppressSunBurn", p.suppressSunBurn);
            obj.addProperty("hideVanillaArmor", p.hideVanillaArmor);
            entries.add(entry.getKey(), obj);
        }
        root.add("profiles", entries);
        return GSON.toJson(root) + "\n";
    }

    public static Map<String, CoopProfile> parseJson(String text) {
        var merged = new LinkedHashMap<String, CoopProfile>(defaultProfiles());
        JsonElement parsed = JsonParser.parseString(text);
        if (!parsed.isJsonObject()) return Collections.unmodifiableMap(merged);
        JsonObject root = parsed.getAsJsonObject();
        JsonObject profilesObj = root.has("profiles") && root.get("profiles").isJsonObject()
                ? root.getAsJsonObject("profiles") : root;
        for (var entry : profilesObj.entrySet()) {
            String key = CoopVariant.normalize(entry.getKey());
            if (key.isEmpty() || !entry.getValue().isJsonObject()) continue;
            JsonObject o = entry.getValue().getAsJsonObject();
            CoopProfile base = merged.getOrDefault(key, defaultBiped(key));
            CoopProfile profile = new CoopProfile(
                    key,
                    getFloat(o, "scale", base.scale),
                    getFloat(o, "bodyWidth", base.bodyWidth),
                    getFloat(o, "bodyHeight", base.bodyHeight),
                    getFloat(o, "eyeHeight", base.eyeHeight),
                    getFloat(o, "headMinX", base.headMinX),
                    getFloat(o, "headMinY", base.headMinY),
                    getFloat(o, "headMinZ", base.headMinZ),
                    getFloat(o, "headMaxX", base.headMaxX),
                    getFloat(o, "headMaxY", base.headMaxY),
                    getFloat(o, "headMaxZ", base.headMaxZ),
                    getBool(o, "rotateHeadWithBody", base.rotateHeadWithBody),
                    getBool(o, "useCustomHitbox", base.useCustomHitbox),
                    getBool(o, "suppressSunBurn", base.suppressSunBurn),
                    getBool(o, "hideVanillaArmor", base.hideVanillaArmor)
            ).sanitized();
            // In-memory migration of unchanged 0.1.0 generated entries only. Never rewrite the user's file.
            boolean generated = getFloat(root, "version", 0) == 1 && o.size() == 14
                    && CoopVariant.BUILT_IN.contains(key)
                    && profile.equals(new CoopProfile(key, 1, 0.60f, 1.95f, 1.74f,
                        -0.25f, 1.45f, -0.25f, 0.25f, 1.98f, 0.25f, false, true, true, true));
            merged.put(key, generated ? base : profile);
        }
        return Collections.unmodifiableMap(merged);
    }

    private static float getFloat(JsonObject o, String key, float fallback) {
        return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isNumber()
                ? o.get(key).getAsFloat() : fallback;
    }

    private static boolean getBool(JsonObject o, String key, boolean fallback) {
        return o.has(key) && o.get(key).isJsonPrimitive() && o.get(key).getAsJsonPrimitive().isBoolean()
                ? o.get(key).getAsBoolean() : fallback;
    }

    private static float clampFinite(float value, float min, float max, float fallback) {
        if (!Float.isFinite(value)) return fallback;
        return Math.max(min, Math.min(max, value));
    }
}
