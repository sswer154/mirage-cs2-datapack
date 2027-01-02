package com.sandrone.cs2fairplay;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class AuditArchiveRegression {
    private static final byte[] SAMPLE = "1\t1\tsession\tenter\n5\t1\tmove\t1,2,3,4,5\n8\t1\tmelee\t1\n"
            .getBytes(StandardCharsets.UTF_8);
    private static final UUID PLAYER = UUID.randomUUID();

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private record Fixture(Path path, Path anchors, AuditArchive archive) {
        static Fixture create(Path root, String match) throws IOException {
            var path = Files.createDirectory(root.resolve(match));
            var anchors = root.resolve("anchors");
            AuditIntegrity.reserve(anchors, match);
            AuditJournal.beginMatch(path);
            var archive = new AuditArchive(UUID.randomUUID(), path, anchors, true, 0);
            archive.expect(PLAYER, "Test", true);
            return new Fixture(path, anchors, archive);
        }

        Path file(String suffix) { return AuditCompare.file(path, PLAYER, "Test", suffix); }

        void state(AuditIntegrity.State expected) {
            var actual = AuditIntegrity.verify(anchors, path);
            check(actual.state() == expected, path.getFileName() + " " + actual);
        }
    }

    private static void normalUpload(Path root) throws Exception {
        var f = Fixture.create(root, "normal");
        var a = f.archive;
        var first = new AuditJournal(f.file(".server.tsv"));
        first.write(1, 1, "session", "enter");
        first.close();
        try (var second = new AuditJournal(f.file(".server.tsv"))) {
            second.write(5, 1, "move", "1,2,3,4,5");
            second.write(8, 1, "melee", "1");
        }
        try (var live = new AuditJournal(f.file(".client-received.tsv"))) {
            live.write(1, 1, "coverage", "joined");
        }
        var expected = List.of(f.file(".server.tsv"), f.file(AuditCompare.UPLOAD), f.file(".review.txt"))
                .stream().map(path -> path.getFileName().toString()).toList();
        check(AuditCompare.reviewFiles(f.path, PLAYER, "Test", true).equals(expected), "planned upload reference");
        check(AuditCompare.reviewFiles(f.path, PLAYER, "Test", false).equals(List.of(expected.getFirst())),
                "disabled upload or live evidence mixed into subject");
        AuditJournal.report(f.path.resolve(MatchReview.FILE), () -> "{}");
        var acknowledgements = new AtomicInteger();
        check(!a.advance(1, ignored -> {}), "sealed before staggered upload");
        f.state(AuditIntegrity.State.UNSEALED);
        a.accept(PLAYER, 0, SAMPLE.length, Arrays.copyOf(SAMPLE, 10), 80);
        check(!a.advance(81, ignored -> {}), "sealed during upload");
        a.accept(PLAYER, 10, SAMPLE.length, Arrays.copyOfRange(SAMPLE, 10, SAMPLE.length), 84);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!a.advance(85, id -> acknowledgements.incrementAndGet())) {
            check(System.nanoTime() < deadline, "comparison timeout");
            Thread.sleep(1);
        }
        check(acknowledgements.get() == 1 && a.completed(PLAYER), "missing or repeated acknowledgement");
        a.finish().get(5, TimeUnit.SECONDS);
        check(a.finish() == a.finish(), "repeated seal");
        check(Arrays.equals(SAMPLE, Files.readAllBytes(f.file(AuditCompare.UPLOAD))), "uploaded bytes");
        check(AuditCompare.reviewFiles(f.path, PLAYER, "Test", false).equals(expected), "archived upload reference");
        check(Files.readString(f.file(".client-received.tsv")).contains("coverage\tjoined"), "live coverage replaced");
        check(Files.readString(f.file(".review.txt")).contains("matched_motion=1"), "incomplete server journal");
        check(Files.readString(f.file(".review.txt")).contains("melee_matched=1"), "valid TaCZ melee audit");
        check(Files.readString(f.path.resolve(MatchReview.FILE)).equals("{}"), "missing report");
        f.state(AuditIntegrity.State.VERIFIED);
        a.accept(PLAYER, 0, SAMPLE.length, SAMPLE, 200);
        check(!a.mayResume(PLAYER, 200), "late admission");
        f.state(AuditIntegrity.State.VERIFIED);
        Files.writeString(f.file(AuditCompare.UPLOAD), "changed");
        f.state(AuditIntegrity.State.INVALID);
    }

    private static void staggered(Path root) throws Exception {
        var f = Fixture.create(root, "staggered");
        var a = f.archive;
        var second = UUID.randomUUID();
        a.expect(second, "Second", true);
        var acknowledged = new java.util.HashSet<UUID>();
        a.accept(PLAYER, 0, SAMPLE.length, SAMPLE, 20);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (acknowledged.isEmpty()) {
            check(!a.advance(21, acknowledged::add), "sealed before the second participant");
            check(System.nanoTime() < deadline, "first comparison timeout");
            Thread.sleep(1);
        }
        f.state(AuditIntegrity.State.UNSEALED);
        check(!a.mayResume(PLAYER, 22) && a.mayResume(second, 22), "individual receipt state");
        a.accept(second, 0, SAMPLE.length, SAMPLE, 80);
        while (!a.advance(81, acknowledged::add)) {
            check(System.nanoTime() < deadline, "second comparison timeout");
            Thread.sleep(1);
        }
        check(acknowledged.equals(java.util.Set.of(PLAYER, second)), "missing participant acknowledgement");
        a.finish().get(5, TimeUnit.SECONDS);
        f.state(AuditIntegrity.State.VERIFIED);
    }

    private static void oldReport(Path root) throws Exception {
        var path = Files.createDirectory(root.resolve("old-report"));
        var old = AuditCompare.file(path, PLAYER, "Test", ".client.tsv");
        Files.write(old, SAMPLE);
        check(AuditCompare.reviewFiles(path, PLAYER, "Test", false).equals(List.of(old.getFileName().toString())),
                "existing legacy volume must remain readable");
        check(Arrays.equals(Files.readAllBytes(old), SAMPLE), "legacy report lookup changed evidence");
    }

    private static void reconnectLimit(Path root) throws Exception {
        var file = root.resolve("reconnect.client.tsv");
        var blocker = new AuditJournal(root.resolve("blocked.tsv"));
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        blocker.closeThen(() -> {
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("reconnect test timeout");
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        var writers = new java.util.ArrayList<AuditJournal>();
        try {
            check(entered.await(2, TimeUnit.SECONDS), "writer did not block");
            for (int connection = 0; connection < 3; connection++) {
                var path = connection == 1 ? root.resolve(".").resolve(file.getFileName()) : file;
                try (var writer = new AuditJournal(path, 256)) {
                    writers.add(writer);
                    for (int i = 0; i < 8; i++) writer.write(i, 1, "session", "enter");
                }
            }
            check(Files.size(file) == 0, "queued writes already visible");
        } finally {
            release.countDown();
        }
        blocker.drained().get(5, TimeUnit.SECONDS);
        for (var writer : writers) writer.drained().get(5, TimeUnit.SECONDS);
        var rows = Files.readAllLines(file);
        check(Files.size(file) <= 256 && rows.size() == 11 && rows.getLast().equals("2\t1\tlimit\tcap"),
                "reconnect reservation must include queued rows and exactly one marker");
        check(AuditCompare.save(Files.createDirectory(root.resolve("reconnect-copy")), PLAYER, "Test",
                Files.readAllBytes(file)), "limited volume must still parse");
        Files.delete(file);
        var fresh = new AuditJournal(file, 256);
        try (fresh) { fresh.write(1, 1, "session", "enter"); }
        fresh.drained().get(5, TimeUnit.SECONDS);
        check(Files.readString(file).equals("1\t1\tsession\tenter\n"), "reservation retained after final close");
    }

    private static void delayedClose(Path root) throws Exception {
        var f = Fixture.create(root, "delayed");
        var a = f.archive;
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var pending = f.path.resolve("visibility.pending");
        var journal = new AuditJournal(pending);
        journal.write(1, 1, "session", "enter");
        try {
            journal.closeThen(() -> {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("blocking close");
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                Files.move(pending, f.path.resolve(VisibilityStudy.FILE));
            });
            check(entered.await(2, TimeUnit.SECONDS), "close never started");
            check(!journal.drained().isDone(), "close blocked the caller");
            a.accept(PLAYER, 0, SAMPLE.length, SAMPLE, 80);
            var events = new java.util.ArrayList<String>();
            java.util.function.Consumer<UUID> reply = id -> {
                check(PLAYER.equals(id), "wrong receipt recipient");
                a.sendReceipt((match, name) -> {
                    check(a.id.equals(match) && a.name.equals(name), "finish for wrong match");
                    events.add("finish");
                }, match -> {
                    check(a.id.equals(match), "ack for wrong match");
                    events.add("ack");
                });
            };
            check(!a.advance(80, reply), "upload admitted too late");
            a.disconnected(PLAYER);
            check(!a.completed(PLAYER) && !a.mayResume(PLAYER, 81), "login while save pending");
            check(a.advance(AuditArchive.WINDOW, reply), "cutoff");
            var done = a.finish();
            check(a.closing() && a.pendingReceipts() && events.isEmpty(), "premature receipt at cutoff");
            check(!a.mayResume(PLAYER, AuditArchive.WINDOW + 1), "receipt polling reopened admission");
            check(!AuditArchive.awaitShutdown(List.of(done), 5), "shutdown should time out");
            check(!done.isDone() && !Files.exists(f.file(AuditCompare.UPLOAD)), "read raced journal drain");
            f.state(AuditIntegrity.State.UNSEALED);
            release.countDown();
            check(AuditArchive.awaitShutdown(List.of(done), 5000), "late finalization");
            check(a.pendingReceipts(), "completion dropped between ticks");
            check(a.advance(AuditArchive.WINDOW + 2, reply) && !a.pendingReceipts(), "late save not collected");
            check(a.completed(PLAYER) && events.equals(List.of("finish", "ack")), "reauthorize before late ack");
            check(a.advance(AuditArchive.WINDOW + 3, reply) && events.size() == 2, "duplicate receipt");
            check(Files.isRegularFile(f.file(AuditCompare.UPLOAD)), "completed upload omitted at deadline");
            check(Files.isRegularFile(f.path.resolve(VisibilityStudy.FILE)), "missing journal rename");
            f.state(AuditIntegrity.State.VERIFIED);
        } finally {
            release.countDown();
        }
    }

    private static void failure(Path root) throws Exception {
        var f = Fixture.create(root, "failed");
        var journal = new AuditJournal(f.file(".server.tsv"));
        journal.closeThen(() -> { throw new AssertionError("simulated I/O failure"); });
        f.archive.accept(PLAYER, 0, SAMPLE.length, SAMPLE, 80);
        try {
            f.archive.finish().get(5, TimeUnit.SECONDS);
            throw new AssertionError("signed incomplete journal");
        } catch (ExecutionException expected) {
            check(expected.getCause() instanceof AssertionError, "writer error missing");
        }
        f.state(AuditIntegrity.State.UNSEALED);
        f.archive.advance(AuditArchive.WINDOW + 1, id -> { throw new AssertionError("ack for failed save"); });
        check(!f.archive.pendingReceipts() && !f.archive.completed(PLAYER), "failed save not retired");
        check(AuditArchive.bufferedBytes() == 0, "receipt leak after failed drain");
    }

    private static void limits(Path root) throws Exception {
        var f = Fixture.create(root, "limits");
        var a = f.archive;
        byte[] part = {1};
        for (int i = 0; i < 30; i++) a.accept(PLAYER, 0, 4096, part, 80);
        check(!a.mayResume(PLAYER, 200) && AuditArchive.bufferedBytes() == 0, "rapid restart");
        var retry = UUID.randomUUID();
        a.expect(retry, "Retry", true);
        for (int i = 0; i < AuditArchive.MAX_ATTEMPTS; i++) {
            a.accept(retry, 0, 200, part, 100 + i * 100);
            a.disconnected(retry);
        }
        check(!a.mayResume(retry, 500), "retry limit lost at logout");
        var malformed = UUID.randomUUID();
        a.expect(malformed, "Malformed", true);
        a.accept(malformed, 0, 100, part, 80);
        a.accept(malformed, Integer.MAX_VALUE, 100, part, 81);
        a.accept(malformed, -1, 100, part, 82);
        a.accept(malformed, 1, 102, part, 83);
        check(!a.mayResume(malformed, 100) && AuditArchive.bufferedBytes() == 0, "bad offset/total");
        var b = Fixture.create(root, "second").archive;
        var c = Fixture.create(root, "third").archive;
        for (var current : List.of(a, b, c)) {
            for (int i = 0; i <= AuditArchive.MATCH_BYTES / AuditWire.MAX_FILE; i++) {
                UUID id = UUID.randomUUID();
                current.expect(id, "Budget" + i, true);
                current.accept(id, 0, AuditWire.MAX_FILE, part, 80);
            }
            check(AuditArchive.bufferedBytes() == (current == a ? AuditArchive.MATCH_BYTES : AuditArchive.GLOBAL_BYTES),
                    "in-flight limit");
        }
        check(!a.advance(381, ignored -> {}) && AuditArchive.bufferedBytes() == AuditArchive.MATCH_BYTES, "idle timeout");
        for (var current : List.of(a, b, c)) current.finish().get(5, TimeUnit.SECONDS);
        check(AuditArchive.bufferedBytes() == 0, "unfinished buffers retained");
        f.state(AuditIntegrity.State.VERIFIED);
    }

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("cs2-audit-regression-");
        try {
            failure(root);
            normalUpload(root);
            oldReport(root);
            reconnectLimit(root);
            staggered(root);
            delayedClose(root);
            limits(root);
            System.out.println("AuditArchiveRegression passed");
        } finally {
            try (var entries = Files.walk(root)) {
                for (var item : entries.sorted(Comparator.reverseOrder()).toList()) Files.delete(item);
            }
        }
    }
}
