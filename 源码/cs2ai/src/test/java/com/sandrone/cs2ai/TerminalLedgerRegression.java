package com.sandrone.cs2ai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/** Real NBT and atomic replacement, without locking or mutating any user world. */
final class TerminalLedgerRegression {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    static void verify() throws Exception {
        var folder = Files.createTempDirectory(Files.createDirectories(Path.of("build")), "ledger-test-");
        var accounts = folder.resolve(TerminalProgression.STORAGE_KEY + ".dat");
        var history = folder.resolve(RaidRecords.STORAGE_KEY + ".dat");
        var pending = folder.resolve(TerminalProgression.STORAGE_KEY + ".pending");
        var id = UUID.randomUUID();
        var match = UUID.randomUUID();
        var run = UUID.randomUUID();
        var squad = List.of(new TerminalAccess.SquadMember(id, "P", false));
        try {
            var ledger = new TerminalLedger(folder);
            ledger.data.syncLegacyPoints(id, 1500);
            Files.createDirectory(accounts);
            try {
                ledger.transact(p -> p.recordExchange(id, 1500));
                throw new AssertionError("purchase succeeded without a replaceable ledger");
            } catch (TerminalLedger.Unavailable expected) {
                check(ledger.data.tickets(id) == 0 && ledger.data.exchangePoints(id) == 1500, "roll back purchase");
            }
            Files.delete(accounts);
            ledger.transact(p -> p.recordExchange(id, 1500));
            ledger.transact(p -> p.beginRun(run, squad));
            var previous = Files.readAllBytes(accounts);
            Files.delete(accounts);
            Files.createDirectory(accounts);
            ledger.data.settleRun(run, true, List.of(id), false);
            check(ledger.retry() && Files.isRegularFile(pending), "protect final settlement");
            try {
                ledger.transact(p -> p.giveTickets(id, 1));
                throw new AssertionError("pending ledger bypassed");
            } catch (TerminalLedger.Unavailable expected) {
                check(ledger.data.tickets(id) == 0, "pending ledger blocks mutations");
            }
            Files.delete(accounts);
            Files.write(accounts, previous);
            var second = new TerminalLedger(folder);
            second.refundInterrupted();
            check(second.retry() && second.data.tickets(id) == 0 && second.data.readProfile(id).normalClears == 1
                    && !Files.exists(pending), "committed outcome wins over stale escrow");

            Files.createDirectory(history);
            second.records.record(id, new RaidRecords.Result(match, "v3", 1, 7, 20, "ok", true, true,
                    true, 0, 0, 0, 1, 1, new RaidCollectibles.Tally(1, 800)));
            second.data.addExchangePoints(id, match, 800);
            check(second.retry() && Files.isRegularFile(pending), "protect paired history");
            Files.delete(history);
            var third = new TerminalLedger(folder);
            check(third.retry() && !Files.exists(pending), "complete both files on restart");
            var fourth = new TerminalLedger(folder);
            check(fourth.records.history(id).getLong("CollectionPoints") == 800 && fourth.data.exchangePoints(id) == 800
                    && !fourth.data.addExchangePoints(id, match, 800), "paired award exactly once");

            Files.createDirectory(pending);
            fourth.data.recordHardPlusClear(id, "tidal");
            check(!fourth.retry() && fourth.data.isDirty() && fourth.uncommitted(), "uncommitted award retained for retry");
            Files.delete(pending);
            check(fourth.retry() && !fourth.uncommitted() && new TerminalLedger(folder).data.readProfile(id).tidalCleared, "retry clear");
            Files.write(accounts, new byte[]{0, 1, 2});
            try {
                new TerminalLedger(folder);
                throw new AssertionError("unreadable ledger reset to empty");
            } catch (IOException expected) {
                check(Files.size(accounts) == 3, "preserve unreadable original");
            }
        } finally {
            for (var file : List.of(pending, history, accounts, folder)) Files.deleteIfExists(file);
        }
    }
}
