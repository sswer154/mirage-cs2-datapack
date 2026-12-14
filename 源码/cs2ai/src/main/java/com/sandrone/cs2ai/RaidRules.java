package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Single server thread. Only the gate transition may advance into a locked area. */
final class RaidRules {
    static final int LIMIT = 60000, BLEED = 2400, RESCUE = 400;
    static final String WARNING = "全队未携带 C4，将无法炸开锁链门进入 Wedge 与舰桥，只能搜寻信号棒并花费留存积分在停机坪撤离！再次点击确认继续出击。";

    static int budget(int n) {
        return switch (n) {
            case 1 -> 5200;
            case 2 -> 4500;
            case 3 -> 4200;
            case 4 -> 4000;
            default -> throw new IllegalArgumentException("队伍人数须为 1–4");
        };
    }

    static BlockPos pos(JsonArray a) {
        return new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    record Box(BlockPos min, BlockPos max) {
        Box(JsonObject o) { this(pos(o.getAsJsonArray("min")), pos(o.getAsJsonArray("max"))); }
        boolean has(BlockPos p) {
            return min.getX() <= p.getX() && p.getX() <= max.getX()
                    && min.getY() <= p.getY() && p.getY() <= max.getY()
                    && min.getZ() <= p.getZ() && p.getZ() <= max.getZ();
        }
        Vec3 center() { return Vec3.atCenterOf(min).add(Vec3.atCenterOf(max)).scale(.5); }
    }
    record Gate(String id, String name, Box face, BlockPos button, int ticks, boolean insideOnly) {
        boolean matches(BlockPos p) { return button.equals(p) || face.has(p); }
        boolean allowedSide(BlockPos p) { return !insideOnly || p.getX() < face.min.getX(); }
    }
    record Station(String id, String item, String name, int stage) {}
    final Map<BlockPos, Station> stations = new LinkedHashMap<>();
    final Map<String, Gate> gates = new LinkedHashMap<>();
    final Set<String> opened = new HashSet<>(), taken = new HashSet<>();
    final Set<BlockPos> caches = new HashSet<>();
    final Box pad, stern, bend, guards, slope;
    final int fee, extractTicks;
    int stage = 1, left = LIMIT, points, blast;
    boolean paid, reward;

    RaidRules(JsonObject data, int reserve) {
        points = reserve;
        for (JsonElement e : data.getAsJsonArray("gates")) {
            var g = e.getAsJsonObject();
            String id = g.get("id").getAsString();
            int ticks = switch (id) {
                case "chain" -> g.get("countdownTicks").getAsInt();
                case "engine", "captain" -> 60;
                case "code_1", "code_2", "return" -> 80;
                case "frozen" -> 100;
                default -> throw new IllegalArgumentException(id);
            };
            gates.put(id, new Gate(id, g.get("name").getAsString(), new Box(g.getAsJsonObject("face")),
                    pos(g.getAsJsonArray("interactBlock")), ticks, g.get("openOnlyFromApproach").getAsBoolean()));
        }
        data.getAsJsonObject("interactions").entrySet().forEach(entry -> {
            var o = entry.getValue().getAsJsonObject();
            String id = entry.getKey();
            var s = new Station(id, o.has("itemId") ? o.get("itemId").getAsString() : id,
                    o.get("name").getAsString(), o.get("stage").getAsInt());
            if (id.equals("armory")) {
                for (var block : o.getAsJsonArray("blocks")) stations.put(pos(block.getAsJsonArray()), s);
            } else {
                stations.put(pos(o.getAsJsonArray("block")), s);
                // V4.1 records the lower interaction block. Both decks share this single stock.
                if (id.equals("blowtorch_engine")) stations.put(new BlockPos(-8, 61, -26), s);
            }
        });
        for (var e : data.getAsJsonArray("loot")) caches.add(pos(e.getAsJsonObject().getAsJsonArray("block")));
        var ex = data.getAsJsonObject("extraction");
        pad = new Box(ex.getAsJsonObject("aabb"));
        fee = ex.get("sharedCost").getAsInt();
        extractTicks = ex.get("countdownTicks").getAsInt();
        Map<String, Box> areas = new LinkedHashMap<>();
        for (var e : data.getAsJsonArray("botZones")) {
            var o = e.getAsJsonObject();
            areas.put(o.get("zoneId").getAsString(), new Box(o.getAsJsonObject("aabb")));
        }
        stern = areas.get("BotZoneStern");
        bend = areas.get("BotZoneKorr_t2");
        guards = areas.get("BotZoneChain");
        BlockPos p = pos(data.getAsJsonObject("checkpoints").getAsJsonObject("slope").getAsJsonArray("feet"));
        slope = new Box(p.offset(-4, -4, -6), p.offset(4, 2, 6));
    }

    int walk(BlockPos p) {
        if (stage == 2 && stern.has(p)) return 3;
        if (stage == 3 && (slope.has(p) || bend.has(p) || guards.has(p))) return 4;
        return stage;
    }

    String denied(Gate gate, BlockPos from, boolean key, boolean c4, boolean torch, boolean clear) {
        if (opened.contains(gate.id)) return "已开启";
        if (!gate.allowedSide(from)) return "只能从舰桥内侧开启";
        return switch (gate.id) {
            case "engine" -> key ? null : "需要轮机舱钥匙卡";
            case "chain" -> stage < 4 ? "先经过停机坪和外舷" : blast > 0 ? "倒计时中，请后退" : c4 ? null : "需要 C4";
            case "code_1" -> reward ? null : "先击败 Wedge";
            case "code_2" -> opened.contains("code_1") && clear ? null : "先清空船员舱";
            case "frozen" -> !opened.contains("code_2") ? "先开启二道密码门" : torch ? null : "需要酒精喷灯";
            case "captain", "return" -> opened.contains("frozen") ? null : "先融化冻结舱口";
            default -> "无效门禁";
        };
    }

    void award(boolean dead) {
        if (stage >= 5 && dead && !reward) {
            reward = true;
            points += 2000;
        }
    }
    boolean signal(boolean inPad, boolean flare) {
        if (stage < 3 || paid || !inPad || !flare || points < fee) return false;
        points -= fee;
        return paid = true;
    }
    static float blastDamage(double d) {
        return d > 5 ? 0 : d <= 2 ? 40 : (float) (20 - (d - 2) * 2);
    }
    String objective() {
        if (paid) return "停留在 H 区 15 秒";
        return switch (stage) {
            case 1 -> "信号间取绿棒，医务室取卡，开启轮机舱";
            case 2 -> "穿过轮机舱，前往停机坪";
            case 3 -> "H 区撤离或沿外舷前往锁链门";
            case 4 -> "开启锁链门或返回 H 区";
            case 5 -> reward ? "开启第一道密码门" : "击败 Wedge";
            case 6 -> !opened.contains("code_2") ? "清空船员舱，开启二道密码门"
                    : !opened.contains("frozen") ? "用喷灯融化船顶舱口" : "探索船长室，从舰桥开启返程门";
            default -> "沿捷径返回 H 区撤离";
        };
    }
}
