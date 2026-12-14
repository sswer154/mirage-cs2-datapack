package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Random;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.IOUtilities;

/** Overworld write-ahead snapshot. Recovery does not need the original data pack. */
final class RaidWorld extends SavedData {
    private static final String NAME = "cs2ai_icebreaker_raid";
    private static final TicketType<ChunkPos> TICKET = TicketType.create(NAME, Comparator.comparingLong(ChunkPos::toLong));
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private final CompoundTag players;
    private ListTag blocks;
    JsonObject map;

    private RaidWorld(CompoundTag root) {
        players = root.getCompound("players");
        blocks = root.getList("blocks", Tag.TAG_COMPOUND);
    }

    static RaidWorld get(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(() -> new RaidWorld(new CompoundTag()), (root, provider) -> new RaidWorld(root)),
                NAME);
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider registries) {
        root.put("players", players.copy());
        root.put("blocks", blocks.copy());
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
        return !blocks.isEmpty();
    }

    boolean pending(UUID player) {
        return players.contains(player.toString());
    }

    private static JsonObject read(ServerLevel level, String file) {
        var key = ResourceLocation.fromNamespaceAndPath("cs2", "icebreaker/" + file + ".json");
        try (var reader = level.getServer().getResourceManager().openAsReader(key)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read " + key, failure);
        }
    }

    private static BlockPos pos(RaidWorldPlan.Point p) {
        return new BlockPos(p.x(), p.y(), p.z());
    }

    private static BarrelBlockEntity barrel(ServerLevel level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof BarrelBlockEntity barrel) return barrel;
        throw new IllegalStateException("Expected V4.1 barrel " + pos);
    }

    private static CompoundTag cell(ServerLevel level, BlockPos pos) {
        var data = new CompoundTag();
        data.putLong("pos", pos.asLong());
        data.put("state", NbtUtils.writeBlockState(level.getBlockState(pos)));
        return data;
    }

    private static ListTag snapshot(ServerLevel level, RaidWorldPlan plan) {
        var result = new ListTag();
        for (var face : plan.faces()) {
            var pos = pos(face.pos());
            var data = cell(level, pos);
            var state = data.getCompound("state");
            if (!face.state().equals(state.getString("Name")) || level.getBlockEntity(pos) != null) {
                throw new IllegalStateException("V4.1 gate mismatch " + face.gate() + " " + pos);
            }
            data.putString("gate", face.gate());
            result.add(data);
        }
        for (var cache : plan.caches()) {
            var pos = pos(cache.pos());
            var barrel = barrel(level, pos);
            if (barrel.getLootTable() != null || !barrel.isEmpty()) {
                throw new IllegalStateException("V4.1 barrel already occupied " + pos);
            }
            var data = cell(level, pos);
            data.put("barrel", barrel.saveWithoutMetadata(level.registryAccess()));
            result.add(data);
        }
        return result;
    }

    private static ItemStack supply(String id) {
        if (!id.equals("speed") && !id.equals("regeneration")) return RaidKit.supply(id);
        var potion = new ItemStack(Items.POTION);
        potion.set(DataComponents.POTION_CONTENTS,
                new PotionContents(id.equals("speed") ? Potions.SWIFTNESS : Potions.REGENERATION));
        return potion;
    }

    private static void stock(ServerLevel level, RaidWorldPlan plan) {
        var random = new Random(level.getRandom().nextLong());
        for (var cache : plan.caches()) {
            var barrel = barrel(level, pos(cache.pos()));
            for (var id : plan.roll(cache, random)) {
                var item = supply(id);
                if (item.isEmpty()) throw new IllegalStateException("Missing raid supply " + id);
                int slot = random.nextInt(barrel.getContainerSize());
                while (!barrel.getItem(slot).isEmpty()) slot = (slot + 1) % barrel.getContainerSize();
                barrel.setItem(slot, item);
            }
            barrel.setChanged();
        }
    }

    // Transient, raid-specific tickets cover the ship without changing any persistent /forceload ownership.
    private static void tickets(ServerLevel level, boolean add) {
        var chunks = level.getChunkSource();
        for (int x = -2; x <= 1; ++x) {
            for (int z = -7; z <= 6; ++z) {
                var chunk = new ChunkPos(x, z);
                if (add) chunks.addRegionTicket(TICKET, chunk, 2, chunk, true);
                else chunks.removeRegionTicket(TICKET, chunk, 2, chunk, true);
            }
        }
    }

    void begin(ServerLevel level, List<ServerPlayer> party) {
        if (level.dimension() != Level.OVERWORLD || active()) throw new IllegalStateException("Raid unavailable");
        map = read(level, "raid_v4");
        var plan = RaidWorldPlan.parse(map, read(level, "loot"));
        var snapshots = snapshot(level, plan);
        Map<String, CompoundTag> roster = new LinkedHashMap<>();
        for (var player : party) {
            if (pending(player.getUUID()) || roster.containsKey(player.getStringUUID())) {
                throw new IllegalStateException("Pending player recovery " + player.getStringUUID());
            }
            roster.put(player.getStringUUID(), RaidWorldPlayer.capture(player));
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
        tickets(level, true);
        stock(level, plan);
    }

    private static void write(ServerLevel level, BlockPos pos, BlockState state) {
        if (level.getBlockState(pos) != state && !level.setBlock(pos, state, FLAGS)) {
            throw new IllegalStateException("Could not set raid block " + pos);
        }
    }

    void open(ServerLevel level, String gateId) {
        boolean found = false;
        for (int i = 0; i < blocks.size(); i++) {
            var cell = blocks.getCompound(i);
            if (cell.contains("gate") && cell.getString("gate").equals(gateId)) {
                write(level, BlockPos.of(cell.getLong("pos")), Blocks.AIR.defaultBlockState());
                found = true;
            }
        }
        if (!found) throw new IllegalArgumentException("Unknown or inactive gate " + gateId);
    }

    void restore(ServerPlayer player) {
        String id = player.getStringUUID();
        if (!players.contains(id)) return;
        var server = player.serverLevel().getServer();
        RaidWorldPlayer.restore(player, players.getCompound(id));
        // The logout event precedes vanilla's player save. Persist the restored inventory before forgetting it.
        if (server.getPlayerList().getPlayer(player.getUUID()) == player) server.getPlayerList().saveAll();
        players.remove(id);
        checkpoint(server.overworld());
    }

    void reset(ServerLevel level) {
        if (!active()) return;
        try {
            for (int i = 0; i < blocks.size(); i++) {
                var cell = blocks.getCompound(i);
                var pos = BlockPos.of(cell.getLong("pos"));
                var state = NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(), cell.getCompound("state"));
                write(level, pos, state);
                if (cell.contains("barrel")) {
                    var barrel = barrel(level, pos);
                    barrel.clearContent();
                    barrel.loadWithComponents(cell.getCompound("barrel"), level.registryAccess());
                    barrel.setChanged();
                }
            }
            // A second crash during rollback must replay the same snapshot until chunk files are durable.
            level.getChunkSource().save(true);
            blocks = new ListTag();
            checkpoint(level);
        } finally {
            tickets(level, false);
        }
    }
}
