package com.sandrone.cs2pve.hunt;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Arrays;

/** Linear safehouse upgrade track definitions matching the confirmed Hunter growth curve. */
public final class HuntUpgrades {
    public enum Track {
        ATTACK("attack", "火力增幅", 10, 15, "每级枪械伤害 +15%（满级 250%）"),
        HEALTH("health", "生命强化", 6, 4, "每级最大生命 +4 HP（满级 44 HP）"),
        HANDLING("handling", "战术换弹与射速", 5, 8, "每级装填 +8% / 射速 +4%"),
        LOGISTICS("logistics", "后勤扩容", 3, 50, "Lv1 金盒+弹匣50% | Lv2 钻盒+弹匣100% | Lv3 换弹移速+30%");

        public final String id;
        public final String label;
        public final int maxLevel;
        public final int perLevelPrimary;
        public final String description;

        Track(String id, String label, int maxLevel, int perLevelPrimary, String description) {
            this.id = id;
            this.label = label;
            this.maxLevel = maxLevel;
            this.perLevelPrimary = perLevelPrimary;
            this.description = description;
        }
    }

    private final int[] attackCosts;
    private final int[] healthCosts;
    private final int[] handlingCosts;
    private final int[] logisticsCosts;

    public HuntUpgrades(int[] attackCosts, int[] healthCosts, int[] handlingCosts, int[] logisticsCosts) {
        this.attackCosts = attackCosts.clone();
        this.healthCosts = healthCosts.clone();
        this.handlingCosts = handlingCosts.clone();
        this.logisticsCosts = logisticsCosts.clone();
    }

    public static HuntUpgrades defaults() {
        return new HuntUpgrades(
                new int[]{300, 400, 500, 650, 800, 1000, 1250, 1550, 1900, 2300},
                new int[]{250, 400, 600, 850, 1150, 1500},
                new int[]{300, 500, 750, 1050, 1400},
                new int[]{300, 600, 1000});
    }

    public static HuntUpgrades fromJson(String json) {
        HuntUpgrades base = defaults();
        if (json == null || json.isBlank()) return base;
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        return new HuntUpgrades(
                readCosts(root, "attack", base.attackCosts, Track.ATTACK.maxLevel),
                readCosts(root, "health", base.healthCosts, Track.HEALTH.maxLevel),
                readCosts(root, "handling", base.handlingCosts, Track.HANDLING.maxLevel),
                readCosts(root, "logistics", base.logisticsCosts, Track.LOGISTICS.maxLevel));
    }

    private static int[] readCosts(JsonObject root, String key, int[] fallback, int expectedLen) {
        if (!root.has(key) || !root.get(key).isJsonObject()) return fallback;
        JsonObject obj = root.getAsJsonObject(key);
        if (!obj.has("costs") || !obj.get("costs").isJsonArray()) return fallback;
        JsonArray arr = obj.getAsJsonArray("costs");
        if (arr.size() != expectedLen) return fallback;
        int[] out = new int[expectedLen];
        for (int i = 0; i < expectedLen; i++) {
            out[i] = Math.max(50, arr.get(i).getAsInt());
        }
        return out;
    }

    public int nextCost(Track track, int currentLevel) {
        int[] table = costs(track);
        if (currentLevel < 0 || currentLevel >= table.length) return -1;
        return table[currentLevel];
    }

    public int[] costs(Track track) {
        return switch (track) {
            case ATTACK -> attackCosts;
            case HEALTH -> healthCosts;
            case HANDLING -> handlingCosts;
            case LOGISTICS -> logisticsCosts;
        };
    }

    public static int attackBonusPct(int level) {
        return Math.clamp(level, 0, Track.ATTACK.maxLevel) * 15;
    }

    public static int maxHealth(int level) {
        return 20 + Math.clamp(level, 0, Track.HEALTH.maxLevel) * 4;
    }

    public static int reloadBonusPct(int level) {
        return Math.clamp(level, 0, Track.HANDLING.maxLevel) * 8;
    }

    public static int rateBonusPct(int level) {
        return Math.clamp(level, 0, Track.HANDLING.maxLevel) * 4;
    }

    public static float ammoRefillMultiplier(int level) {
        return 1.0f + Math.clamp(level, 0, Track.LOGISTICS.maxLevel) * 0.25f;
    }

    /** TaCZ AmmoBoxItem level: 0 iron (3 stacks), 1 gold (6 stacks), 2 diamond (9 stacks). */
    public static int ammoBoxLevel(int level) {
        return Math.clamp(level, 0, 2);
    }

    /** Attachment-free primary weapon magazine capacity bonus: Lv.0=0%, Lv.1=+50%, Lv.2/3=+100%. */
    public static int magazineBonusPct(int level) {
        int lv = Math.clamp(level, 0, Track.LOGISTICS.maxLevel);
        return lv <= 0 ? 0 : (lv == 1 ? 50 : 100);
    }

    /** Lv.3 mobility reload: +30% omni-directional movement speed while reloading. */
    public static int reloadMoveBonusPct(int level) {
        return Math.clamp(level, 0, Track.LOGISTICS.maxLevel) >= 3 ? 30 : 0;
    }

    public static int totalCostSpent(HuntUpgrades table, int atk, int hp, int hand, int log) {
        return sum(table.attackCosts, atk) + sum(table.healthCosts, hp)
                + sum(table.handlingCosts, hand) + sum(table.logisticsCosts, log);
    }

    private static int sum(int[] arr, int level) {
        int end = Math.clamp(level, 0, arr.length);
        int total = 0;
        for (int i = 0; i < end; i++) total += arr[i];
        return total;
    }

    @Override
    public String toString() {
        return "HuntUpgrades{attack=" + Arrays.toString(attackCosts) + "}";
    }
}
