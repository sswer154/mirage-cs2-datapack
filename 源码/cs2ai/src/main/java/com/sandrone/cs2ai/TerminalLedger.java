package com.sandrone.cs2ai;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/**
 * The server thread owns both ledgers. Purchases and starts can fail before they take
 * effect. Earned rewards and final outcomes cannot be undone, so commit their snapshot
 * to a redo file first, then install it in the ordinary world-local SavedData files.
 * A surviving redo file is always authoritative. No later purchase can bypass it.
 */
final class TerminalLedger {
    static final String UNAVAILABLE = "门票记录暂不可用，请稍后重试";
    private static final org.slf4j.Logger LOG = LogUtils.getLogger();
    private static TerminalLedger current;
    private record Clear(UUID player, String source) {}
    private static final Set<Clear> deferredClears = new HashSet<>();

    static final class Unavailable extends IllegalStateException {
        Unavailable(Throwable cause) { super(UNAVAILABLE, cause); }
    }

    private MinecraftServer owner;
    private final Path accountsFile, historyFile, journalFile;
    final TerminalProgression data;
    final RaidRecords records;
    private CompoundTag pending;
    private boolean warned, uncommitted;

    static void register(IEventBus bus) {
        bus.addListener((ServerStartedEvent event) -> recover(event.getServer()));
        bus.addListener((ServerTickEvent.Post event) -> {
            if (event.getServer().getTickCount() % 100 == 0) recover(event.getServer());
        });
        bus.addListener((ServerStoppingEvent event) -> recover(event.getServer()));
        bus.addListener((ServerStoppedEvent event) -> {
            current = null;
            deferredClears.clear();
            TerminalAccess.registerCampaignProvider(null);
        });
    }

    // A temporary read failure may occur before a profile is available at all.
    // A set keeps repeated victory notifications from replaying the same unlock.
    static void deferClear(UUID player, String source) {
        deferredClears.add(new Clear(player, source));
    }

    private static void recover(MinecraftServer server) {
        try {
            var ledger = get(server);
            for (var clear : deferredClears) ledger.data.recordHardPlusClear(clear.player, clear.source);
            deferredClears.clear();
            ledger.retry();
        } catch (Unavailable failure) {
            if (server.getTickCount() % 1200 == 0)
                LOG.error("[cs2terminal] ledger unavailable, refusing to initialize empty balances", failure);
        }
    }

    static TerminalLedger get(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Terminal transactions require the server thread");
        if (current != null && current.owner == server) return current;
        try {
            var folder = server.getWorldPath(LevelResource.ROOT).resolve("data");
            var ledger = new TerminalLedger(folder);
            ledger.owner = server;
            var storage = server.overworld().getDataStorage();
            storage.set(TerminalProgression.STORAGE_KEY, ledger.data);
            storage.set(RaidRecords.STORAGE_KEY, ledger.records);
            current = ledger;
            ledger.refundInterrupted();
            return ledger;
        } catch (IOException | RuntimeException failure) {
            throw new Unavailable(failure);
        }
    }

    TerminalLedger(Path folder) throws IOException {
        accountsFile = folder.resolve(TerminalProgression.STORAGE_KEY + ".dat");
        historyFile = folder.resolve(RaidRecords.STORAGE_KEY + ".dat");
        journalFile = folder.resolve(TerminalProgression.STORAGE_KEY + ".pending");
        pending = read(journalFile);
        var accounts = pending == null ? read(accountsFile) : pending.getCompound("Progression");
        if (pending != null && pending.contains("History") && !pending.contains("History", Tag.TAG_COMPOUND))
            throw new IOException("Invalid Terminal history journal");
        var history = pending != null && pending.contains("History") ? pending.getCompound("History") : read(historyFile);
        data = accounts == null ? new TerminalProgression() : TerminalProgression.load(accounts);
        records = history == null ? new RaidRecords() : RaidRecords.load(history);
        data.ledger = records.ledger = this;
    }

    void refundInterrupted() {
        var refunds = data.refundAllEscrows();
        if (refunds.isEmpty()) return;
        if (retry()) LOG.info("[cs2terminal] refunded {} interrupted run(s) across {} player(s)", refunds.size(),
                refunds.stream().mapToInt(r -> r.refundedMembers().size()).sum());
    }

    private static CompoundTag read(Path path) throws IOException {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
        var root = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
        if (!root.contains("data", Tag.TAG_COMPOUND)) throw new IOException("Missing SavedData payload in " + path);
        return root.getCompound("data");
    }

    // Verify the temporary file before the atomic move, so a failed check can never
    // roll back a purchase whose replacement is already visible on disk.
    private static void write(Path path, CompoundTag payload) throws IOException {
        var root = new CompoundTag();
        root.put("data", payload);
        Files.createDirectories(path.getParent());
        var temp = Files.createTempFile(path.getParent(), path.getFileName().toString(), ".tmp");
        try {
            NbtIo.writeCompressed(NbtUtils.addCurrentDataVersion(root), temp);
            try (var file = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                file.force(true);
            }
            if (!payload.equals(read(temp))) throw new IOException("Could not verify " + path);
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException failure) {
            try { Files.deleteIfExists(temp); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    // Reversible, player-initiated operations. A failed replacement must not leave
    // even a delayed vanilla save capable of committing the rejected mutation.
    <T> T transact(Function<TerminalProgression, T> change) {
        if (uncommitted || records.isDirty()) {
            if (!retry() || pending != null) throw new Unavailable(null);
        } else if (pending != null && !install()) throw new Unavailable(null);
        var before = data.save(new CompoundTag(), null);
        boolean dirty = data.isDirty();
        T result;
        try {
            result = change.apply(data);
        } catch (RuntimeException failure) {
            data.restore(before, dirty);
            throw failure;
        }
        if (data.isDirty()) {
            try {
                write(accountsFile, data.save(new CompoundTag(), null));
                data.setDirty(false);
            } catch (IOException | RuntimeException failure) {
                data.restore(before, dirty);
                LOG.error("[cs2terminal] rejected transaction, balances unchanged", failure);
                throw new Unavailable(failure);
            }
        }
        return result;
    }

    boolean uncommitted() { return uncommitted; }

    // Dirty means not yet durable. Pending means durable, but not yet installed in
    // both original files. A later reward includes any history still pending.
    boolean retry() {
        if (data.isDirty() || records.isDirty()) {
            try {
                var next = new CompoundTag();
                next.put("Progression", data.save(new CompoundTag(), null));
                if (records.isDirty() || (pending != null && pending.contains("History")))
                    next.put("History", records.save(new CompoundTag(), null));
                write(journalFile, next);
                pending = next;
                uncommitted = false;
                data.setDirty(false);
                records.setDirty(false);
            } catch (IOException | RuntimeException failure) {
                uncommitted = true;
                warn("cannot persist earned rewards, will retry", failure);
                return false;
            }
        }
        install();
        return true;
    }

    private boolean install() {
        if (pending == null) return true;
        try {
            write(accountsFile, pending.getCompound("Progression"));
            if (pending.contains("History")) write(historyFile, pending.getCompound("History"));
            Files.deleteIfExists(journalFile);
            pending = null;
            warned = false;
            return true;
        } catch (IOException | RuntimeException failure) {
            warn("committed to recovery file, will retry installation", failure);
            return false;
        }
    }

    private void warn(String message, Exception failure) {
        if (!warned) LOG.error("[cs2terminal] " + message, failure);
        warned = true;
    }
}
