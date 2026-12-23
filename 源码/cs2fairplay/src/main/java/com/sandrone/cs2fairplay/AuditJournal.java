package com.sandrone.cs2fairplay;

import com.mojang.logging.LogUtils;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

final class AuditJournal implements AutoCloseable {
    private final BufferedWriter writer;
    private final long limit;
    private long size;
    private volatile boolean full;
    private boolean closed;

    // One ordered spool for all journals. Backpressure on saturation avoids losing evidence.
    private static final ArrayBlockingQueue<Runnable> IO = new ArrayBlockingQueue<>(8192);
    static {
        Thread.ofPlatform().daemon().name("cs2-audit-writer").start(() -> {
            for (;;) {
                try {
                    IO.take().run();
                } catch (InterruptedException ignored) {
                    // Daemon lifetime follows the JVM. close() drains each journal.
                } catch (RuntimeException e) {
                    LogUtils.getLogger().warn("CS2 audit spool failure", e);
                }
            }
        });
    }

    private static void submit(Runnable task) {
        boolean interrupted = false;
        for (;;) {
            try { IO.put(task); break; }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private void append(String row) {
        submit(() -> {
            try { writer.write(row); }
            catch (IOException e) {
                full = true;
                LogUtils.getLogger().warn("CS2 input audit write failed", e);
            }
        });
    }

    AuditJournal(Path path) throws IOException {
        this(path, AuditWire.MAX_FILE);
    }

    AuditJournal(Path path, long limit) throws IOException {
        this.limit = limit;
        Files.createDirectories(path.getParent());
        size = Files.exists(path) ? Files.size(path) : 0;
        full = size >= limit - 64;
        writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    void write(int tick, int round, String kind, String data) {
        if (closed || full) return;
        String row = tick + "\t" + round + "\t" + kind + "\t" + data + "\n";
        int bytes = row.getBytes(StandardCharsets.UTF_8).length;
        if (size + bytes > limit - 64) {
            append(tick + "\t" + round + "\tlimit\tcap\n");
            full = true;
            return;
        }
        append(row);
        size += bytes;
    }

    void flush() {
        if (closed) return;
        submit(() -> {
            try { writer.flush(); }
            catch (IOException e) {
                full = true;
                LogUtils.getLogger().warn("CS2 input audit flush failed", e);
            }
        });
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        // Upload, compare and integrity checks can read the file immediately on return.
        var drained = new CompletableFuture<Void>();
        submit(() -> {
            try { writer.close(); }
            catch (IOException e) { LogUtils.getLogger().warn("CS2 input audit close failed", e); }
            finally { drained.complete(null); }
        });
        drained.join();
    }
}
