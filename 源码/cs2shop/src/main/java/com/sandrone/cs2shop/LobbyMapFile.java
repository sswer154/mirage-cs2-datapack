package com.sandrone.cs2shop;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sandrone.cs2shop.LobbyMaps.MapEntry;

import java.io.IOException;
import java.io.Reader;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;

/** Keep the local JSON alongside the usable maps so edits don't rewrite unrelated entries. */
record LobbyMapFile(Map<String, MapEntry> packaged, Map<String, JsonElement> local, Map<String, MapEntry> maps) {
    private static final Gson JSON = new GsonBuilder().serializeNulls().setPrettyPrinting().disableHtmlEscaping().create();

    static LobbyMapFile read(Reader input, Map<String, MapEntry> packaged, BiConsumer<String, MapEntry> validate,
                             BiConsumer<String, RuntimeException> rejected) throws IOException {
        var local = new LinkedHashMap<String, JsonElement>();
        var maps = new LinkedHashMap<>(packaged);
        var reader = new JsonReader(input);
        reader.beginObject();
        while (reader.hasNext()) {
            String key = reader.nextName();
            // Syntax errors and duplicate IDs abort the read. Saving a partial document would lose data.
            JsonElement raw = JSON.fromJson(reader, JsonElement.class);
            if (local.putIfAbsent(key, raw) != null) throw new IOException("maps.json 中地图 ID 重复 " + key);
            if (raw.isJsonNull()) {
                maps.remove(key);
                continue;
            }
            try {
                var entry = JSON.fromJson(raw, MapEntry.class);
                validate.accept(key, entry);
                maps.put(key, entry);
            } catch (RuntimeException invalid) {
                // Never expose a different packaged map under the ID of a broken local override.
                maps.remove(key);
                rejected.accept(key, invalid);
            }
        }
        reader.endObject();
        if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("maps.json 末尾有无效内容");
        return new LobbyMapFile(packaged, local, Map.copyOf(maps));
    }

    String edited(Map<String, MapEntry> next) {
        var result = new LinkedHashMap<>(local);
        var keys = new LinkedHashSet<>(maps.keySet());
        keys.addAll(next.keySet());
        for (var key : keys) {
            var entry = next.get(key);
            if (Objects.equals(maps.get(key), entry)) continue;
            if (!maps.containsKey(key) && local.containsKey(key) && !local.get(key).isJsonNull()) {
                throw new IllegalArgumentException("请先修复 maps.json 中的无效地图 " + key);
            }
            if (Objects.equals(packaged.get(key), entry)) result.remove(key);
            else result.put(key, JSON.toJsonTree(entry)); // null hides a packaged map
        }
        return JSON.toJson(result);
    }
}
