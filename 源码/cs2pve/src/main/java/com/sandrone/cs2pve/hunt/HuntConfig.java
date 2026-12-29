package com.sandrone.cs2pve.hunt;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Data-driven shop, starter loadout, and enemy archetype configuration for Hunt maps. */
public final class HuntConfig {
    public enum WeaponCategory {
        SHOTGUN, SNIPER, SMG, MG, RIFLE, PISTOL, LAUNCHER, OTHER;

        public boolean bonusAgainstStructures() {
            return this == SHOTGUN || this == LAUNCHER;
        }

        public boolean bonusAgainstBossWeakpoint() {
            return this == SNIPER;
        }

        public static WeaponCategory classifyGunId(String rawId) {
            if (rawId == null || rawId.isBlank()) return OTHER;
            String id = rawId.toLowerCase(Locale.ROOT);
            if (id.contains("rpg") || id.contains("m320") || id.contains("gl_") || id.contains("launcher")) return LAUNCHER;
            if (id.contains("m870") || id.contains("aa12") || id.contains("m1014") || id.contains("spas")
                    || id.contains("db_short") || id.contains("db_long") || id.contains("shotgun") || id.contains("saiga")) return SHOTGUN;
            if (id.contains("m249") || id.contains("rpk") || id.contains("pkm")
                    || id.contains("evolys") || id.contains("minigun") || id.contains("mg")) return MG;
            if (id.contains("awp") || id.contains("awm") || id.contains("m95") || id.contains("m107")
                    || id.contains("m700") || id.contains("m24")
                    || id.contains("mk14") || id.contains("sks") || id.contains("svd") || id.contains("sniper")) return SNIPER;
            if (id.contains("mp5") || id.contains("p90") || id.contains("ump") || id.contains("vector")
                    || id.contains("uzi") || id.contains("bizon") || id.contains("mp7") || id.contains("mac")) return SMG;
            if (id.contains("glock") || id.contains("usp") || id.contains("deagle") || id.contains("b93r")
                    || id.contains("p320") || id.contains("m1911") || id.contains("cz75")
                    || id.contains("pistol") || id.contains("fn57")) return PISTOL;
            if (id.contains("ak") || id.contains("m4") || id.contains("hk416") || id.contains("aug")
                    || id.contains("scar") || id.contains("famas") || id.contains("galil") || id.contains("qbz")) return RIFLE;
            return OTHER;
        }
    }

    public record ShopItemDef(String id, String name, String kind, String itemId,
                              int cost, int amount, int ammoAmount, String fallbackItem,
                              boolean tradeInEligible) {
        public boolean isGun() { return "gun".equalsIgnoreCase(kind); }
        public boolean isAmmo() { return "ammo".equalsIgnoreCase(kind); }
        public boolean isHeal() { return "heal".equalsIgnoreCase(kind); }
        public boolean isArmor() { return "armor".equalsIgnoreCase(kind); }
        public int tradeInRefund() { return tradeInEligible ? Math.round(cost * 0.70f) : 0; }
    }

    public record ShopConfig(int startCoins, List<ShopItemDef> starters, List<ShopItemDef> items) {
        public static ShopConfig defaults() {
            return new ShopConfig(
                    600,
                    List.of(new ShopItemDef("starter_glock", "初始手枪 Glock-17", "gun", "tacz:glock_17",
                            0, 1, 180, "minecraft:iron_sword", false)),
                    List.of(
                            new ShopItemDef("ump45", "UMP45 冲锋枪", "gun", "tacz:ump45", 850, 1, 120, "minecraft:iron_sword", true),
                            new ShopItemDef("mp5", "MP5A5 冲锋枪", "gun", "tacz:hk_mp5a5", 900, 1, 120, "minecraft:iron_sword", true),
                            new ShopItemDef("vector45", "Vector .45 冲锋枪", "gun", "tacz:vector45", 1350, 1, 120, "minecraft:iron_sword", true),
                            new ShopItemDef("p90", "P90 冲锋枪", "gun", "tacz:p90", 1550, 1, 180, "minecraft:iron_sword", true),
                            new ShopItemDef("m870", "M870 霰弹枪（拆障1.5×）", "gun", "tacz:m870", 1100, 1, 48, "minecraft:iron_axe", true),
                            new ShopItemDef("spas12", "SPAS-12 霰弹枪（拆障1.5×）", "gun", "tacz:spas_12", 1650, 1, 48, "minecraft:iron_axe", true),
                            new ShopItemDef("m1014", "M1014 连喷（拆障1.5×）", "gun", "tacz:m1014", 2200, 1, 64, "minecraft:diamond_axe", true),
                            new ShopItemDef("aa12", "AA-12 自动霰弹（拆障1.5×）", "gun", "tacz:aa12", 2900, 1, 72, "minecraft:diamond_axe", true),
                            new ShopItemDef("ak47", "AK-47 步枪", "gun", "tacz:ak47", 1500, 1, 120, "minecraft:diamond_sword", true),
                            new ShopItemDef("m4a1", "M4A1 步枪", "gun", "tacz:m4a1", 1600, 1, 120, "minecraft:diamond_sword", true),
                            new ShopItemDef("aug", "AUG 步枪", "gun", "tacz:aug", 1750, 1, 120, "minecraft:diamond_sword", true),
                            new ShopItemDef("qbz191", "QBZ-191 步枪", "gun", "tacz:qbz_191", 1850, 1, 120, "minecraft:diamond_sword", true),
                            new ShopItemDef("hk416d", "HK416D 步枪", "gun", "tacz:hk416d", 2000, 1, 120, "minecraft:diamond_sword", true),
                            new ShopItemDef("scar_h", "SCAR-H 战斗步枪", "gun", "tacz:scar_h", 2350, 1, 96, "minecraft:diamond_sword", true),
                            new ShopItemDef("rpk", "RPK 轻机枪", "gun", "tacz:rpk", 2300, 1, 180, "minecraft:netherite_sword", true),
                            new ShopItemDef("fn_evolys", "FN Evolys 轻机枪", "gun", "tacz:fn_evolys", 2650, 1, 192, "minecraft:netherite_sword", true),
                            new ShopItemDef("m249", "M249 轻机枪", "gun", "tacz:m249", 2800, 1, 200, "minecraft:netherite_sword", true),
                            new ShopItemDef("minigun", "Minigun 加特林", "gun", "tacz:minigun", 4200, 1, 288, "minecraft:netherite_sword", true),
                            new ShopItemDef("mk14", "MK14 EBR 连狙（弱点1.25×）", "gun", "tacz:mk14", 2200, 1, 60, "minecraft:bow", true),
                            new ShopItemDef("awm", "AWM 狙击枪（弱点1.25×）", "gun", "tacz:ai_awp", 3000, 1, 40, "minecraft:bow", true),
                            new ShopItemDef("m107", "M107 反器材（弱点1.25×）", "gun", "tacz:m107", 3800, 1, 40, "minecraft:bow", true),
                            new ShopItemDef("deagle", "Deagle 沙鹰（副武器）", "gun", "tacz:deagle", 650, 1, 96, "minecraft:iron_sword", true),
                            new ShopItemDef("b93r", "B93R 连发手枪（副武器）", "gun", "tacz:b93r", 700, 1, 120, "minecraft:iron_sword", true),
                            new ShopItemDef("ammo_refill", "主/副弹药盒满补", "ammo", "", 90, 1, 90, "minecraft:arrow", false),
                            new ShopItemDef("medkit", "急救针", "heal", "minecraft:golden_apple", 200, 1, 0, "minecraft:golden_apple", false),
                            new ShopItemDef("vest", "全套铁甲", "armor", "minecraft:iron_chestplate", 450, 1, 0, "minecraft:iron_chestplate", false)
                    ));
        }

        public static ShopConfig fromJson(String json) {
            if (json == null || json.isBlank()) return defaults();
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            int coins = root.has("startCoins") ? Math.max(0, root.get("startCoins").getAsInt()) : 600;
            List<ShopItemDef> starters = parseItemList(root, "starters");
            List<ShopItemDef> items = parseItemList(root, "items");
            if (starters.isEmpty()) starters = defaults().starters;
            if (items.isEmpty()) items = defaults().items;
            return new ShopConfig(coins, List.copyOf(starters), List.copyOf(items));
        }

        private static List<ShopItemDef> parseItemList(JsonObject root, String key) {
            List<ShopItemDef> list = new ArrayList<>();
            if (!root.has(key) || !root.get(key).isJsonArray()) return list;
            for (JsonElement el : root.getAsJsonArray(key)) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String id = str(o, "id", "");
                if (id.isEmpty()) continue;
                list.add(new ShopItemDef(
                        id,
                        str(o, "name", id),
                        str(o, "kind", "gun"),
                        str(o, "itemId", ""),
                        Math.max(0, intVal(o, "cost", 0)),
                        Math.max(1, intVal(o, "amount", 1)),
                        Math.max(0, intVal(o, "ammoAmount", 0)),
                        str(o, "fallbackItem", "minecraft:iron_sword"),
                        !o.has("tradeInEligible") || o.get("tradeInEligible").getAsBoolean()));
            }
            return list;
        }
    }

    public record EnemyDef(String id, String name, String coopVariant, String baseEntity,
                           float maxHp, float speed, float attackDamage, int coinReward,
                           boolean ranged, boolean explosive, boolean shield) {
        public static Map<String, EnemyDef> defaults() {
            Map<String, EnemyDef> map = new LinkedHashMap<>();
            add(map, new EnemyDef("walker", "感染体", "hunt_walker", "minecraft:zombie", 24f, 0.25f, 4f, 25, false, false, false));
            add(map, new EnemyDef("runner", "疾行感染体", "hunt_runner", "minecraft:zombie", 18f, 0.36f, 4f, 30, false, false, false));
            add(map, new EnemyDef("brute", "重装感染体", "hunt_brute", "minecraft:husk", 65f, 0.22f, 7f, 60, false, false, true));
            add(map, new EnemyDef("spitter", "毒液吐息者", "hunt_spitter", "minecraft:zombie", 32f, 0.24f, 5f, 50, true, false, false));
            add(map, new EnemyDef("boomer", "自爆感染者", "hunt_boomer", "minecraft:zombie", 28f, 0.31f, 12f, 55, false, true, false));
            add(map, new EnemyDef("elite", "精英重甲体", "hunt_elite", "minecraft:husk", 120f, 0.26f, 9f, 100, false, false, true));
            return map;
        }

        private static void add(Map<String, EnemyDef> map, EnemyDef def) {
            map.put(def.id, def);
        }

        public static Map<String, EnemyDef> fromJson(String json) {
            if (json == null || json.isBlank()) return defaults();
            JsonObject root = JsonParser.parseString(json).getAsJsonObject();
            JsonArray arr = root.has("enemies") && root.get("enemies").isJsonArray()
                    ? root.getAsJsonArray("enemies") : new JsonArray();
            Map<String, EnemyDef> map = new LinkedHashMap<>();
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                String id = str(o, "id", "");
                if (id.isEmpty()) continue;
                map.put(id, new EnemyDef(
                        id,
                        str(o, "name", id),
                        str(o, "coopVariant", "normal"),
                        str(o, "baseEntity", "minecraft:zombie"),
                        Math.max(4f, floatVal(o, "maxHp", 24f)),
                        Math.clamp(floatVal(o, "speed", 0.25f), 0.10f, 0.60f),
                        Math.max(1f, floatVal(o, "attackDamage", 4f)),
                        Math.max(0, intVal(o, "coinReward", 25)),
                        boolVal(o, "ranged", false),
                        boolVal(o, "explosive", false),
                        boolVal(o, "shield", false)));
            }
            return map.isEmpty() ? defaults() : map;
        }
    }

    static String str(JsonObject o, String k, String def) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : def;
    }

    static int intVal(JsonObject o, String k, int def) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsInt() : def;
    }

    static float floatVal(JsonObject o, String k, float def) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsFloat() : def;
    }

    static boolean boolVal(JsonObject o, String k, boolean def) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsBoolean() : def;
    }

    private HuntConfig() {}
}
