package com.sandrone.cs2pve.hunt;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Persistent best-clear records stored under config/cs2/hunt-records.json. */
public final class HuntRecords {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type MAP_TYPE = new TypeToken<Map<String, RecordEntry>>() {}.getType();
    private static final Path FILE = Path.of("config", "cs2", "hunt-records.json");

    public record RecordEntry(String mapId, String difficulty, String rank, int bestScore,
                              int bestTimeSeconds, int clears, String bestMvp) {}

    private static final Map<String, RecordEntry> CACHE = new LinkedHashMap<>();
    private static boolean loaded;

    private static void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        if (!Files.exists(FILE)) return;
        try {
            String json = Files.readString(FILE, StandardCharsets.UTF_8);
            Map<String, RecordEntry> data = GSON.fromJson(json, MAP_TYPE);
            if (data != null) CACHE.putAll(data);
        } catch (IOException | RuntimeException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to load hunt-records.json", e);
        }
    }

    public static synchronized void recordClear(String mapId, HuntDifficulty diff,
                                                HuntGrading.Result result, String mvpName) {
        ensureLoaded();
        String key = mapId + ":" + diff.id;
        RecordEntry prev = CACHE.get(key);
        if (prev == null) {
            CACHE.put(key, new RecordEntry(mapId, diff.id, result.rank().label, result.score(),
                    result.elapsedSeconds(), 1, mvpName == null ? "" : mvpName));
        } else {
            boolean better = result.score() > prev.bestScore();
            CACHE.put(key, new RecordEntry(
                    mapId,
                    diff.id,
                    better ? result.rank().label : prev.rank(),
                    Math.max(prev.bestScore(), result.score()),
                    Math.min(prev.bestTimeSeconds(), result.elapsedSeconds()),
                    prev.clears() + 1,
                    better ? (mvpName == null ? "" : mvpName) : prev.bestMvp()));
        }
        save();
    }

    public static synchronized Map<String, RecordEntry> all() {
        ensureLoaded();
        return Map.copyOf(CACHE);
    }

    private static void save() {
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(CACHE), StandardCharsets.UTF_8);
        } catch (IOException e) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Failed to save hunt-records.json", e);
        }
    }

    private HuntRecords() {}
}
