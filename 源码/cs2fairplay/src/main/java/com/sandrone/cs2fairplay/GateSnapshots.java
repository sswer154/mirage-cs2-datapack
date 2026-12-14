package com.sandrone.cs2fairplay;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.IOUtilities;

/** One write-ahead journal per world. Opened gates stay in the journal until the
 * restored chunks are durable, including across a crash during a partial unlock. */
final class GateSnapshots extends SavedData {
    private static final String NAME = "cs2_challenge_gates";
    private static final Factory<GateSnapshots> FACTORY = new Factory<>(GateSnapshots::new, GateSnapshots::load);
    private static final String AIR = "minecraft:air";
    private static final String CAVE_AIR = "minecraft:cave_air";

    private record Cell(ResourceLocation dimension, BlockPos pos) {}

    @FunctionalInterface
    interface EntryConsumer {
        void accept(ResourceLocation dimension, BlockPos pos, String original) throws IOException;
    }

    // The two allowed block states have no properties. Never interpret arbitrary
    // blocks from a malformed save as permission to place them in the world.
    private final Map<Cell, String> entries = new LinkedHashMap<>();

    void capture(ResourceKey<Level> dimension, BlockPos pos, BlockState state) {
        if (!state.is(Blocks.AIR) && !state.is(Blocks.CAVE_AIR)) {
            throw new IllegalArgumentException("Cannot replace " + state);
        }
        add(new Cell(dimension.location(), pos.immutable()), state.is(Blocks.AIR) ? AIR : CAVE_AIR);
    }

    private void add(Cell cell, String state) {
        if ((!AIR.equals(state) && !CAVE_AIR.equals(state)) || entries.putIfAbsent(cell, state) != null) {
            throw new IllegalArgumentException("Invalid gate entry " + cell);
        }
    }

    BlockState original(ResourceKey<Level> dimension, BlockPos pos) {
        return blockState(entries.get(new Cell(dimension.location(), pos)));
    }

    private static BlockState blockState(String state) {
        if (state == null) return null;
        return (AIR.equals(state) ? Blocks.AIR : Blocks.CAVE_AIR).defaultBlockState();
    }

    void replay(EntryConsumer consumer) throws IOException {
        for (var entry : entries.entrySet()) {
            var cell = entry.getKey();
            consumer.accept(cell.dimension(), cell.pos(), entry.getValue());
        }
    }

    static GateSnapshots load(CompoundTag tag, HolderLookup.Provider registries) {
        if (!(tag.get("Entries") instanceof ListTag list)) throw new IllegalArgumentException("Missing gate entries");
        var data = new GateSnapshots();
        for (Tag entry : list) {
            if (!(entry instanceof CompoundTag item) || !item.contains("Pos", Tag.TAG_LONG)
                    || !item.contains("Dimension", Tag.TAG_STRING)) {
                throw new IllegalArgumentException("Malformed gate entry");
            }
            var dimension = ResourceLocation.parse(item.getString("Dimension"));
            data.add(new Cell(dimension, BlockPos.of(item.getLong("Pos"))), item.getCompound("State").getString("Name"));
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var list = new ListTag();
        entries.forEach((cell, name) -> {
            var item = new CompoundTag();
            item.putString("Dimension", cell.dimension().toString());
            item.putLong("Pos", cell.pos().asLong());
            var state = new CompoundTag();
            state.putString("Name", name);
            item.put("State", state);
            list.add(item);
        });
        tag.put("Entries", list);
        return tag;
    }

    private static Path path(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat");
    }

    private static GateSnapshots get(MinecraftServer server) throws IOException {
        var storage = server.overworld().getDataStorage();
        var data = storage.get(FACTORY, NAME);
        if (data != null) return data;
        if (Files.notExists(path(server))) return new GateSnapshots();
        // DimensionDataStorage caches null after a failed read. Allow an admin
        // to retry after recovering the file, without overwriting a broken one.
        var root = storage.readTagFromDisk(NAME, null, SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        data = load(root.getCompound("data"), server.registryAccess());
        storage.set(NAME, data);
        return data;
    }

    private void commit(MinecraftServer server) throws IOException {
        // NeoForge 21.1 queues SavedData.save(File, ...) and catches IO errors.
        // Write its standard envelope synchronously, publishing to the level
        // cache only after the forced, atomic file replacement succeeds.
        var root = new CompoundTag();
        root.put("data", save(new CompoundTag(), server.registryAccess()));
        NbtUtils.addCurrentDataVersion(root);
        Path file = path(server);
        Files.createDirectories(file.getParent());
        IOUtilities.waitUntilIOWorkerComplete();
        IOUtilities.writeNbtCompressed(root, file);
        server.overworld().getDataStorage().set(NAME, this);
    }

    static int count(MinecraftServer server) {
        try {
            return get(server).entries.size();
        } catch (IOException | RuntimeException e) {
            Cs2FairPlay.LOGGER.warn("Cannot read challenge gate journal", e);
            return -1;
        }
    }

    static boolean begin(ServerLevel level, Map<BlockPos, BlockState> originals) {
        try {
            MinecraftServer server = level.getServer();
            if (!get(server).entries.isEmpty()) return false;
            if (originals.isEmpty()) return true;
            var data = new GateSnapshots();
            for (var entry : originals.entrySet()) {
                if (level.getBlockState(entry.getKey()) != entry.getValue()) return false;
                data.capture(level.dimension(), entry.getKey(), entry.getValue());
            }
            data.commit(server);
            return true;
        } catch (IOException | RuntimeException e) {
            Cs2FairPlay.LOGGER.warn("Cannot persist challenge gate journal, refusing placement", e);
            return false;
        }
    }

    private static void restoreCell(ServerLevel level, BlockPos pos, BlockState before) throws IOException {
        if (before == null || !level.isInWorldBounds(pos)) throw new IOException("Missing gate target " + pos);
        BlockState now = level.getBlockState(pos);
        if (now == before) return;
        // A player may have built something here after a previous unlock.
        if (!now.is(Blocks.RED_STAINED_GLASS_PANE) && !now.is(Blocks.AIR) && !now.is(Blocks.CAVE_AIR)) return;
        level.setBlock(pos, before, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        if (level.getBlockState(pos) != before) throw new IOException("Gate restoration failed at " + pos);
    }

    static boolean restore(ServerLevel level, Collection<BlockPos> positions) {
        try {
            var data = get(level.getServer());
            for (BlockPos pos : positions) restoreCell(level, pos, data.original(level.dimension(), pos));
            return true;
        } catch (IOException | RuntimeException e) {
            Cs2FairPlay.LOGGER.warn("Challenge gate unlock failed, retaining journal", e);
            return false;
        }
    }

    static boolean restoreAll(MinecraftServer server) {
        try {
            var data = get(server);
            if (data.entries.isEmpty()) return true;
            Map<ServerLevel, Map<SectionPos, List<BlockPos>>> affected = new HashMap<>();
            data.replay((dimension, pos, state) -> {
                var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
                if (level == null) throw new IOException("Missing gate dimension " + dimension);
                restoreCell(level, pos, blockState(state));
                affected.computeIfAbsent(level, ignored -> new HashMap<>())
                        .computeIfAbsent(SectionPos.of(pos), ignored -> new ArrayList<>()).add(pos);
            });
            for (var group : affected.entrySet()) flushAndVerify(group.getKey(), group.getValue());
            new GateSnapshots().commit(server);
            Cs2FairPlay.LOGGER.info("Restored challenge gates, cleared {} snapshots", data.entries.size());
            return true;
        } catch (IOException | RuntimeException e) {
            Cs2FairPlay.LOGGER.warn("Challenge gate restoration incomplete, retaining journal for retry", e);
            return false;
        }
    }

    // ChunkMap can log individual I/O failures without propagating them to
    // save(true). Verify just the affected sections before retiring the journal.
    private static void flushAndVerify(ServerLevel level, Map<SectionPos, List<BlockPos>> sections) throws IOException {
        for (SectionPos section : sections.keySet()) level.getChunk(section.x(), section.z()).setUnsaved(true);
        var source = level.getChunkSource();
        source.save(true);
        var codec = PalettedContainer.codecRW(Block.BLOCK_STATE_REGISTRY, BlockState.CODEC,
                PalettedContainer.Strategy.SECTION_STATES, Blocks.AIR.defaultBlockState());
        for (var group : sections.entrySet()) {
            SectionPos section = group.getKey();
            var chunk = source.chunkMap.read(section.chunk()).join().orElseThrow();
            var list = chunk.getList("sections", Tag.TAG_COMPOUND);
            var saved = list.stream().map(CompoundTag.class::cast)
                    .filter(item -> item.getByte("Y") == section.y()).findFirst().orElseThrow();
            var states = codec.parse(NbtOps.INSTANCE, saved.getCompound("block_states")).getOrThrow();
            for (var pos : group.getValue()) {
                if (states.get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15) != level.getBlockState(pos)) {
                    throw new IOException("Gate chunk did not persist at " + pos);
                }
            }
        }
    }
}
