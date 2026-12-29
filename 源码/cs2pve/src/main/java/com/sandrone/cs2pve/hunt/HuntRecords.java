package com.sandrone.cs2pve.hunt;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** The pending file is a FIFO. Retire its head before applying a later run to the same row. */
public final class HuntRecords {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final TypeToken<Map<String, RecordEntry>> ROWS = new TypeToken<>() {};
    private static final TypeToken<Map<UUID, Clear>> QUEUE = new TypeToken<>() {};
    private static final Store STORE = new Store(Path.of("config", "cs2", "hunt-records.json"));
    private static boolean retry;

    public record RecordEntry(String mapId, String difficulty, String rank, int bestScore,
                              int bestTimeSeconds, int clears, String bestMvp, UUID lastRun) {
        public RecordEntry(String mapId, String difficulty, String rank, int score, int time, int clears, String mvp) {
            this(mapId, difficulty, rank, score, time, clears, mvp, null);
        }
    }

    record Clear(String mapId, String difficulty, String rank, int score, int seconds, String mvp) {
        String key() { return mapId + ":" + difficulty; }

        boolean valid() {
            return mapId != null && !mapId.isBlank() && difficulty != null && !difficulty.isBlank()
                    && rank != null && !rank.isBlank() && score >= 0 && seconds > 0 && mvp != null;
        }

        RecordEntry merge(RecordEntry old, UUID id) {
            boolean better = old == null || score > old.bestScore;
            return new RecordEntry(mapId, difficulty, better ? rank : old.rank, better ? score : old.bestScore,
                    old == null ? seconds : Math.min(seconds, old.bestTimeSeconds),
                    old == null ? 1 : Math.incrementExact(old.clears), better ? mvp : old.bestMvp, id);
        }
    }

    static final class Store {
        final Path file, pending, backup;
        private final Map<UUID, Clear> staged = new LinkedHashMap<>();

        Store(Path file) {
            this.file = file;
            this.pending = file.resolveSibling(file.getFileName() + ".pending");
            this.backup = file.resolveSibling(file.getFileName() + ".bak");
        }

        private static <T> T parse(String json, TypeToken<T> type) throws IOException {
            try (var reader = new JsonReader(new StringReader(json))) {
                reader.setLenient(false);
                var data = GSON.getAdapter(type).read(reader);
                if (data == null || reader.peek() != JsonToken.END_DOCUMENT)
                    throw new IOException("Invalid hunt record file");
                return data;
            }
        }

        private static <K,V> Map<K,V> read(Path path, TypeToken<Map<K,V>> type) throws IOException {
            try {
                return parse(Files.readString(path, StandardCharsets.UTF_8), type);
            } catch (NoSuchFileException absent) {
                if (!Files.notExists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw absent;
                return new LinkedHashMap<>();
            }
        }

        private static <T> void replace(Path path, T contents, TypeToken<T> type) throws IOException {
            var temp = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
            try {
                try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                    var bytes = ByteBuffer.wrap(GSON.toJson(contents, type.getType()).getBytes(StandardCharsets.UTF_8));
                    while (bytes.hasRemaining()) channel.write(bytes);
                    channel.force(true);
                }
                if (!contents.equals(parse(Files.readString(temp), type)))
                    throw new IOException("Hunt record verification failed");
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        }

        Map<String, RecordEntry> rows() throws IOException {
            var rows = read(file, ROWS);
            if (rows.isEmpty() && !Files.notExists(backup) && !read(backup, ROWS).isEmpty())
                throw new IOException("Missing hunt records with an existing backup");
            for (var e : rows.entrySet()) {
                var r = e.getValue();
                if (r == null || r.clears < 1 || !e.getKey().equals(r.mapId + ":" + r.difficulty)
                        || !new Clear(r.mapId, r.difficulty, r.rank, r.bestScore, r.bestTimeSeconds, r.bestMvp).valid())
                    throw new IOException("Invalid hunt record " + e.getKey());
            }
            return rows;
        }

        void stage(UUID id, Clear clear) {
            if (!clear.valid()) throw new IllegalArgumentException("Invalid hunt result");
            staged.putIfAbsent(id, clear);
        }

        void flush() throws IOException {
            var queue = read(pending, QUEUE);
            for (var e : queue.entrySet()) {
                if (e.getKey() == null || e.getValue() == null || !e.getValue().valid())
                    throw new IOException("Invalid pending hunt result");
            }
            if (!staged.isEmpty()) {
                Files.createDirectories(file.getParent());
                staged.forEach(queue::putIfAbsent);
                replace(pending, queue, QUEUE);
                staged.clear();
            }
            while (!queue.isEmpty()) {
                var head = queue.entrySet().iterator().next();
                var id = head.getKey();
                var clear = head.getValue();
                var rows = rows();
                var old = rows.get(clear.key());
                if (old == null || !id.equals(old.lastRun)) {
                    if (Files.exists(file)) replace(backup, rows, ROWS);
                    // Leave a concurrent repair intact and retry against the new data.
                    if (!rows.equals(rows())) throw new IOException("Hunt records changed during save");
                    rows.put(clear.key(), clear.merge(old, id));
                    replace(file, rows, ROWS);
                }
                queue.remove(id);
                if (queue.isEmpty()) Files.delete(pending);
                else replace(pending, queue, QUEUE);
            }
        }
    }

    public static synchronized void recordClear(String mapId, HuntDifficulty diff,
                                                HuntGrading.Result result, String mvpName) {
        recordClear(UUID.randomUUID(), mapId, diff, result, mvpName);
    }

    static synchronized void recordClear(UUID run, String mapId, HuntDifficulty diff,
                                         HuntGrading.Result result, String mvpName) {
        STORE.stage(run, new Clear(mapId, diff.id, result.rank().label, result.score(),
                result.elapsedSeconds(), mvpName == null ? "" : mvpName));
        recover();
    }

    static synchronized void recover() {
        try {
            STORE.flush();
            retry = false;
        } catch (IOException | RuntimeException failure) {
            if (!retry) Cs2CoopModels.LOGGER.error("[cs2hunt] Results pending, keeping original records", failure);
            retry = true;
        }
    }

    static void retry(int tick) {
        if (retry && tick % 1200 == 0) recover();
    }

    public static synchronized Map<String, RecordEntry> all() {
        try {
            return readForDisplay();
        } catch (IllegalStateException unavailable) {
            // Preserve the legacy read-only API without publishing an empty writable cache.
            return Map.of();
        }
    }

    static synchronized Map<String, RecordEntry> readForDisplay() {
        if (retry) recover();
        try {
            return Map.copyOf(STORE.rows());
        } catch (IOException | RuntimeException failure) {
            Cs2CoopModels.LOGGER.warn("[cs2hunt] Cannot read hunt records", failure);
            throw new IllegalStateException("Hunt records unavailable", failure);
        }
    }

    private HuntRecords() {}
}
