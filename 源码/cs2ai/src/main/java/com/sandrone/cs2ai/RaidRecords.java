package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

/** World-local records, independent of the competitive (PvP) career totals and the recovery journal. */
final class RaidRecords extends SavedData {
    private static final int RECENT = 20;
    private final Map<UUID, CompoundTag> profiles = new HashMap<>();

    static final String STORAGE_KEY = "cs2_raid_history";
    TerminalLedger ledger;

    static RaidRecords get(MinecraftServer server) {
        return TerminalLedger.get(server).records;
    }

    @Override public void save(java.io.File file, HolderLookup.Provider registries) {
        if (isDirty() && ledger != null) ledger.retry();
    }

    static RaidRecords load(CompoundTag root) {
        var data = new RaidRecords();
        TerminalProgression.requireList(root, "Players", Tag.TAG_COMPOUND);
        for (var tag : root.getList("Players", Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) tag;
            if (!row.hasUUID("Player") || data.profiles.put(row.getUUID("Player"), row.copy()) != null)
                throw new IllegalArgumentException("Invalid raid history");
        }
        return data;
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider provider) {
        var list = new ListTag();
        profiles.values().forEach(row -> list.add(row.copy()));
        root.put("Players", list);
        return root;
    }

    CompoundTag history(UUID player) {
        var row = profiles.get(player);
        return row == null ? new CompoundTag() : row.copy();
    }

    private CompoundTag profile(UUID player) {
        return profiles.computeIfAbsent(player, key -> {
            var row = new CompoundTag();
            row.putUUID("Player", key);
            return row;
        });
    }

    boolean firstVisit(UUID player) {
        var row = profile(player);
        if (row.getBoolean("Guide") || row.contains("Recent")) return false;
        row.putBoolean("Guide", true);
        setDirty();
        return true;
    }

    record Result(UUID match, String version, int party, int stage, int ticks, String reason,
                  boolean success, boolean arrived, boolean everyone, int rescues, int personalRescues,
                  int downs, int searched, int available, RaidCollectibles.Tally cargo) {
        Result {
            if (!success || !arrived) cargo = RaidCollectibles.Tally.EMPTY;
        }

        String category() {
            // A stage-three early extraction should never displace a full route record.
            return version + " · 高难 · " + party + "人 · 阶段" + stage;
        }

        String awards() {
            if (!success || !arrived) return "";
            return (downs == 0 ? "无倒地  " : "") + (everyone && party > 1 ? "全员撤离  " : "")
                    + (stage == 7 ? "全程通关" : "成功撤离");
        }
    }

    static String duration(int ticks) {
        return String.format(Locale.ROOT, "%02d:%02d.%02d", ticks / 1200, ticks / 20 % 60, ticks % 20 * 5);
    }

    // The history page and live summary both consume the same immutable-at-settlement text.
    CompoundTag record(UUID player, Result result) {
        var profile = profile(player);
        var recent = profile.getList("Recent", Tag.TAG_COMPOUND);
        for (var tag : recent) {
            var old = (CompoundTag) tag;
            if (old.hasUUID("Match") && old.getUUID("Match").equals(result.match)) return null;
        }
        var row = new CompoundTag();
        row.putUUID("Match", result.match);
        row.putLong("Date", System.currentTimeMillis());
        row.putString("Category", result.category());
        row.putString("Result", result.reason);
        row.putInt("Stage", result.stage);
        row.putInt("Ticks", result.ticks);
        row.putBoolean("Success", result.success);
        row.putBoolean("Arrived", result.arrived);
        row.putInt("Downs", result.downs);
        row.putInt("Rescues", result.rescues);
        row.putInt("Helped", result.personalRescues);
        row.putInt("Searched", result.searched);
        row.putInt("Available", result.available);
        row.putInt("CollectionCount", result.cargo.count());
        row.putInt("CollectionPoints", result.cargo.points());
        row.putString("Awards", result.awards());
        row.putString("Time", duration(result.ticks));
        var best = profile.getCompound("Best");
        int previous = best.getInt(result.category());
        if (result.success && result.arrived && result.ticks > 0) {
            int diff = result.ticks - previous;
            String comparison = previous <= 0 ? "首次个人撤离" : diff == 0 ? "追平个人最佳"
                    : diff < 0 ? "刷新最佳 · 快 " + duration(-diff) : "距最佳慢 " + duration(diff);
            row.putString("Comparison", comparison);
            if (previous <= 0 || diff < 0) best.putInt(result.category(), result.ticks);
            profile.put("Best", best);
            profile.putInt("Arrivals", profile.getInt("Arrivals") + 1);
        }
        if (result.cargo.points() > 0) {
            profile.putLong("CollectionPoints", profile.getLong("CollectionPoints") + result.cargo.points());
            profile.putLong("CollectionCount", profile.getLong("CollectionCount") + result.cargo.count());
        }
        profile.putInt("Runs", profile.getInt("Runs") + 1);
        if (result.success) profile.putInt("Clears", profile.getInt("Clears") + 1);
        recent.add(0, row);
        while (recent.size() > RECENT) recent.removeLast();
        profile.put("Recent", recent);
        setDirty();
        return row;
    }
}
