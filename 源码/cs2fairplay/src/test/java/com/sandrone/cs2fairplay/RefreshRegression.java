package com.sandrone.cs2fairplay;

import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.util.List;

final class RefreshRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static void run() throws Exception {
        int packed = CastBoard.add(CastBoard.add(0, 7, 14), 7, 3);
        check(CastBoard.add(packed, 1, 2) == 0xf0000020, "utility count capped per slot");
        var row = new CastBoard.Row(7, "Player", 1, 0, 18, 20, 8, "tacz:ak47", packed);
        var base = new CastBoard.Frame(3, 1, 0, List.of(row));
        var bytes = Unpooled.buffer();
        try {
            for (var f : List.of(base, CastBoard.CLEAR)) {
                CastBoard.Frame.CODEC.encode(bytes, f);
                check(CastBoard.Frame.CODEC.decode(bytes).equals(f) && !bytes.isReadable(), "cast board roundtrip");
            }
            CastBoard.Frame.CODEC.encode(bytes, new CastBoard.Frame(3, 1, 0, java.util.Collections.nCopies(10, row)));
            System.out.println("10-row board payload bytes=" + bytes.readableBytes());
        } finally { bytes.release(); }
        check(!base.urgent(base) && base.urgent(null) && CastBoard.CLEAR.urgent(base), "board lifecycle");
        check(new CastBoard.Frame(3, 1, 7, List.of(row)).urgent(base), "follow");
        check(new CastBoard.Frame(3, 3, 0, List.of(row)).urgent(base), "plant");
        for (int flag : new int[]{0, CastBoard.DEAD, CastBoard.KIT, CastBoard.BOMB}) {
            var next = new CastBoard.Row(7, "Player", 1, flag, 12, 20, 6, "pistol", 0);
            check(new CastBoard.Frame(3, 1, 0, List.of(next)).urgent(base) == (flag != 0), "board throttle");
        }
        var pixels = new byte[1024];
        for (int i = 0; i < 100; i++) {
            pixels[i * 4 + 3] = -1;
            pixels[i * 4 + (i < 78 ? 0 : 2)] = 96;
        }
        check(RoundBloodDecals.blood(pixels, List.of()), "78 percent");
        pixels[0] = 0;
        check(!RoundBloodDecals.blood(pixels, List.of()), "below threshold");
        check(RoundBloodDecals.blood(pixels, List.of(pixels.clone())), "exact template");
        check(!RoundBloodDecals.blood(new byte[1024], List.of()), "transparent");
        var file = Files.createTempFile("journal-regression", ".tsv");
        try {
            var journal = new AuditJournal(file);
            try (journal) {
                for (int i = 0; i < 12000; i++) {
                    journal.write(i, 1, "sample", "复测");
                    if (i % 40 == 0) journal.flush();
                }
            }
            journal.drained().get(5, java.util.concurrent.TimeUnit.SECONDS);
            var lines = Files.readAllLines(file);
            check(lines.size() == 12000, "audit drain");
            for (int i = 0; i < lines.size(); i++) check(lines.get(i).equals(i + "\t1\tsample\t复测"), "audit order");
            var limited = new AuditJournal(file, Files.size(file) + 65);
            try (limited) {
                limited.write(5, 2, "oversize", "invalid");
                limited.write(6, 2, "duplicate", "invalid");
            }
            limited.drained().get(5, java.util.concurrent.TimeUnit.SECONDS);
            check(Files.readAllLines(file).size() == 12001 && Files.readString(file).endsWith("limit\tcap\n"), "cap");
        } finally { Files.deleteIfExists(file); }
        System.out.println("RefreshRegression passed");
    }
}
