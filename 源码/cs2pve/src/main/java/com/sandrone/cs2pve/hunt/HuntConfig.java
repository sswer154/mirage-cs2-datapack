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
            if (id.contains("smg")) return SMG; // "smg" also contains "mg".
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
                              boolean tradeInEligible, String fireMode,
                              Map<String, String> attachments) {
        public ShopItemDef {
            fireMode = fireMode == null ? "" : fireMode.trim().toUpperCase(Locale.ROOT);
            if (attachments == null || attachments.isEmpty()) {
                attachments = Map.of();
            } else {
                Map<String, String> normalized = new LinkedHashMap<>();
                for (var entry : attachments.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    String k = entry.getKey().trim().toUpperCase(Locale.ROOT);
                    String v = entry.getValue().trim();
                    if (!k.isEmpty() && !v.isEmpty()) normalized.put(k, v);
                }
                attachments = normalized.isEmpty() ? Map.of() : java.util.Collections.unmodifiableMap(normalized);
            }
        }

        public ShopItemDef(String id, String name, String kind, String itemId,
                           int cost, int amount, int ammoAmount, String fallbackItem,
                           boolean tradeInEligible) {
            this(id, name, kind, itemId, cost, amount, ammoAmount, fallbackItem, tradeInEligible, "", Map.of());
        }

        public boolean isGun() { return "gun".equalsIgnoreCase(kind); }
        public boolean isAmmo() { return "ammo".equalsIgnoreCase(kind); }
        public boolean isHeal() { return "heal".equalsIgnoreCase(kind); }
        public boolean isArmor() { return "armor".equalsIgnoreCase(kind); }
        public int tradeInRefund() { return tradeInEligible ? Math.round(cost * 0.70f) : 0; }
    }

    private static Map<String, String> att(String... kv) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) map.put(kv[i], kv[i + 1]);
        return java.util.Collections.unmodifiableMap(map);
    }

    public record ShopConfig(int startCoins, List<ShopItemDef> starters, List<ShopItemDef> items) {
        public static ShopConfig defaults() {
            return new ShopConfig(
                    600,
                    List.of(new ShopItemDef("starter_glock", "初始手枪 Glock-17", "gun", "tacz:glock_17",
                            0, 1, 180, "minecraft:iron_sword", false, "SEMI",
                            att("EXTENDED_MAG", "tacz:light_extended_mag_1", "SCOPE", "tacz:sight_rmr_dot",
                                    "MUZZLE", "tacz:muzzle_silencer_ptilopsis", "LASER", "tacz:laser_compact"))),
                    List.of(
                            new ShopItemDef("p90", "P90 冲锋枪", "gun", "tacz:p90", 900, 1, 180, "minecraft:iron_sword", true, "AUTO",
                                    att("SCOPE", "tacz:sight_p90", "MUZZLE", "tacz:muzzle_brake_cthulhu", "LASER", "tacz:laser_compact")),
                            new ShopItemDef("mp5", "MP5A5 冲锋枪", "gun", "tacz:hk_mp5a5", 1150, 1, 180, "minecraft:iron_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "huanmeng:n7n31_9x19_mag", "SCOPE", "tacz:sight_coyote",
                                            "MUZZLE", "tacz:muzzle_brake_cthulhu", "GRIP", "tacz:grip_se_5",
                                            "STOCK", "tacz:stock_carbon_bone_c5", "LASER", "tacz:laser_compact")),
                            new ShopItemDef("ump45", "UMP45 冲锋枪", "gun", "tacz:ump45", 1300, 1, 144, "minecraft:iron_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "huanmeng:hydrashok_45_mag", "SCOPE", "tacz:sight_coyote",
                                            "MUZZLE", "tacz:muzzle_brake_cthulhu", "GRIP", "tacz:grip_se_5",
                                            "LASER", "tacz:laser_compact")),
                            new ShopItemDef("vector45", "Vector .45 冲锋枪", "gun", "tacz:vector45", 1450, 1, 150, "minecraft:iron_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "tacz:light_extended_mag_3", "SCOPE", "tacz:sight_coyote",
                                            "MUZZLE", "tacz:muzzle_brake_cthulhu", "GRIP", "tacz:grip_rk1_b25u",
                                            "STOCK", "tacz:stock_carbon_bone_c5", "LASER", "tacz:laser_compact")),
                            new ShopItemDef("m870", "M870 霰弹枪", "gun", "tacz:m870", 950, 1, 48, "minecraft:iron_axe", true, "SEMI",
                                    att("EXTENDED_MAG", "tacz:shotgun_extended_mag_3", "MUZZLE", "tacz:muzzle_brake_mastiff_sg")),
                            new ShopItemDef("m1014", "M1014 连喷", "gun", "tacz:m1014", 1700, 1, 64, "minecraft:diamond_axe", true, "SEMI",
                                    att("EXTENDED_MAG", "tacz:ammo_mod_fmj", "MUZZLE", "tacz:muzzle_brake_mastiff_sg",
                                            "SCOPE", "tacz:sight_coyote")),
                            new ShopItemDef("spas12", "SPAS-12 霰弹枪", "gun", "tacz:spas_12", 2250, 1, 48, "minecraft:iron_axe", true, "BURST",
                                    att("EXTENDED_MAG", "tacz:shotgun_extended_mag_3", "MUZZLE", "tacz:muzzle_brake_mastiff_sg",
                                            "SCOPE", "tacz:sight_coyote", "STOCK", "tacz:stock_tactical_spas_12")),
                            new ShopItemDef("aa12", "AA-12 自动霰弹", "gun", "tacz:aa12", 2950, 1, 72, "minecraft:diamond_axe", true, "AUTO",
                                    att("EXTENDED_MAG", "tacz:extended_mag_1", "GRIP", "tacz:grip_rk1_b25u",
                                            "MUZZLE", "tacz:muzzle_brake_mastiff_sg", "SCOPE", "tacz:sight_exp3")),
                            new ShopItemDef("m4a1", "M4A1 步枪", "gun", "tacz:m4a1", 1550, 1, 120, "minecraft:diamond_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "huanmeng:m856a1_556_mag", "GRIP", "tacz:grip_se_5",
                                            "MUZZLE", "tacz:muzzle_brake_cthulhu", "SCOPE", "tacz:scope_hamr",
                                            "STOCK", "tacz:stock_carbon_bone_c5")),
                            new ShopItemDef("qbz191", "QBZ-191 步枪", "gun", "tacz:qbz_191", 1700, 1, 120, "minecraft:diamond_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "huanmeng:dbp191_58_mag", "GRIP", "tacz:grip_vertical_ranger",
                                            "MUZZLE", "tacz:muzzle_brake_cthulhu", "SCOPE", "tacz:scope_hamr",
                                            "STOCK", "tacz:stock_carbon_bone_c5")),
                            new ShopItemDef("ak47", "AK-47 步枪", "gun", "tacz:ak47", 1750, 1, 120, "minecraft:diamond_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "huanmeng:ps_762x39_mag", "MUZZLE", "tacz:muzzle_brake_cyclone_d2",
                                            "SCOPE", "tacz:scope_hamr", "STOCK", "tacz:oem_stock_tactical")),
                            new ShopItemDef("hk416d", "HK416D 步枪", "gun", "tacz:hk416d", 1900, 1, 120, "minecraft:diamond_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "huanmeng:m856a1_556_mag", "GRIP", "tacz:grip_se_5",
                                            "MUZZLE", "tacz:muzzle_brake_cthulhu", "SCOPE", "tacz:scope_hamr",
                                            "STOCK", "tacz:stock_carbon_bone_c5")),
                            new ShopItemDef("aug", "AUG 步枪", "gun", "tacz:aug", 2150, 1, 120, "minecraft:diamond_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "huanmeng:hp_556_mag", "MUZZLE", "tacz:muzzle_brake_cthulhu",
                                            "SCOPE", "tacz:scope_hamr", "LASER", "tacz:laser_peq15")),
                            new ShopItemDef("scar_h", "SCAR-H 战斗步枪", "gun", "tacz:scar_h", 2800, 1, 120, "minecraft:diamond_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "tacz:extended_mag_3", "GRIP", "tacz:grip_se_5",
                                            "MUZZLE", "tacz:muzzle_brake_cthulhu", "SCOPE", "tacz:scope_hamr",
                                            "STOCK", "tacz:stock_tactical_ar", "LASER", "tacz:laser_peq15")),
                            new ShopItemDef("m249", "M249 轻机枪", "gun", "tacz:m249", 2300, 1, 200, "minecraft:netherite_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "tacz:extended_mag_3", "GRIP", "tacz:grip_vertical_talon",
                                            "MUZZLE", "tacz:muzzle_brake_cyclone_d2", "SCOPE", "tacz:scope_hamr",
                                            "LASER", "tacz:laser_peq15")),
                            new ShopItemDef("rpk", "RPK 轻机枪", "gun", "tacz:rpk", 2650, 1, 180, "minecraft:netherite_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "tacz:extended_mag_3", "MUZZLE", "tacz:muzzle_brake_cyclone_d2",
                                            "SCOPE", "tacz:scope_hamr", "STOCK", "tacz:oem_stock_tactical")),
                            new ShopItemDef("fn_evolys", "FN Evolys 轻机枪", "gun", "tacz:fn_evolys", 3550, 1, 200, "minecraft:netherite_sword", true, "AUTO",
                                    att("EXTENDED_MAG", "tacz:extended_mag_3", "GRIP", "tacz:grip_vertical_talon",
                                            "MUZZLE", "tacz:muzzle_brake_cyclone_d2", "SCOPE", "tacz:scope_hamr",
                                            "STOCK", "tacz:stock_carbon_bone_c5", "LASER", "tacz:laser_peq15")),
                            new ShopItemDef("minigun", "Minigun 加特林", "gun", "tacz:minigun", 4500, 1, 288, "minecraft:netherite_sword", true, "AUTO", Map.of()),
                            new ShopItemDef("awm", "AWM 狙击枪", "gun", "tacz:ai_awp", 1950, 1, 40, "minecraft:bow", true, "SEMI",
                                    att("EXTENDED_MAG", "tacz:sniper_extended_mag_3", "MUZZLE", "tacz:muzzle_silencer_ursus",
                                            "SCOPE", "tacz:scope_standard_8x")),
                            new ShopItemDef("mk14", "MK14 EBR 连狙", "gun", "tacz:mk14", 2850, 1, 60, "minecraft:bow", true, "AUTO",
                                    att("EXTENDED_MAG", "tacz:extended_mag_3", "GRIP", "tacz:grip_se_5",
                                            "MUZZLE", "tacz:muzzle_brake_cthulhu", "SCOPE", "tacz:scope_elcan_4x",
                                            "STOCK", "tacz:stock_carbon_bone_c5", "LASER", "tacz:laser_peq15")),
                            new ShopItemDef("m107", "M107 反器材", "gun", "tacz:m107", 4600, 1, 40, "minecraft:bow", true, "SEMI",
                                    att("EXTENDED_MAG", "tacz:sniper_extended_mag_3", "MUZZLE", "tacz:muzzle_silencer_vulture",
                                            "SCOPE", "tacz:scope_standard_8x")),
                            new ShopItemDef("b93r", "B93R 连发手枪（副武器）", "gun", "tacz:b93r", 600, 1, 120, "minecraft:iron_sword", true, "BURST",
                                    att("EXTENDED_MAG", "huanmeng:n7n31_9x19_mag", "SCOPE", "tacz:sight_rmr_dot",
                                            "MUZZLE", "tacz:muzzle_silencer_wraith")),
                            new ShopItemDef("deagle", "Deagle 沙鹰（副武器）", "gun", "tacz:deagle", 900, 1, 96, "minecraft:iron_sword", true, "SEMI",
                                    att("EXTENDED_MAG", "tacz:light_extended_mag_3", "SCOPE", "tacz:sight_t1",
                                            "MUZZLE", "tacz:muzzle_silencer_wraith", "LASER", "tacz:laser_compact")),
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
                Map<String, String> attachments = new LinkedHashMap<>();
                if (o.has("attachments") && o.get("attachments").isJsonObject()) {
                    for (var entry : o.getAsJsonObject("attachments").entrySet()) {
                        if (entry.getValue() == null || entry.getValue().isJsonNull()) continue;
                        String slot = entry.getKey().trim().toUpperCase(Locale.ROOT);
                        String attId = entry.getValue().getAsString().trim();
                        if (!slot.isEmpty() && !attId.isEmpty()) attachments.put(slot, attId);
                    }
                }
                list.add(new ShopItemDef(
                        id,
                        str(o, "name", id),
                        str(o, "kind", "gun"),
                        str(o, "itemId", ""),
                        Math.max(0, intVal(o, "cost", 0)),
                        Math.max(1, intVal(o, "amount", 1)),
                        Math.max(0, intVal(o, "ammoAmount", 0)),
                        str(o, "fallbackItem", "minecraft:iron_sword"),
                        !o.has("tradeInEligible") || o.get("tradeInEligible").getAsBoolean(),
                        str(o, "fireMode", ""),
                        attachments));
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
