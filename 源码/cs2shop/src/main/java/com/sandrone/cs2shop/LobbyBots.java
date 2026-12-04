package com.sandrone.cs2shop;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

/** 大厅里手动添加的 Bot，只做占位与开赛时生成，不生成实体。 */
final class LobbyBots {
    static final ResourceLocation STORAGE = ResourceLocation.fromNamespaceAndPath("cs2", "lobby_bots");
    private static final String[] NAMES = {"阿列克谢", "鲍里斯", "维克多", "德米特里", "伊戈尔", "康斯坦丁",
            "列昂尼德", "米哈伊尔", "尼古拉", "奥列格", "巴维尔", "罗曼", "谢尔盖", "季莫费", "尤里", "安东"};

    private LobbyBots() {}

    record Entry(UUID id, String name, int side, int difficulty) {}

    static int globalDifficulty(MinecraftServer server) {
        int value = server.getCommandStorage().get(STORAGE).getInt("difficulty");
        return value >= 1 && value <= 4 ? value : 2;
    }

    static String difficultyName(int value) {
        return switch (value) {
            case 1 -> "SCAV";
            case 2 -> "Raider";
            case 3 -> "PMC";
            case 4 -> "Boss";
            default -> "跟随全局";
        };
    }

    static void setGlobalDifficulty(MinecraftServer server, int value) {
        var root = server.getCommandStorage().get(STORAGE).copy();
        root.putInt("difficulty", value);
        server.getCommandStorage().set(STORAGE, root);
    }

    static boolean setDifficulty(MinecraftServer server, UUID id, int value) {
        var entries = list(server);
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            if (!entry.id().equals(id)) continue;
            entries.set(i, new Entry(id, entry.name(), entry.side(), value));
            save(server, entries);
            return true;
        }
        return false;
    }

    static List<Entry> list(MinecraftServer server) {
        var root = server.getCommandStorage().get(STORAGE);
        var out = new ArrayList<Entry>();
        ListTag tag = root.getList("bots", Tag.TAG_COMPOUND);
        for (int i = 0; i < tag.size(); i++) {
            var raw = tag.get(i);
            if (!(raw instanceof CompoundTag entry) || !entry.hasUUID("Id")) continue;
            int side = entry.getInt("Side");
            if (side < 1 || side > 2) continue;
            int difficulty = entry.getInt("Difficulty");
            out.add(new Entry(entry.getUUID("Id"), entry.getString("Name"), side,
                    difficulty >= 1 && difficulty <= 4 ? difficulty : 0));
        }
        return out;
    }

    static Entry add(MinecraftServer server, int side) {
        if (side < 1 || side > 2) return null;
        var entries = list(server);
        if (entries.size() >= 16) return null;
        var usedNames = entries.stream().map(Entry::name).collect(java.util.stream.Collectors.toSet());
        var available = java.util.Arrays.stream(NAMES).filter(name -> !usedNames.contains(name)).toList();
        if (available.isEmpty()) return null;
        String name = available.get(server.overworld().getRandom().nextInt(available.size()));
        var entry = new Entry(UUID.randomUUID(), name, side, 0);
        entries.add(entry);
        save(server, entries);
        return entry;
    }

    static boolean remove(MinecraftServer server, UUID id) {
        var entries = list(server);
        if (!entries.removeIf(entry -> entry.id().equals(id))) return false;
        save(server, entries);
        return true;
    }

    static void clear(MinecraftServer server) {
        save(server, List.of());
    }

    private static void save(MinecraftServer server, List<Entry> entries) {
        var root = server.getCommandStorage().get(STORAGE).copy();
        var tag = new ListTag();
        for (Entry entry : entries) {
            var record = new CompoundTag();
            record.putUUID("Id", entry.id());
            record.putString("Name", entry.name());
            record.putInt("Side", entry.side());
            if (entry.difficulty() > 0) record.putInt("Difficulty", entry.difficulty());
            tag.add(record);
        }
        root.put("bots", tag);
        server.getCommandStorage().set(STORAGE, root);
    }
}
