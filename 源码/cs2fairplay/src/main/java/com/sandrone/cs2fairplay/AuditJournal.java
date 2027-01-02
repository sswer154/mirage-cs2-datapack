package com.sandrone.cs2fairplay;

import com.mojang.logging.LogUtils;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

final class AuditJournal implements AutoCloseable {
    // A slot for the close operation is reserved before opening each file. A stalled disk must
    // neither block a tick nor allow unbounded queued rows. Incomplete matches stay unsealed.
    private static final int ROWS = 16384;
    private static final int WRITERS = 1024;
    private static final Semaphore OPEN = new Semaphore(WRITERS);
    private static final Semaphore PENDING = new Semaphore(ROWS);
    private static final Semaphore BYTES = new Semaphore(8 * 1024 * 1024);
    private static final ArrayBlockingQueue<Runnable> IO = new ArrayBlockingQueue<>(ROWS + WRITERS);
    private static final Map<Path, ArrayList<CompletableFuture<Void>>> MATCHES = new HashMap<>();

    static {
        Thread.ofPlatform().daemon().name("cs2-audit-writer").start(() -> {
            for (;;) {
                try {
                    IO.take().run();
                } catch (InterruptedException ignored) {
                    // The spool is shared by all integrated server sessions in this JVM.
                } catch (Throwable error) {
                    LogUtils.getLogger().warn("CS2 audit spool failure", error);
                }
            }
        });
    }

    // Include every connection, even if it closed and reopened in the middle of the match.
    static synchronized void beginMatch(Path path) {
        if (MATCHES.putIfAbsent(path, new ArrayList<>()) != null) throw new IllegalStateException("Audit already open");
    }

    static synchronized CompletableFuture<Void> drainMatch(Path path) {
        var writes = MATCHES.remove(path);
        if (writes == null) return CompletableFuture.failedFuture(new IllegalStateException("Audit not open"));
        return CompletableFuture.allOf(writes.toArray(CompletableFuture[]::new));
    }

    private static synchronized boolean track(Path directory, CompletableFuture<Void> write) {
        var writes = MATCHES.get(directory);
        if (writes == null) return false;
        writes.removeIf(f -> f.isDone() && !f.isCompletedExceptionally());
        writes.add(write);
        return true;
    }

    static void report(Path file, Supplier<String> contents) {
        var done = new CompletableFuture<Void>();
        if (!track(file.getParent(), done)) {
            LogUtils.getLogger().warn("Refusing late report for closed CS2 audit {}", file);
            return;
        }
        if (!submit(0, () -> {
            try {
                Files.writeString(file, contents.get(), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
                done.complete(null);
            } catch (java.nio.file.FileAlreadyExistsException duplicate) {
                // A second settlement never replaces the original report.
                done.complete(null);
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
                LogUtils.getLogger().warn("Could not write CS2 audit report {}", file, failure);
            }
        })) done.completeExceptionally(new IOException("Audit report queue full"));
    }

    private static boolean submit(int bytes, Runnable task) {
        if (!PENDING.tryAcquire()) return false;
        if (!BYTES.tryAcquire(bytes)) {
            PENDING.release();
            return false;
        }
        IO.add(() -> {
            try { task.run(); }
            finally {
                BYTES.release(bytes);
                PENDING.release();
            }
        });
        return true;
    }

    @FunctionalInterface
    interface Operation { void run() throws IOException; }

    // The old connection can still have buffered writes when a new writer opens the same file.
    // Keep its reservation until the last close completes. Never hold a lock across disk I/O.
    private static final Map<Path, Usage> FILES = new HashMap<>();
    private static final class Usage {
        int writers;
        long bytes;
    }

    private static synchronized Usage retain(Path file) {
        var usage = FILES.computeIfAbsent(file, ignored -> new Usage());
        usage.writers++;
        return usage;
    }

    private void release() {
        synchronized (AuditJournal.class) {
            if (--usage.writers == 0) FILES.remove(file);
        }
        OPEN.release();
    }

    private final Path file;
    private final Usage usage;
    private final BufferedWriter writer;
    private final long limit;
    private final CompletableFuture<Void> drained = new CompletableFuture<>();
    private volatile boolean full;
    private volatile Throwable failure;
    private boolean closed;

    AuditJournal(Path path) throws IOException {
        this(path, AuditWire.MAX_FILE);
    }

    AuditJournal(Path path, long limit) throws IOException {
        this.limit = limit;
        file = path.toAbsolutePath().normalize();
        track(path.getParent(), drained);
        if (!OPEN.tryAcquire()) {
            var error = new IOException("Too many open audit journals");
            drained.completeExceptionally(error);
            throw error;
        }
        usage = retain(file);
        try {
            Files.createDirectories(path.getParent());
            long length = Files.exists(path) ? Files.size(path) : 0;
            synchronized (usage) {
                usage.bytes = Math.max(usage.bytes, length);
                full = usage.bytes > limit - 64;
            }
            writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable error) {
            release();
            drained.completeExceptionally(error);
            throw error;
        }
    }

    private void failed(Throwable error) {
        if (failure != null) return;
        failure = error;
        full = true;
        LogUtils.getLogger().warn("CS2 input audit incomplete", error);
    }

    private void enqueue(int bytes, Operation write) {
        if (!submit(bytes, () -> {
            try { write.run(); }
            catch (Throwable error) { failed(error); }
        })) failed(new IOException("Audit journal queue full"));
    }

    void write(int tick, int round, String kind, String data) {
        if (closed || full) return;
        String row = tick + "\t" + round + "\t" + kind + "\t" + data + "\n";
        int bytes = row.getBytes(StandardCharsets.UTF_8).length;
        boolean capped;
        synchronized (usage) {
            if (usage.bytes > limit - 64) {
                full = true;
                return;
            }
            capped = usage.bytes + bytes > limit - 64;
            usage.bytes = capped ? limit : usage.bytes + bytes;
        }
        if (capped) {
            enqueue(64, () -> writer.write(tick + "\t" + round + "\tlimit\tcap\n"));
            full = true;
            return;
        }
        enqueue(bytes, () -> writer.write(row));
    }

    void flush() {
        if (!closed && failure == null) enqueue(0, writer::flush);
    }

    CompletableFuture<Void> drained() { return drained; }

    @Override
    public void close() { closeThen(() -> {}); }

    void closeThen(Operation afterClose) {
        if (closed) return;
        closed = true;
        IO.add(() -> {
            try {
                writer.close();
                if (failure == null) afterClose.run();
            } catch (Throwable error) {
                failed(error);
            } finally {
                release();
                if (failure == null) drained.complete(null);
                else drained.completeExceptionally(failure);
            }
        });
    }
}
