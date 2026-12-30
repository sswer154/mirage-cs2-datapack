package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/** Single server thread. Only the gate transition may advance into a locked area. */
final class RaidRules {
    static final int MAX_DOWNS = 1;
    static final int LIMIT = 60000, BLEED = 2400, RESCUE = 400, REPAIR_TICKS = 200;
    static final Map<String, Integer> GATE_TICKS = Map.of("engine", 16, "locker", 60, "chain", 160,
            "code_1", 16, "code_2", 80, "frozen", 100, "captain", 60, "return", 80);

    static int budget(int n) {
        return switch (n) {
            case 1 -> 5200;
            case 2 -> 4500;
            case 3 -> 4200;
            case 4 -> 4000;
            default -> throw new IllegalArgumentException("队伍人数须为 1–4");
        };
    }

    static int integer(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException("Expected integer, got " + value);
        try {
            return value.getAsBigDecimal().intValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Invalid integer " + value, e);
        }
    }

    private static int ticks(JsonObject o, String key, int fallback) {
        int value = o.has(key) ? integer(o.get(key)) : fallback;
        if (value <= 0) throw new IllegalArgumentException("Invalid " + key);
        return value;
    }

    static BlockPos pos(JsonArray a) {
        if (a == null || a.size() != 3) throw new IllegalArgumentException("Expected XYZ");
        return new BlockPos(integer(a.get(0)), integer(a.get(1)), integer(a.get(2)));
    }

    // Some manifests keep the legacy first entry alongside the full array.
    private static <T> List<T> oneOrMany(JsonObject o, String key, Function<JsonElement, T> read) {
        var values = new LinkedHashSet<T>();
        if (o.has(key)) values.add(read.apply(o.get(key)));
        if (o.has(key + "s")) {
            for (var e : o.getAsJsonArray(key + "s")) values.add(read.apply(e));
        }
        return List.copyOf(values);
    }

    record Box(BlockPos min, BlockPos max) {
        Box {
            if (min.getX() > max.getX() || min.getY() > max.getY() || min.getZ() > max.getZ())
                throw new IllegalArgumentException("Inverted bounds " + min + " .. " + max);
        }
        Box(JsonObject o) { this(pos(o.getAsJsonArray("min")), pos(o.getAsJsonArray("max"))); }
        boolean has(BlockPos p) {
            return min.getX() <= p.getX() && p.getX() <= max.getX()
                    && min.getY() <= p.getY() && p.getY() <= max.getY()
                    && min.getZ() <= p.getZ() && p.getZ() <= max.getZ();
        }
        Vec3 center() { return Vec3.atCenterOf(min).add(Vec3.atCenterOf(max)).scale(.5); }
        double distanceToSqr(Vec3 p) {
            // Match interaction reach against the nearest block center, even on a wide face.
            return p.distanceToSqr(Math.clamp(Math.floor(p.x), min.getX(), max.getX()) + .5,
                    Math.clamp(Math.floor(p.y), min.getY(), max.getY()) + .5,
                    Math.clamp(Math.floor(p.z), min.getZ(), max.getZ()) + .5);
        }
    }
    record Gate(String id, String name, List<Box> faces, List<BlockPos> buttons, int ticks,
                boolean insideOnly, Box approachBox) {
        static Gate read(JsonObject g) {
            String id = g.has("id") ? g.get("id").getAsString() : "";
            var faces = oneOrMany(g, "face", e -> new Box(e.getAsJsonObject()));
            if (!GATE_TICKS.containsKey(id) || faces.isEmpty()) throw new IllegalArgumentException("Invalid gate " + id);
            String duration = id.equals("chain") && !g.has("ticks") ? "countdownTicks" : "ticks";
            return new Gate(id, g.has("name") ? g.get("name").getAsString() : id, faces,
                    oneOrMany(g, "interactBlock", e -> pos(e.getAsJsonArray())),
                    RaidRules.ticks(g, duration, GATE_TICKS.get(id)),
                    g.has("openOnlyFromApproach") && g.get("openOnlyFromApproach").getAsBoolean(),
                    g.has("approachBox") ? new Box(g.getAsJsonObject("approachBox")) : null);
        }
        boolean onFace(BlockPos p) { return faces.stream().anyMatch(face -> face.has(p)); }
        boolean matches(BlockPos p) { return buttons.contains(p) || onFace(p); }
        boolean allowedSide(BlockPos p) {
            return !insideOnly || (approachBox != null ? approachBox.has(p) : p.getX() < faces.getFirst().min.getX());
        }
        double distanceToSqr(Vec3 p) {
            double nearest = Double.POSITIVE_INFINITY;
            for (var face : faces) nearest = Math.min(nearest, face.distanceToSqr(p));
            for (var button : buttons) nearest = Math.min(nearest, p.distanceToSqr(Vec3.atCenterOf(button)));
            return nearest;
        }
        Vec3 center() {
            Vec3 sum = Vec3.ZERO;
            for (var face : faces) sum = sum.add(face.center());
            return sum.scale(1.0 / faces.size());
        }
    }
    record Station(String id, String item, String name, int stage) {}
    final Map<BlockPos, Station> stations = new LinkedHashMap<>();
    final Map<String, Gate> gates = new LinkedHashMap<>();
    final Set<String> opened = new HashSet<>(), taken = new HashSet<>();
    final Set<BlockPos> caches = new HashSet<>();
    final Box pad, engineRoom, stern, bend, guards, slope;
    private final List<Box> engineExits;
    final int fee, extractTicks, normalDoorOpenTicks, normalDoorCloseTicks;
    final double interactReach;
    int stage = 1, left = LIMIT, points, blast;
    final String mapVersion;
    boolean paid, reward;
    private final boolean archiveDoors;

    RaidRules(JsonObject data, int reserve) {
        mapVersion = data.has("mapVersion") ? data.get("mapVersion").getAsString() : "unknown";
        points = reserve;
        var doors = data.has("doors") ? data.getAsJsonObject("doors") : new JsonObject();
        normalDoorOpenTicks = ticks(doors, "normalOpenTicks", 16);
        normalDoorCloseTicks = ticks(doors, "normalCloseTicks", 12);
        interactReach = doors.has("interactReach") ? doors.get("interactReach").getAsDouble() : 5;
        if (!Double.isFinite(interactReach) || interactReach <= 0) throw new IllegalArgumentException("Invalid interactReach");
        var ship = RaidShipDoors.read(data);
        for (var e : data.getAsJsonArray("gates")) {
            var gate = Gate.read(e.getAsJsonObject());
            // Older translated packs still supply the old label and 80-tick password timer.
            if (gate.id.equals("code_1")) {
                gate = new Gate(gate.id, "档案层舱门", gate.faces, gate.buttons, normalDoorOpenTicks,
                        gate.insideOnly, gate.approachBox);
            }
            // Keep the outer panels in the rollback plan, never in the linked service switch.
            if (ship != null && gate.id.equals("engine")) gate = ship.serviceGate(gate);
            if (gates.putIfAbsent(gate.id, gate) != null) throw new IllegalArgumentException("Duplicate gate " + gate.id);
        }
        var required = new HashSet<>(GATE_TICKS.keySet());
        if (!lockerRequired(data)) required.remove("locker");
        if (!gates.keySet().containsAll(required)) throw new IllegalArgumentException("Incomplete gate set");
        archiveDoors = gates.get("code_1").faces.stream().allMatch(RaidRules::archivePair);
        data.getAsJsonObject("interactions").entrySet().forEach(entry -> {
            var o = entry.getValue().getAsJsonObject();
            String id = entry.getKey();
            if (id.equals("repair_bench") && (integer(o.get("stage")) != 2
                    || integer(o.get("usesPerPlayerPerRaid")) != 1 || integer(o.get("cost")) != 0
                    || integer(o.get("repairTicks")) != REPAIR_TICKS)) {
                throw new IllegalArgumentException("Invalid repair bench rules");
            }
            var s = new Station(id, o.has("itemId") ? o.get("itemId").getAsString() : id,
                    o.get("name").getAsString(), o.get("stage").getAsInt());
            var blocks = oneOrMany(o, "block", e -> pos(e.getAsJsonArray()));
            if (blocks.isEmpty()) throw new IllegalArgumentException("Missing interaction block for " + id);
            for (var block : blocks) {
                if (stations.putIfAbsent(block, s) != null)
                    throw new IllegalArgumentException("Conflicting stations at " + block);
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
        engineRoom = areas.get("BotZoneEngineCenter");
        stern = areas.get("BotZoneStern");
        bend = areas.get("BotZoneKorr_t2");
        guards = areas.get("BotZoneChain");
        if (stern == null || bend == null || guards == null)
            throw new IllegalArgumentException("Missing stage progression zone");
        BlockPos p = pos(data.getAsJsonObject("checkpoints").getAsJsonObject("slope").getAsJsonArray("feet"));
        slope = new Box(p.offset(-4, -4, -6), p.offset(4, 2, 6));
        engineExits = engineExits(data, ship, p);
    }

    private List<Box> engineExits(JsonObject data, RaidShipDoors ship, BlockPos slopeFeet) {
        BlockPos offset;
        if (ship != null) {
            offset = ship.offset();
        } else {
            // Legacy V3 packs may lack the six engine door faces. Check both decks relative
            // to S10 before applying ship-specific landing coordinates to a custom manifest.
            String id = data.has("mapId") ? data.get("mapId").getAsString() : "";
            if (!id.equals("Icebreaker-Raid-V3-Doors") && !id.equals("Icebreaker-Raid-V3")) return List.of();
            offset = slopeFeet.offset(12, -72, 69);
            if (!new Box(offset.offset(-18, 56, -39), offset.offset(18, 75, 6)).equals(engineRoom)
                    || stern == null || !stern.min().equals(offset.offset(-23, 76, -125))
                    || stern.max().getX() != offset.getX() + 23 || stern.max().getZ() != offset.getZ() - 64
                    || (stern.max().getY() != offset.getY() + 79 && stern.max().getY() != offset.getY() + 84))
                return List.of();
        }
        // Feet at the upper tread or the first landing, including a jump on the last step.
        // Do not expand the helipad combat zone into the hangar or the decks below it.
        return List.of(new Box(offset.offset(-1, 76, -36), offset.offset(1, 77, -34)),
                new Box(offset.offset(-15, 76, -38), offset.offset(-14, 77, -37)),
                new Box(offset.offset(14, 76, -38), offset.offset(15, 77, -37)));
    }

    boolean nearRepairBench(Vec3 position) {
        for (var entry : stations.entrySet()) {
            if (entry.getValue().id().equals("repair_bench")
                    && position.distanceToSqr(Vec3.atCenterOf(entry.getKey())) <= 25) return true;
        }
        return false;
    }

    static boolean lockerRequired(JsonObject data) {
        var stations = data.getAsJsonObject("interactions");
        var card = stations == null ? null : stations.getAsJsonObject("engine_keycard");
        return card != null && card.has("unlocks") && card.get("unlocks").getAsString().equals("locker");
    }

    int walk(BlockPos p) {
        if (stage == 1 && engineRoom != null && engineRoom.has(p)) return 2;
        if (stage == 2) {
            if (stern.has(p)) return 3;
            for (var exit : engineExits) if (exit.has(p)) return 3;
        }
        if (stage == 3 && (slope.has(p) || bend.has(p) || guards.has(p))) return 4;
        return stage;
    }

    // Only the standard two-leaf geometry is guaranteed to have hinged doors. Keep a
    // timed switch for custom solid panels that cannot be opened by hand.
    static boolean archivePair(Box face) {
        int dx = face.max.getX() - face.min.getX(), dz = face.max.getZ() - face.min.getZ();
        return face.max.getY() > face.min.getY() && dx + dz == 1;
    }

    boolean manual(Gate gate) {
        return reward && archiveDoors && gate.id.equals("code_1");
    }

    boolean archiveOpened(BlockPos lower) {
        Gate archive = gates.get("code_1");
        return manual(archive) && archive.onFace(lower) && opened.add(archive.id);
    }

    String denied(Gate gate, BlockPos from, boolean key, boolean c4, boolean torch, boolean clear) {
        if (opened.contains(gate.id)) return "已开启";
        if (!gate.allowedSide(from)) return gate.id.equals("return") ? "只能从舰桥内侧开启" : "请从指定的一侧开启";
        return switch (gate.id) {
            case "engine" -> gates.containsKey("locker") || key ? null : "需要轮机舱钥匙卡";
            case "locker" -> key ? null : "需要更衣室门卡 · 医务室领取";
            case "chain" -> stage < 3 ? objective(clear) : stage < 4 ? "先前往外舷或 B1 U 形弯"
                    : blast > 0 ? "倒计时中，请后退" : c4 ? null : "需要 C4";
            case "code_1" -> reward ? null : "先击败 Wedge";
            case "code_2" -> opened.contains("code_1") ? null : "先打开档案层舱门";
            case "frozen" -> !opened.contains("code_2") ? "先开启二号密码门"
                    : !clear ? "先清空船员区黑狐" : torch ? null : "需要酒精喷灯";
            case "captain", "return" -> opened.contains("frozen") ? null : "先融化冻结舱口";
            default -> "无效门禁";
        };
    }

    boolean award(boolean dead) {
        if (stage < 5 || !dead || reward) return false;
        reward = true;
        points += 2000;
        return true;
    }
    boolean signal(boolean inPad, boolean flare) {
        if (stage < 3 || paid || !inPad || !flare || points < fee) return false;
        points -= fee;
        return paid = true;
    }
    static float blastDamage(double d) {
        return d > 5 ? 0 : d <= 2 ? 40 : (float) (20 - (d - 2) * 2);
    }
    String objective(boolean roomsClear) {
        if (paid) return "停留在 H 区 " + Math.ceilDiv(extractTicks, 20) + " 秒";
        return switch (stage) {
            case 1 -> gates.containsKey("locker") ? "绞车室取绿棒 · 医务室取更衣室门卡"
                    : "取绿棒，医务室取卡，开启轮机舱";
            case 2 -> engineExits.isEmpty() ? "穿过轮机舱，前往停机坪" : "从轮机舱楼梯上到 2F";
            case 3 -> "H 区撤离 · 探索 B1 U 形弯 · 沿外舷前往锁链门";
            case 4 -> "开启锁链门或返回 H 区";
            case 5 -> reward ? "穿过船员舱，开启二号密码门" : "击败 Wedge";
            case 6 -> opened.contains("frozen") ? "探索船长室，从舰桥开启返程门"
                    : roomsClear ? "用喷灯融化船顶舱口" : "清空船员区黑狐，用喷灯融化船顶舱口";
            default -> "沿捷径返回 H 区撤离";
        };
    }
}
