package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.tacz.guns.api.item.builder.AmmoItemBuilder;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.IOUtilities;

/** Overworld write-ahead snapshot. Recovery does not need the original data pack. */
final class RaidWorld extends SavedData {
    private static final String NAME = "cs2ai_icebreaker_raid";
    private static final TicketType<ChunkPos> TICKET = TicketType.create(NAME, Comparator.comparingLong(ChunkPos::toLong));
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private final CompoundTag players;
    private final Set<BlockPos> gateBlocks = new HashSet<>();
    private final Set<BlockPos> stageBlocks = new HashSet<>();
    private ListTag blocks;
    private ListTag doors;
    private Time originalTime;
    private RaidWorldPlan.ChunkTickets chunkTickets;
    private static final String TEMP_BARREL = "cs2ai_cabin_barrel";
    private UUID lootRun;
    private UUID ticketSerial;
    JsonObject map;

    UUID lootRun() { return lootRun; }
    UUID ticketSerial() { return ticketSerial; }

    record Time(long dayTime, boolean daylight) {
        static final Time MIDNIGHT = new Time(18000L, false);

        static Time capture(ServerLevel level) {
            return new Time(level.getDayTime(), level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT));
        }

        void apply(ServerLevel level) {
            if (apply(level.getDayTime(), level.getGameRules(), level.getServer(), level::setDayTime)) {
                level.getServer().forceTimeSynchronization();
            }
        }

        boolean apply(long now, GameRules rules, MinecraftServer server, LongConsumer setTime) {
            var cycle = rules.getRule(GameRules.RULE_DAYLIGHT);
            if (cycle.get() == daylight && now == dayTime) return false;
            if (cycle.get() != daylight) cycle.set(daylight, server);
            if (now != dayTime) setTime.accept(dayTime);
            return true;
        }

        // saveDataTag logs write failures instead of rethrowing them. Never retire the
        // recovery journal while level.dat could still contain the frozen clock.
        void verify(Path file) {
            try {
                var data = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap()).getCompound("Data");
                var rule = data.getCompound("GameRules").getString(GameRules.RULE_DAYLIGHT.getId());
                if (!data.contains("DayTime", Tag.TAG_LONG) || data.getLong("DayTime") != dayTime
                        || !Boolean.toString(daylight).equals(rule)) {
                    throw new IllegalStateException("Icebreaker time not restored in " + file);
                }
            } catch (IOException failure) {
                throw new UncheckedIOException("Cannot verify restored Icebreaker time", failure);
            }
        }
    }

    RaidWorld(CompoundTag root) {
        players = root.getCompound("players");
        blocks = root.getList("blocks", Tag.TAG_COMPOUND);
        doors = root.getList("doors", Tag.TAG_COMPOUND);
        // Pre-0.5.2 snapshots never changed time or the rule.
        if (root.contains("dayTime", Tag.TAG_LONG) && root.contains("daylight", Tag.TAG_BYTE)) {
            originalTime = new Time(root.getLong("dayTime"), root.getBoolean("daylight"));
        }
        var range = root.getCompound("chunkTickets");
        chunkTickets = range.isEmpty() ? RaidWorldPlan.ChunkTickets.DEFAULT : new RaidWorldPlan.ChunkTickets(
                range.getInt("minChunkX"), range.getInt("maxChunkX"), range.getInt("minChunkZ"), range.getInt("maxChunkZ"));
    }

    private boolean terminal;

    static RaidWorld get(ServerLevel level) {
        return journal(level, NAME);
    }

    static RaidWorld terminal(ServerLevel level) {
        var result = journal(level, "cs2ai_terminal_raid");
        result.terminal = true;
        return result;
    }

    private static RaidWorld journal(ServerLevel level, String file) {
        var storage = level.getServer().overworld().getDataStorage();
        var current = storage.get(new SavedData.Factory<>(() -> new RaidWorld(new CompoundTag()),
                (root, provider) -> loadJournal(root)), file);
        if (current != null) return current;
        // DimensionDataStorage also returns null for unreadable files. Only
        // start an empty journal when it is positively absent.
        var path = level.getServer().getWorldPath(LevelResource.ROOT).resolve("data").resolve(file + ".dat");
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS))
            throw new IllegalStateException("无法读取战役恢复记录");
        var empty = new RaidWorld(new CompoundTag());
        storage.set(file, empty);
        return empty;
    }

    static RaidWorld loadJournal(CompoundTag root) {
        if (!root.contains("players", Tag.TAG_COMPOUND) || !(root.get("blocks") instanceof ListTag cells)
                || !cells.isEmpty() && cells.getElementType() != Tag.TAG_COMPOUND
                || root.contains("doors") && (!(root.get("doors") instanceof ListTag doors)
                || !doors.isEmpty() && doors.getElementType() != Tag.TAG_COMPOUND))
            throw new IllegalStateException("Incomplete raid recovery journal");
        return new RaidWorld(root);
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        root.put("players", players.copy());
        root.put("blocks", blocks.copy());
        root.put("doors", doors.copy());
        if (originalTime != null) {
            root.putLong("dayTime", originalTime.dayTime());
            root.putBoolean("daylight", originalTime.daylight());
        }
        var range = new CompoundTag();
        range.putInt("minChunkX", chunkTickets.minChunkX());
        range.putInt("maxChunkX", chunkTickets.maxChunkX());
        range.putInt("minChunkZ", chunkTickets.minChunkZ());
        range.putInt("maxChunkZ", chunkTickets.maxChunkZ());
        root.put("chunkTickets", range);
        return root;
    }

    // Vanilla NeoForge queues SavedData writes. The first world mutation must wait for a successful atomic rename.
    @Override public void save(File file, HolderLookup.Provider registries) {
        if (!isDirty()) return;
        var root = new CompoundTag();
        root.put("data", save(new CompoundTag(), registries));
        try {
            IOUtilities.writeNbtCompressed(NbtUtils.addCurrentDataVersion(root), file.toPath());
            setDirty(false);
        } catch (IOException failure) {
            throw new UncheckedIOException("Failed to save Icebreaker recovery journal", failure);
        }
    }

    private void checkpoint(ServerLevel level) {
        setDirty();
        level.getDataStorage().save();
    }

    boolean active() {
        return originalTime != null || !blocks.isEmpty() || !doors.isEmpty();
    }

    boolean isStageBlock(BlockPos pos) { return stageBlocks.contains(pos); }

    boolean isGateBlock(BlockPos pos) {
        return gateBlocks.contains(pos);
    }

    boolean pending(UUID player) {
        return players.contains(player.toString());
    }

    CompoundTag checkedEntry(UUID player) {
        var data = players.getCompound(player.toString());
        if (!active() || !InventorySnapshot.complete(data))
            throw new IllegalStateException("Missing raid checkpoint for " + player);
        return data;
    }

    private static ResourceLocation key(String file) {
        return ResourceLocation.fromNamespaceAndPath("cs2", "icebreaker/" + file + ".json");
    }

    static JsonObject manifest(ResourceProvider resources) {
        var v3 = key("raid_v3");
        // A present but malformed V3 must fail before acquiring tickets or writing the world.
        var map = read(resources, resources.getResource(v3).isPresent() ? v3 : key("raid_v4"));
        RaidGateLayout.upgrade(map);
        if (resources instanceof ResourceManager manager) RaidZoneUpgrade.apply(manager, v3, map);
        return map;
    }

    private static JsonObject read(ResourceProvider resources, ResourceLocation key) {
        try (var reader = resources.openAsReader(key)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read " + key, failure);
        }
    }

    private static BarrelBlockEntity barrel(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("Expected raid barrel " + pos);
    }

    static CompoundTag cell(ServerLevel level, BlockPos pos) {
        var data = new CompoundTag();
        data.putLong("pos", pos.asLong());
        data.put("state", NbtUtils.writeBlockState(level.getBlockState(pos)));
        return data;
    }

    private ListTag snapshot(ServerLevel level, RaidWorldPlan plan, Map<BlockPos, BlockState> leaves,
                                    List<BlockPos> oldStairs, Iterable<BlockPos> foyerDoors) {
        var result = new ListTag();
        for (var face : plan.faces()) {
            var pos = face.pos();
            var data = cell(level, pos);
            if (!face.ordinary()) data.putString("gate", face.gate());
            // A three-high panel now has two moving cells. Its beam stays in place.
            if (face.pos().getY() == face.box().min().getY() + 2 && leaves.containsKey(pos.below())
                    && leaves.containsKey(pos.below(2))) data.putBoolean("lintel", true);
            result.add(data);
        }
        for (var pos : oldStairs) result.add(cell(level, pos));
        for (var pos : foyerDoors) result.add(cell(level, pos));
        for (var cache : plan.caches()) {
            var pos = cache.pos();
            var state = Blocks.BARREL.defaultBlockState();
            if (cache.temporary()) {
                if (!vacant(level, pos)) throw new IllegalStateException("Captain cache occupied " + pos);
            } else {
                var barrel = barrel(level, pos);
                RaidCache.vacant(level, barrel);
                RaidCache.close(level, barrel);
                state = level.getBlockState(pos);
            }
            var data = cell(level, pos);
            RaidCache.journal(data, RaidCache.target(state), lootRun);
            if (!cache.temporary()) data.put("barrel", barrel(level, pos).saveWithoutMetadata(level.registryAccess()));
            result.add(data);
        }
        return result;
    }

    private static boolean vacant(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null
                && level.getBlockState(pos.below()).is(Blocks.SPRUCE_PLANKS);
    }

    private static ItemStack supply(String id, RaidCollectibles.Stock collectibles) {
        if (id.equals(RaidThrowables.LOOSE_AMMO)) {
            // Eight loose rounds of the same caliber as the regular supply box.
            return AmmoItemBuilder.create().setId(ResourceLocation.parse("tacz:58x42")).build().copyWithCount(8);
        }
        var tier = RaidCollectibles.tier(id);
        if (tier != null) return collectibles.next(tier);
        if (!id.equals("speed") && !id.equals("regeneration")) return RaidKit.supply(id);
        var potion = new ItemStack(Items.POTION);
        potion.set(DataComponents.POTION_CONTENTS,
                new PotionContents(id.equals("speed") ? Potions.SWIFTNESS : Potions.REGENERATION));
        return potion;
    }

    private void stock(ServerLevel level, RaidWorldPlan plan, RaidThrowables supply, boolean placed) {
        var random = new Random(level.getRandom().nextLong());
        var ticketRandom = new Random(lootRun.getMostSignificantBits() ^ 0x5445524DL);
        var collectibles = new RaidCollectibles.Stock(lootRun);
        for (var entry : plan.stock(random, supply).entrySet()) {
            var cache = entry.getKey();
            if (!placed) {
                if (cache.temporary() && !vacant(level, cache.pos()))
                    throw new IllegalStateException("Captain cache occupied " + cache.pos());
                var fallback = cache.temporary() ? Blocks.BARREL.defaultBlockState() : level.getBlockState(cache.pos());
                RaidCache.place(level, cache.pos(), RaidCache.target(fallback), lootRun);
            }
            var barrel = RaidCache.owned(level, cache.pos(), lootRun);
            if (barrel == null || !barrel.isEmpty()) throw RaidStagePlan.problem(cache.pos(), "补给箱归属或内容异常");
            for (var slot : entry.getValue().entrySet()) {
                var id = slot.getValue();
                var item = supply(id, collectibles);
                if (item.isEmpty()) throw new IllegalStateException("Missing raid supply " + id);
                barrel.setItem(slot.getKey(), item);
            }
            if (cache.captainSite()) {
                if (ticketSerial != null) throw new IllegalStateException("船长室通行证重复发放");
                int ticketSlot = TerminalItems.captainTicketSlot(entry.getValue(), ticketRandom);
                if (!barrel.getItem(ticketSlot).isEmpty()) throw RaidStagePlan.problem(cache.pos(), "通行证格已占用");
                var ticket = TerminalItems.createRaidTicket(lootRun);
                ticketSerial = TerminalItems.serial(ticket, TerminalItems.TICKET_SERIAL);
                barrel.setItem(ticketSlot, ticket);
                if (!TerminalItems.matchesRaidTicket(barrel.getItem(ticketSlot), lootRun, ticketSerial))
                    throw RaidStagePlan.problem(cache.pos(), "船长室通行证写入失败");
            }
            barrel.setChanged();
        }
        if (ticketSerial == null) throw new IllegalStateException("缺少船长室通行证");
    }

    // Transient, raid-specific tickets cover the ship without changing any persistent /forceload ownership.
    private void tickets(ServerLevel level, boolean add) {
        // Terminal follows player view distances. It never takes ship tickets or pins the whole port.
        if (terminal) return;
        var chunks = level.getChunkSource();
        for (int x = chunkTickets.minChunkX(); x <= chunkTickets.maxChunkX(); ++x) {
            for (int z = chunkTickets.minChunkZ(); z <= chunkTickets.maxChunkZ(); ++z) {
                var chunk = new ChunkPos(x, z);
                if (add) chunks.addRegionTicket(TICKET, chunk, 2, chunk, true);
                else chunks.removeRegionTicket(TICKET, chunk, 2, chunk, true);
            }
        }
    }

    private RaidLighting lighting;
    RaidLighting lighting() { return lighting; }

    private record Prepared(JsonObject manifest, RaidWorldPlan plan, RaidStageLayout layout,
                            Map<BlockPos, BlockState> leaves, List<BlockPos> stairs, Map<BlockPos, BlockState> foyer, RaidLighting lighting) {}

    private Prepared prepare(ServerLevel level, UUID match) {
        if (level.dimension() != Level.OVERWORLD || active()) throw new IllegalStateException("世界未就绪或破冰船尚未清场");
        var resources = level.getServer().getResourceManager();
        var manifest = manifest(resources);
        var original = RaidWorldPlan.parse(manifest, read(resources, key("loot")));
        var lightFile = key("lighting");
        var lights = RaidLighting.parse(original.ship(), original.ship() != null && resources.getResource(lightFile).isPresent()
                ? read(resources, lightFile) : null);
        lights.validate(original.chunkTickets());
        var file = key("stage_layout");
        var config = "Icebreaker-Raid-V3-Doors".equals(manifest.get("mapId").getAsString())
                && resources.getResource(file).isPresent() ? RaidStagePlan.config(read(resources, file)) : null;
        if (config != null && original.ship() == null)
            throw new IllegalArgumentException("无法确认 V3 船体偏移，请检查门卡与轮机舱坐标");
        var stage = config == null ? null : new RaidStagePlan(original, config);
        if (stage != null) RaidStageLayout.landmarks(level, stage);
        var plan = original.withCabin(manifest, pos -> vacant(level, pos));
        plan.requireCaptainCache();
        var stairs = RaidGateLayout.oldStairs(plan, level::getBlockState, p -> level.getBlockEntity(p) != null);
        if (stage != null) {
            var fileEvents = key("encounters");
            var events = config.eventFixtures() && resources.getResource(fileEvents).isPresent()
                    ? read(resources, fileEvents) : null;
            stage.populate(manifest, plan, config, events, stairs, RaidStagePlan.Scene.NONE, match);
            return new Prepared(manifest, plan, new RaidStageLayout(level, stage), Map.of(), stairs, Map.of(), lights);
        }
        var leaves = RaidGateLayout.doors(plan.faces(), level::getBlockState, p -> level.getBlockEntity(p) != null);
        var foyer = RaidGateLayout.eastFoyerDoors(plan, level::getBlockState, p -> level.getBlockEntity(p) != null);
        return new Prepared(manifest, plan, null, leaves, stairs, foyer, lights);
    }

    List<String> preflight(ServerLevel level) {
        var ready = prepare(level, new UUID(0, 0));
        if (ready.layout != null) return ready.lighting.report(level, ready.layout.report(level));
        for (var cache : ready.plan.caches()) {
            if (cache.temporary()) continue;
            var barrel = barrel(level, cache.pos());
            RaidCache.vacant(level, barrel);
        }
        var cacheId = BuiltInRegistries.BLOCK.getKey(RaidCache.target(Blocks.BARREL.defaultBlockState()).getBlock());
        return ready.lighting.report(level, List.of("原图校验 · 补给箱 " + cacheId));
    }

    void beginTerminal(ServerLevel level, List<ServerPlayer> party, ListTag snapshots) {
        if (!terminal || active() || snapshots.isEmpty() || level.dimension() != Level.OVERWORLD)
            throw new IllegalStateException("终点站地图尚未就绪");
        checkpointParty(level, party, snapshots);
    }

    private void checkpointParty(ServerLevel level, List<ServerPlayer> party, ListTag snapshots) {
        Map<String, CompoundTag> roster = new LinkedHashMap<>();
        for (var player : party) {
            if (pending(player.getUUID()) || roster.containsKey(player.getStringUUID())) {
                throw new IllegalStateException("Pending player recovery " + player.getStringUUID());
            }
            var snapshot = RaidWorldPlayer.capture(player);
            snapshot.putUUID(RaidReturn.TICKET, UUID.randomUUID());
            roster.put(player.getStringUUID(), snapshot);
        }
        blocks = snapshots;
        roster.forEach(players::put);
        try {
            checkpoint(level);
        } catch (RuntimeException failure) {
            blocks = new ListTag();
            roster.keySet().forEach(players::remove);
            throw failure;
        }
    }

    void begin(ServerLevel level, List<ServerPlayer> party, RaidThrowables supply) {
        var match = UUID.randomUUID();
        var ready = prepare(level, match);
        var plan = ready.plan;
        map = ready.manifest;
        lootRun = match;
        ticketSerial = null;
        var snapshots = ready.layout != null ? ready.layout.snapshot(level, match)
                : snapshot(level, plan, ready.leaves, ready.stairs, ready.foyer.keySet());
        lighting = ready.lighting;
        lighting.snapshot(level, snapshots);
        chunkTickets = plan.chunkTickets();
        checkpointParty(level, party, snapshots);
        for (var face : plan.faces()) if (!face.ordinary()) gateBlocks.add(face.pos());
        tickets(level, true);
        if (ready.layout != null) {
            stageBlocks.addAll(ready.layout.positions());
            ready.layout.apply(level, match);
        } else {
            ready.leaves.forEach((p, state) -> write(level, p, state));
            ready.foyer.forEach((p, state) -> write(level, p, state));
            for (var pos : ready.stairs) write(level, pos, Blocks.AIR.defaultBlockState());
        }
        stock(level, plan, supply, ready.layout != null);
        lighting.apply(level);
    }

    void recordTime(Time time, Runnable checkpoint) {
        if (originalTime != null) throw new IllegalStateException("Pending Icebreaker time recovery");
        originalTime = time;
        try {
            checkpoint.run();
        } catch (RuntimeException failure) {
            originalTime = null;
            throw failure;
        }
    }

    void restoreTime(Consumer<Time> apply) {
        if (originalTime != null) apply.accept(originalTime);
    }

    boolean lightsOut(ServerLevel level, List<BlockPos> candidates) {
        return lighting.start(level, blocks, candidates, () -> checkpoint(level));
    }

    static void write(ServerLevel level, BlockPos pos, BlockState state) {
        if (level.getBlockState(pos) != state && !level.setBlock(pos, state, FLAGS)) {
            throw new IllegalStateException("Could not set raid block " + pos);
        }
    }

    void releaseArchive(RaidRules.Gate archive) {
        gateBlocks.removeIf(archive::onFace);
    }

    void open(ServerLevel level, String gateId) {
        boolean found = false;
        for (int i = 0; i < blocks.size(); i++) {
            var cell = blocks.getCompound(i);
            if (cell.contains("gate") && cell.getString("gate").equals(gateId)) {
                var pos = BlockPos.of(cell.getLong("pos"));
                var state = level.getBlockState(pos);
                if (!RaidStageLayout.matches(cell, state)) {
                    gateBlocks.remove(pos);
                    found = true;
                    continue;
                }
                if (state.getBlock() instanceof DoorBlock door) {
                    write(level, pos, state.setValue(DoorBlock.OPEN, true));
                    if (state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER)
                        level.playSound(null, pos, door.type().doorOpen(), net.minecraft.sounds.SoundSource.BLOCKS, 1, 1);
                } else if (!cell.getBoolean("lintel")) {
                    write(level, pos, Blocks.AIR.defaultBlockState());
                }
                gateBlocks.remove(pos);
                found = true;
            }
        }
        if (!found) throw new IllegalArgumentException("Unknown or inactive gate " + gateId);
    }

    void recordDoor(ServerLevel level, BlockPos lowerPos, boolean initialOpen) {
        recordDoor(lowerPos, initialOpen, () -> checkpoint(level));
    }

    // Journal before setBlock. A failed checkpoint must not suppress a later retry.
    void recordDoor(BlockPos lowerPos, boolean initialOpen, Runnable checkpoint) {
        long key = lowerPos.asLong();
        // Engine entrances have full original block states, including any pre-match open state.
        // A later per-door snapshot would overwrite that state after crash recovery.
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.getCompound(i).getLong("pos") == key) return;
        }
        for (int i = 0; i < doors.size(); i++) {
            if (doors.getCompound(i).getLong("pos") == key) return;
        }
        var door = new CompoundTag();
        door.putLong("pos", key);
        door.putBoolean("open", initialOpen);
        doors.add(door);
        try {
            checkpoint.run();
        } catch (RuntimeException failure) {
            doors.remove(doors.size() - 1);
            throw failure;
        }
    }

    void restoreDoors(Function<BlockPos, BlockState> read, BiConsumer<BlockPos, BlockState> write) {
        for (int i = 0; i < doors.size(); i++) {
            var entry = doors.getCompound(i);
            var pos = BlockPos.of(entry.getLong("pos"));
            var lower = read.apply(pos);
            if (!RaidDoors.handOpenable(lower) || lower.getValue(DoorBlock.HALF) != DoubleBlockHalf.LOWER) continue;
            boolean open = entry.getBoolean("open");
            // Recovery writes suppress shape updates. Replay both halves even after a partial rollback.
            write.accept(pos, lower.setValue(DoorBlock.OPEN, open));
            var upper = read.apply(pos.above());
            if (upper.is(lower.getBlock()) && upper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER) {
                write.accept(pos.above(), upper.setValue(DoorBlock.OPEN, open));
            }
        }
    }

    // Each player's receipt is verified independently. Retire all confirmed
    // snapshots in one commit, not a full world journal write for each teammate.
    Map<ServerPlayer, RuntimeException> restoreParty(List<ServerPlayer> party) {
        var failed = new LinkedHashMap<ServerPlayer, RuntimeException>();
        var retired = new LinkedHashMap<ServerPlayer, Tag>();
        for (var player : party) {
            var original = players.get(player.getStringUUID());
            if (original == null) continue;
            try {
                applyReturn(player, () -> retired.put(player, original));
            } catch (RuntimeException error) {
                failed.put(player, error);
            }
        }
        if (!retired.isEmpty()) {
            try {
                checkpoint(party.getFirst().server.overworld());
            } catch (RuntimeException error) {
                retired.forEach((player, original) -> {
                    players.put(player.getStringUUID(), original);
                    failed.put(player, error);
                });
                setDirty();
            }
        }
        return failed;
    }

    private void applyReturn(ServerPlayer player, Runnable retire) {
        String id = player.getStringUUID();
        if (!players.contains(id)) return;
        var server = player.serverLevel().getServer();
        // Cursor and crafting inputs are not part of vanilla player saves. A disconnected player
        // must receive the complete snapshot on login, after the inventory menu has been created.
        if (!server.isRunning() || player.hasDisconnected() || server.getPlayerList().getPlayer(player.getUUID()) != player)
            return;
        var entry = players.getCompound(id);
        // Upgrade old journals before touching a live player. A return ID must
        // survive a restart even if the final journal removal never commits.
        if (!entry.hasUUID(RaidReturn.TICKET)) {
            if (entry.contains(RaidReturn.TICKET)) throw new IllegalStateException("Damaged raid return ID");
            entry.putUUID(RaidReturn.TICKET, UUID.randomUUID());
            try {
                checkpoint(server.overworld());
            } catch (RuntimeException failure) {
                entry.remove(RaidReturn.TICKET);
                throw failure;
            }
        }
        var transaction = new RaidReturn(player, entry.getUUID(RaidReturn.TICKET));
        restoreRecord(id, transaction::apply, transaction::persist, retire);
    }

    void restoreRecord(String id, Consumer<CompoundTag> restore, BooleanSupplier persistPlayer, Runnable checkpoint) {
        if (!players.contains(id)) return;
        var original = players.getCompound(id);
        restore.accept(original.copy());
        if (!persistPlayer.getAsBoolean()) throw new IllegalStateException("Unconfirmed player save for " + id);
        players.remove(id);
        try {
            checkpoint.run();
        } catch (RuntimeException failure) {
            players.put(id, original);
            setDirty();
            throw failure;
        }
    }

    static boolean ownsCabin(CompoundTag saved, CompoundTag live) {
        return saved.hasUUID(TEMP_BARREL) && live.hasUUID(TEMP_BARREL)
                && saved.getUUID(TEMP_BARREL).equals(live.getUUID(TEMP_BARREL));
    }

    void reset(ServerLevel level) {
        if (!active()) return;
        try {
            RaidCache.markMissingCrates(blocks, () -> checkpoint(level));
            restoreTime(time -> time.apply(level));
            var lightChunks = new HashSet<net.minecraft.world.level.ChunkPos>();
            var missing = new ArrayList<CompoundTag>();
            for (int i = 0; i < blocks.size(); i++) {
                var cell = blocks.getCompound(i);
                var pos = BlockPos.of(cell.getLong("pos"));
                var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), cell.getCompound("state"));
                if (RaidCache.missingCrate(cell)) {
                    missing.add(cell);
                    if (!RaidCache.validOriginal(cell, state)) continue;
                    // A reinstall may bring back a still-owned crate in an untouched chunk.
                    // For anything other than empty air, require normal ownership checks.
                    boolean empty = level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null;
                    if (!empty && !RaidStageLayout.beforeRestore(level, cell, pos)) continue;
                } else if (!RaidStageLayout.beforeRestore(level, cell, pos)) continue;
                if (RaidLighting.journaled(cell)) {
                    lightChunks.add(new net.minecraft.world.level.ChunkPos(pos));
                    if (!RaidLighting.mayRestore(cell, level.getBlockState(pos))) continue;
                }
                if (cell.hasUUID(TEMP_BARREL)) {
                    // A replay after interruption may find the original air or a builder's
                    // replacement. Only clear and remove the barrel created by this run.
                    if (!(level.getBlockEntity(pos) instanceof BarrelBlockEntity temporary)
                            || !ownsCabin(cell, temporary.getPersistentData())) continue;
                    RaidCache.close(level, temporary);
                    temporary.clearContent();
                }
                write(level, pos, state);
                if (cell.contains("barrel")) {
                    var barrel = barrel(level, pos);
                    RaidCache.close(level, barrel);
                    barrel.clearContent();
                    // The barrel fallback can reuse the live block entity. Loading a tag
                    // without NeoForgeData into it would retain run-only data.
                    if (cell.hasUUID(RaidStageLayout.OWNER) && "minecraft:barrel".equals(cell.getString(RaidStageLayout.TARGET))) {
                        barrel = new BarrelBlockEntity(pos, state);
                        level.setBlockEntity(barrel);
                    }
                    barrel.loadWithComponents(cell.getCompound("barrel").copy(), level.registryAccess());
                    barrel.setChanged();
                }
            }
            restoreDoors(level::getBlockState, (pos, state) -> write(level, pos, state));
            // Retire a missing crate only after the original state and block data
            // are back. Keep just the conflicts, including across a mod reinstall.
            var pending = new ListTag();
            for (var cell : missing) {
                if (RaidCache.restored(level, cell)) continue;
                pending.add(cell);
                LogUtils.getLogger().error("[cs2raid] Cannot restore missing crate at {}. Original saved, raids disabled",
                        BlockPos.of(cell.getLong("pos")));
            }
            finishReset(pending, () -> {
                RaidLighting.beforeSave(level, lightChunks);
                level.getChunkSource().save(true);
                if (originalTime != null) {
                    // The chunk save alone does not write level.dat.
                    level.getServer().saveAllChunks(true, false, false);
                    originalTime.verify(level.getServer().getWorldPath(LevelResource.LEVEL_DATA_FILE));
                }
            }, () -> checkpoint(level));
        } finally {
            tickets(level, false);
        }
    }

    void finishReset(Runnable flushChunks, Runnable checkpoint) {
        finishReset(new ListTag(), flushChunks, checkpoint);
    }

    void finishReset(ListTag pending, Runnable flushChunks, Runnable checkpoint) {
        // A second crash during rollback must replay the same snapshot until chunk files are durable.
        flushChunks.run();
        var oldBlocks = blocks;
        var oldDoors = doors;
        var oldTime = originalTime;
        blocks = pending;
        doors = new ListTag();
        originalTime = null;
        try {
            checkpoint.run();
            gateBlocks.clear();
            stageBlocks.clear();
            lighting = null;
            map = null;
            lootRun = null;
            ticketSerial = null;
        } catch (RuntimeException failure) {
            blocks = oldBlocks;
            doors = oldDoors;
            originalTime = oldTime;
            throw failure;
        }
    }
}
