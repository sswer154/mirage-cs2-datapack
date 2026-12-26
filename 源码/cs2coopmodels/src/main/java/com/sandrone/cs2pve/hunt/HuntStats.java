package com.sandrone.cs2pve.hunt;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tracks per-player Hunt damage, objective contribution, revives, and real-time DPS share %. */
public final class HuntStats {
    public static final class Entry {
        public final UUID uuid;
        public String name;
        public double totalDamage;
        public double bossDamage;
        public double objectiveDamage;
        public int kills;
        public int headshots;
        public int revives;
        public int downs;

        public Entry(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }
    }

    private final Map<UUID, Entry> entries = new LinkedHashMap<>();
    private final Map<UUID, Double> bossSnapshot = new LinkedHashMap<>();

    public Entry getOrCreate(UUID uuid, String name) {
        Entry e = entries.computeIfAbsent(uuid, id -> new Entry(id, name));
        if (name != null && !name.isBlank()) e.name = name;
        return e;
    }

    public void recordDamage(UUID uuid, String name, double amount, boolean boss, boolean objective) {
        if (amount <= 0.0 || !Double.isFinite(amount)) return;
        Entry e = getOrCreate(uuid, name);
        e.totalDamage += amount;
        if (boss) {
            e.bossDamage += amount;
            bossSnapshot.merge(uuid, amount, Double::sum);
        }
        if (objective) e.objectiveDamage += amount;
    }

    public void recordKill(UUID uuid, String name, boolean headshot) {
        Entry e = getOrCreate(uuid, name);
        e.kills++;
        if (headshot) e.headshots++;
    }

    public void recordRevive(UUID uuid, String name) { getOrCreate(uuid, name).revives++; }
    public void recordDown(UUID uuid, String name) { getOrCreate(uuid, name).downs++; }

    public void resetBossWindow() {
        bossSnapshot.clear();
    }

    public double totalTeamDamage() {
        double sum = 0.0;
        for (Entry e : entries.values()) sum += e.totalDamage;
        return sum;
    }

    public float dpsSharePct(UUID uuid) {
        double total = totalTeamDamage();
        if (total <= 0.001) return 0f;
        Entry e = entries.get(uuid);
        return e == null ? 0f : (float) Math.clamp(e.totalDamage * 100.0 / total, 0.0, 100.0);
    }

    public int totalDowns() {
        int sum = 0;
        for (Entry e : entries.values()) sum += e.downs;
        return sum;
    }

    public Entry bossMvp() {
        return bossSnapshot.entrySet().stream()
                .max(Comparator.comparingDouble(Map.Entry::getValue))
                .map(kv -> entries.get(kv.getKey()))
                .orElse(null);
    }

    public double bossWindowSharePct(UUID uuid) {
        double total = 0.0;
        for (double v : bossSnapshot.values()) total += v;
        if (total <= 0.001) return 0.0;
        return bossSnapshot.getOrDefault(uuid, 0.0) * 100.0 / total;
    }

    public List<Entry> ranked() {
        return entries.values().stream()
                .sorted(Comparator.comparingDouble((Entry e) -> e.totalDamage).reversed())
                .toList();
    }
}
