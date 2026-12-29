package com.sandrone.cs2pve.hunt;

import com.sandrone.cs2coopmodels.Cs2CoopModels;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.IOUtilities;

/** Temporary physical shutters. No fill commands, persistent chunk forcing or writes outside the declared air. */
public final class HuntGates {
    // Only dimensions with outstanding gate removals participate in save callbacks.
    private static final Map<ServerLevel, Journal> retiring = new WeakHashMap<>();
    private record Gate(String stage, boolean entry, BlockPos min, BlockPos max) {}
    record Change(BlockState original, BlockState placed, BlockState previousGate) {
        Change(BlockState original, BlockState placed) { this(original, placed, null); }
    }

    // A separate SavedData file in each dimension. Only persist the two air variants
    // and the exact shutter and barricade states we own, never arbitrary block NBT.
    static final class Journal extends SavedData {
        static final String KEY = "cs2hunt_gates";
        static final Factory<Journal> FACTORY = new Factory<>(Journal::new, Journal::load);
        final Map<BlockPos, Change> pending = new LinkedHashMap<>();

        final Map<ChunkPos, Map<BlockPos, Change>> restored = new LinkedHashMap<>();
        boolean compact;

        static Journal load(CompoundTag root, HolderLookup.Provider registries) {
            var journal = new Journal();
            if (!(root.get("cells") instanceof ListTag rows)
                    || !rows.isEmpty() && rows.getElementType() != Tag.TAG_COMPOUND)
                throw new IllegalStateException("Unreadable hunt gate journal");
            for (Tag row : root.getList("cells", Tag.TAG_COMPOUND)) {
                var cell = (CompoundTag) row;
                Block block = material(cell.getString("placed"));
                Block previous = block == Blocks.NETHERRACK ? material(cell.getString("previousGate")) : null;
                if (block == null || !cell.contains("pos", Tag.TAG_LONG) || !cell.contains("cave", Tag.TAG_BYTE)
                        || journal.pending.containsKey(BlockPos.of(cell.getLong("pos")))
                        || cell.contains("previousGate") && (previous == null || previous == Blocks.NETHERRACK))
                    throw new IllegalStateException("Invalid hunt gate recovery cell");
                var air = cell.getBoolean("cave") ? Blocks.CAVE_AIR : Blocks.AIR;
                journal.pending.put(BlockPos.of(cell.getLong("pos")),
                        new Change(air.defaultBlockState(), block.defaultBlockState(),
                                previous == null || previous == Blocks.NETHERRACK ? null : previous.defaultBlockState()));
            }
            return journal;
        }

        private static Block material(String id) {
            return switch (id) {
                case "gray" -> Blocks.GRAY_CONCRETE;
                case "yellow" -> Blocks.YELLOW_CONCRETE;
                case "light" -> Blocks.SHROOMLIGHT;
                case "barricade" -> Blocks.NETHERRACK;
                default -> null;
            };
        }

        private static String key(BlockState state) {
            if (state.is(Blocks.GRAY_CONCRETE)) return "gray";
            if (state.is(Blocks.YELLOW_CONCRETE)) return "yellow";
            if (state.is(Blocks.SHROOMLIGHT)) return "light";
            if (state.is(Blocks.NETHERRACK)) return "barricade";
            throw new IllegalArgumentException("Unsupported temporary block " + state);
        }

        @Override
        public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
            var rows = new ListTag();
            pending.forEach((pos, change) -> {
                var row = new CompoundTag();
                row.putLong("pos", pos.asLong());
                row.putBoolean("cave", change.original().is(Blocks.CAVE_AIR));
                row.putString("placed", key(change.placed()));
                if (change.previousGate() != null) row.putString("previousGate", key(change.previousGate()));
                rows.add(row);
            });
            root.put("cells", rows);
            return root;
        }

        @Override public void save(File file, HolderLookup.Provider registries) {
            if (!isDirty()) return;
            var root = new CompoundTag();
            root.put("data", save(new CompoundTag(), registries));
            NbtUtils.addCurrentDataVersion(root);
            try {
                IOUtilities.writeNbtCompressed(root, file.toPath());
                if (!root.equals(NbtIo.readCompressed(file.toPath(), NbtAccounter.unlimitedHeap())))
                    throw new IOException("Journal read-back mismatch");
                setDirty(false);
                compact = false;
            } catch (IOException failure) {
                throw new UncheckedIOException("Hunt gate journal was not committed", failure);
            }
        }

        void checkpoint(ServerLevel level) {
            setDirty();
            try {
                save(path(level).toFile(), level.registryAccess());
            } finally {
                // Explicit retries only. A read-only disk must not break vanilla autosaves.
                setDirty(false);
            }
        }

        void prepare(Map<BlockPos, Change> writes, Runnable commit) {
            var old = new LinkedHashMap<>(pending);
            pending.putAll(writes);
            try {
                commit.run();
            } catch (RuntimeException failure) {
                pending.clear();
                pending.putAll(old);
                throw failure;
            }
            for (var pos : writes.keySet()) {
                var chunk = new ChunkPos(pos);
                var stale = restored.get(chunk);
                if (stale != null && stale.remove(pos) != null && stale.isEmpty()) restored.remove(chunk);
            }
        }

        void restored(BlockPos pos) {
            var change = pending.get(pos);
            if (change != null) restored.computeIfAbsent(new ChunkPos(pos), k -> new LinkedHashMap<>()).put(pos, change);
        }

        void saving(ChunkPos chunk, CompletableFuture<Void> written, java.util.concurrent.Executor main) {
            var cells = restored.get(chunk);
            if (cells == null || cells.isEmpty()) return;
            var snapshot = Map.copyOf(cells);
            // A failed or still queued write never reaches this callback. Always
            // process on the server thread, including late saves of an older run.
            written.thenRunAsync(() -> {
                var live = restored.get(chunk);
                if (live == null) return;
                snapshot.forEach((pos, change) -> {
                    if (live.get(pos) == change && pending.get(pos) == change) {
                        live.remove(pos);
                        pending.remove(pos);
                        compact = true;
                    }
                });
                if (live.isEmpty()) restored.remove(chunk);
            }, main);
        }
    }

    private static Path path(ServerLevel level) {
        return DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT))
                .resolve("data").resolve(Journal.KEY + ".dat");
    }

    private static Journal journal(ServerLevel level) {
        var storage = level.getDataStorage();
        var journal = storage.get(Journal.FACTORY, Journal.KEY);
        if (journal != null) return journal;
        if (!Files.notExists(path(level), java.nio.file.LinkOption.NOFOLLOW_LINKS)) throw new IllegalStateException("Cannot read existing hunt gate journal");
        journal = new Journal();
        storage.set(Journal.KEY, journal);
        return journal;
    }

    public static void saving(ServerLevel level, ChunkPos chunk, CompletableFuture<Void> written) {
        if (!level.getServer().isSameThread()) return;
        var journal = retiring.get(level);
        if (journal != null) journal.saving(chunk, written, level.getServer());
    }

    static void compact(MinecraftServer server) {
        if (retiring.isEmpty() || server.getTickCount() % 40 != 0) return;
        retiring.entrySet().removeIf(entry -> {
            var level = entry.getKey();
            var journal = entry.getValue();
            if (level.getServer() != server) return true;
            if (journal.compact) {
                try {
                    journal.checkpoint(level);
                } catch (RuntimeException error) {
                    if (server.getTickCount() % 1200 == 0)
                        Cs2CoopModels.LOGGER.error("[cs2hunt] Gate journal compaction pending", error);
                    return false;
                }
            }
            return journal.restored.isEmpty();
        });
    }

    private static void retire(ServerLevel level, Journal journal, BlockPos pos) {
        retiring.put(level, journal);
        journal.restored(pos);
        // Includes an interrupted install whose cell was already air on startup.
        level.getChunk(pos).setUnsaved(true);
    }

    static void recover(MinecraftServer server) {
        retiring.clear();
        for (ServerLevel level : server.getAllLevels()) {
            var journal = level.getDataStorage().get(Journal.FACTORY, Journal.KEY);
            if (journal == null || journal.pending.isEmpty()) continue;
            int total = journal.pending.size();
            // Chunks save independently. Accept an older shutter only if every handoff cell
            // in that chunk still shows its shutter. A lone replacement is an external edit.
            var priorChunks = new LinkedHashMap<ChunkPos, Boolean>();
            var unreadable = new HashSet<ChunkPos>();
            for (var entry : journal.pending.entrySet()) {
                var previous = entry.getValue().previousGate();
                if (previous == null) continue;
                var pos = entry.getKey();
                var chunk = new ChunkPos(pos);
                try {
                    boolean matches = level.isInWorldBounds(pos) && level.getBlockState(pos).equals(previous);
                    priorChunks.merge(chunk, matches, Boolean::logicalAnd);
                } catch (RuntimeException e) {
                    unreadable.add(chunk);
                    Cs2CoopModels.LOGGER.error("[cs2hunt] Cannot check previous shutter at {}", pos, e);
                }
            }
            for (var pos : List.copyOf(journal.pending.keySet())) {
                try {
                    var change = journal.pending.get(pos);
                    var chunk = new ChunkPos(pos);
                    if (unreadable.contains(chunk)) continue;
                    restoreCell(level, pos, change, Boolean.TRUE.equals(priorChunks.get(chunk)));
                    retire(level, journal, pos);
                } catch (RuntimeException e) {
                    Cs2CoopModels.LOGGER.error("[cs2hunt] Gate recovery pending at {} {}", level.dimension(), pos, e);
                }
            }
            int awaiting = journal.restored.values().stream().mapToInt(Map::size).sum();
            Cs2CoopModels.LOGGER.info("[cs2hunt] Gate recovery in {}: {} checked, {} waiting for chunk writes, {} unresolved",
                    level.dimension(), total, awaiting, journal.pending.size() - awaiting);
        }
    }

    private final ServerLevel level;
    private int deferred;
    private final List<Gate> gates = new ArrayList<>();
    private final Map<BlockPos, Change> changes = new LinkedHashMap<>();

    HuntGates(ServerLevel level, HuntMapDef map, BlockPos anchor) {
        this.level = level;
        for (var stage : map.stages()) {
            for (var box : stage.gates()) add(stage.id(), false, box, map.anchorOrigin(), anchor);
            for (var box : stage.entryGates()) add(stage.id(), true, box, map.anchorOrigin(), anchor);
        }
    }

    private void add(String id, boolean entry, HuntMapDef.Box box, HuntMapDef.Vec3i origin, BlockPos anchor) {
        var min = box.min().sub(origin);
        var max = box.max().sub(origin);
        gates.add(new Gate(id, entry, anchor.offset(min.x(), min.y(), min.z()),
                anchor.offset(max.x(), max.y(), max.z())));
    }

    static String check(ServerLevel level, HuntMapDef map, BlockPos anchor) {
        return new HuntGates(level, map, anchor).validate(null);
    }

    private boolean loaded(BlockPos pos) {
        if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        if (!level.isLoaded(pos)) level.getChunk(pos);
        return level.isLoaded(pos);
    }

    private String validate(HuntRoute route) {
        for (Gate gate : gates) {
            if (route != null && route.cleared(gate.stage())) continue;
            AABB area = AABB.encapsulatingFullBlocks(gate.min(), gate.max());
            if (level.players().stream().anyMatch(p -> !p.isSpectator() && area.intersects(p.getBoundingBox()))) {
                return gate.stage() + " 的闸门区域内有玩家";
            }
            for (var pos : BlockPos.betweenClosed(gate.min(), gate.max())) {
                if (!loaded(pos)) return "闸门超界或区块不可用 " + pos.toShortString();
                var state = level.getBlockState(pos);
                Change old = changes.get(pos);
                if (old != null && old.placed().equals(state)) continue;
                if (!(state.is(Blocks.AIR) || state.is(Blocks.CAVE_AIR)) || level.getBlockEntity(pos) != null) {
                    return gate.stage() + " 的闸门位置非空气 " + pos.toShortString();
                }
            }
        }
        return null;
    }

    /** Preflight *all* slabs before the first write. Called on start, jump and retry only. */
    void install(HuntRoute route) {
        String error = validate(route);
        if (error != null) throw new IllegalStateException(error);
        var writes = new LinkedHashMap<BlockPos, Change>();
        for (Gate gate : gates) {
            if (route.cleared(gate.stage())) {
                open(gate);
                continue;
            }
            for (var cursor : BlockPos.betweenClosed(gate.min(), gate.max())) {
                BlockPos pos = cursor.immutable();
                var old = level.getBlockState(pos);
                var change = changes.get(pos);
                if (change != null && old.equals(change.placed())) continue;
                var block = pos.getY() == gate.min().getY() + 1 ? Blocks.YELLOW_CONCRETE : Blocks.GRAY_CONCRETE;
                boolean edge = gate.min().getX() == gate.max().getX()
                        ? pos.getZ() == gate.min().getZ() || pos.getZ() == gate.max().getZ()
                        : pos.getX() == gate.min().getX() || pos.getX() == gate.max().getX();
                if (edge && pos.getY() == gate.max().getY()) block = Blocks.SHROOMLIGHT;
                var placed = block.defaultBlockState();
                writes.put(pos, new Change(old, placed));
            }
        }
        apply(writes);
    }

    void placeBarricade(String entryStage, Iterable<BlockPos> cells, Map<BlockPos, BlockState> snapshot) {
        var writes = new LinkedHashMap<BlockPos, Change>();
        var wall = Blocks.NETHERRACK.defaultBlockState();
        var entries = gates.stream().filter(g -> g.entry() && g.stage().equals(entryStage))
                .map(g -> AABB.encapsulatingFullBlocks(g.min(), g.max())).toList();
        for (var cursor : cells) {
            var pos = cursor.immutable();
            var state = level.getBlockState(pos);
            var gate = changes.get(pos);
            if (gate != null && state.equals(gate.placed()) && !state.is(Blocks.NETHERRACK)
                    && entries.stream().anyMatch(box -> box.contains(pos.getX(), pos.getY(), pos.getZ()))) {
                writes.put(pos, new Change(gate.original(), wall, state));
            } else if ((state.is(Blocks.AIR) || state.is(Blocks.CAVE_AIR)) && level.getBlockEntity(pos) == null) {
                writes.put(pos, new Change(state, wall));
            }
        }
        apply(writes);
        writes.forEach((pos, change) -> snapshot.put(pos, change.original()));
    }

    void restoreBarricade(Map<BlockPos, BlockState> snapshot) {
        for (var pos : snapshot.keySet()) {
            var change = changes.get(pos);
            if (change != null && change.placed().is(Blocks.NETHERRACK)) restore(pos);
        }
        snapshot.clear();
    }

    private void apply(Map<BlockPos, Change> writes) {
        if (writes.isEmpty()) return;
        var journal = journal(level);
        // Persist the complete plan once, before a single chunk can save a newly closed gate.
        // A crash during installation leaves air in the untouched cells, which recovery ignores.
        journal.prepare(writes, () -> journal.checkpoint(level));
        for (var entry : writes.entrySet()) {
            var pos = entry.getKey();
            var placed = entry.getValue().placed();
            if (!level.setBlock(pos, placed, Block.UPDATE_CLIENTS) || !level.getBlockState(pos).equals(placed)) {
                throw new IllegalStateException("闸门放置失败 " + pos.toShortString());
            }
            changes.put(pos, entry.getValue());
        }
    }

    void release(String stage, boolean entry) {
        for (Gate gate : gates) {
            if (gate.stage().equals(stage) && gate.entry() == entry) open(gate);
        }
    }

    private void open(Gate gate) {
        for (var pos : BlockPos.betweenClosed(gate.min(), gate.max())) {
            var change = changes.get(pos);
            if (change != null && !change.placed().is(Blocks.NETHERRACK)) restore(pos.immutable());
        }
    }

    private void restore(BlockPos pos) {
        Change change = changes.get(pos);
        if (change == null) return;
        // Requesting a remote chunk while the server is unloading it can reactivate a stale
        // unload task. Leave its write-ahead record intact for normal startup recovery.
        if (!level.getServer().isRunning() && (!level.isLoaded(pos)
                || level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null)) {
            changes.remove(pos);
            deferred++;
            return;
        }
        restoreCell(level, pos, change, false);
        retire(level, journal(level), pos);
        changes.remove(pos);
    }

    private static void restoreCell(ServerLevel level, BlockPos pos, Change change, boolean allowPreviousGate) {
        if (!level.isInWorldBounds(pos)) throw new IllegalStateException("闸门超界 " + pos.toShortString());
        // Gates can be several hundred blocks behind the last player by now.
        if (!level.isLoaded(pos)) level.getChunk(pos);
        var current = level.getBlockState(pos);
        // On disk the chunk can still contain the closed gate from before the handoff.
        if ((current.equals(change.placed()) || (allowPreviousGate && current.equals(change.previousGate())))
                && (!level.setBlock(pos, change.original(), Block.UPDATE_CLIENTS)
                || !level.getBlockState(pos).equals(change.original()))) {
            throw new IllegalStateException("闸门复原失败 " + pos.toShortString());
        }
    }

    void clear() {
        for (var pos : List.copyOf(changes.keySet())) {
            try {
                restore(pos);
            } catch (RuntimeException e) {
                Cs2CoopModels.LOGGER.error("[cs2hunt] Unable to restore gate at {}", pos, e);
            }
        }
        if (deferred > 0) {
            Cs2CoopModels.LOGGER.info("[cs2hunt] Deferred {} unloaded gate cells in {} until startup",
                    deferred, level.dimension());
            deferred = 0;
        }
    }
}
