package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.HashMap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.BlockPos;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.EquipmentSlot;

public final class RaidZonesRegression {
    private static void legacyPatrol(JsonObject base) {
        var offset = new BlockPos(1028, -19, -2912);
        var copy = base.deepCopy();
        var list = copy.getAsJsonArray("botZones");
        var stern = RaidZoneUpgrade.translated(list.get(2).getAsJsonObject(), offset);
        var old = stern.deepCopy();
        old.remove("patrolPoints");
        old.getAsJsonObject("aabb").getAsJsonArray("max").set(1, new com.google.gson.JsonPrimitive(60));
        list.set(2, old);
        var custom = list.get(5).getAsJsonObject();
        custom.add("patrolPoints", JsonParser.parseString("[[0,80,71]]"));
        var expected = custom.deepCopy();
        RaidZoneUpgrade.upgrade(copy, base, offset);
        check(stern.equals(list.get(2)), "old translated stern raised to y=65 and patrol added");
        check(expected.equals(list.get(5)), "custom patrol is not replaced");
        check(stern.getAsJsonArray("patrolPoints").get(0).equals(JsonParser.parseString("[1023,57,-3000]")),
                "patrol points shifted once");
    }

    private static void legacyWedge(JsonObject base) {
        var stock = base.getAsJsonArray("botZones").get(5).getAsJsonObject();
        var old = stock.deepCopy();
        var spawn = old.getAsJsonArray("spawns").get(3).getAsJsonObject();
        spawn.add("feet", JsonParser.parseString("[11,80,46]"));
        spawn.add("pos", JsonParser.parseString("[11.5,80,46.5]"));
        spawn.addProperty("yaw", 170);
        old.getAsJsonArray("patrolPoints").set(3, spawn.get("feet").deepCopy());
        for (var offset : List.of(BlockPos.ZERO, new BlockPos(1028, -19, -2912))) {
            var map = base.deepCopy();
            var zones = map.getAsJsonArray("botZones");
            zones.set(5, RaidZoneUpgrade.translated(old, offset));
            var custom = map.deepCopy();
            custom.getAsJsonArray("botZones").get(5).getAsJsonObject().getAsJsonArray("spawns")
                    .get(3).getAsJsonObject().addProperty("yaw", 33);
            var expected = custom.deepCopy();
            RaidZoneUpgrade.upgrade(custom, base, offset);
            check(custom.equals(expected), "preserve custom east corridor post " + offset);
            RaidZoneUpgrade.upgrade(map, base, offset);
            RaidZoneUpgrade.upgrade(map, base, offset);
            check(zones.get(5).equals(RaidZoneUpgrade.translated(stock, offset)), "migrate stairs once " + offset);
        }
    }

    private static void crewStairs(JsonObject base) {
        for (int n = 1; n <= 4; n++) {
            var zone = RaidZones.read(base, n).stream().filter(z -> z.id().equals("BotZoneRooms")).findFirst().orElseThrow();
            check(zone.placements().size() == 5 && zone.placements().stream().allMatch(p -> p.pos().y == 96), "crew top only");
            for (var delta : List.of(BlockPos.ZERO, new BlockPos(1028, -19, -2912))) {
                var offset = Vec3.atLowerCornerOf(delta);
                var bounds = zone.bounds().move(offset);
                var bottom = offset.add(3.5, 92, 66.5);
                var posts = new java.util.HashSet<Vec3>();
                var simple = RaidDoorRegression.grid(java.util.Map.of());
                var cells = new HashMap<BlockPos, BlockState>();
                for (int z = 65; z <= 67; z++) {
                    cells.put(delta.offset(-3, 92, z), Blocks.SPRUCE_SLAB.defaultBlockState());
                    cells.put(delta.offset(3, 95, z), Blocks.SPRUCE_SLAB.defaultBlockState());
                }
                var rebuilt = RaidDoorRegression.grid(cells);
                var eastPosts = new java.util.HashSet<Vec3>();
                check(!bounds.contains(bottom) && RaidCrewStairs.at(simple, delta, bounds.inflate(1), 0) == null, "no wider activation");
                for (int i = 0; i < 5; i++) {
                    var east = RaidCrewStairs.at(rebuilt, delta, bounds, i);
                    var lower = offset.add(-5.5, 92, 66.5);
                    check(east.eastTop() && eastPosts.add(east.post()) && bounds.contains(east.post())
                            && east.post().x >= offset.x + 6.5 && east.post().x < offset.x + 8, "five east approaches");
                    check(east.contains(lower) && !east.contains(offset.add(6, 92, 66))
                            && !east.contains(offset.add(-6, 92, 70)), "rebuilt landing only on the west");
                    check(east.pursue(true, true, RaidPairs.Duty.SEARCH, lower)
                            && !east.pursue(false, true, RaidPairs.Duty.SEARCH, lower)
                            && !east.pursue(true, true, RaidPairs.Duty.HOLD, lower), "rebuilt search roles");
                    check(east.waypoint(offset.add(-5.5, 96, 66.5), lower).equals(east.post())
                            && east.waypoint(lower, east.post()).equals(east.post()), "east approach and return");
                    for (double x = east.post().x; x >= offset.x + 3; x -= .25) {
                        var committed = new Vec3(x, east.post().y, east.post().z);
                        check(east.waypoint(committed, lower).equals(lower), "no turn back at east lip");
                    }
                    var stairs = RaidCrewStairs.at(simple, delta, bounds, i);
                    check(posts.add(stairs.post()) && bounds.contains(stairs.post()), "separate upper posts");
                    check(stairs.post().x <= offset.x - 5.5 && stairs.post().x >= offset.x - 7.5,
                            "return target clears final slab and stops before upper wall");
                    check(!stairs.contains(offset.add(3, 91.5, 66)) && !stairs.contains(offset.add(2, 92, 70))
                            && !stairs.contains(offset.add(-6, 92, 65)), "only flight and landing");
                    for (int lane = 65; lane <= 67; lane++) {
                        check(stairs.contains(offset.add(-2.5, 95.5, lane + .5))
                                && stairs.contains(offset.add(-2.5, 95, lane + .5)), "slab and path node");
                    }
                    check(stairs.slowApproach(bottom) && stairs.slowApproach(offset.add(-5.5, 96, 66))
                            && !stairs.slowApproach(offset.add(-13, 96, 66)), "brake at stair lip only");
                    var search = RaidPairs.Duty.SEARCH;
                    check(stairs.pursue(true, true, search, bottom) && !stairs.pursue(false, true, search, bottom)
                            && !stairs.pursue(true, false, search, bottom) && !stairs.pursue(true, true, search, null)
                            && !stairs.pursue(true, true, RaidPairs.Duty.HOLD, bottom), "crew pursuit permissions");
                    check(stairs.waypoint(offset.add(7, 96, 64), bottom).equals(stairs.post())
                            && stairs.waypoint(stairs.post(), bottom).equals(bottom)
                            && stairs.waypoint(bottom, stairs.post()).equals(stairs.post()), "approach and return");
                    for (double x = stairs.post().x; x <= offset.x - 2; x += .25) {
                        var committed = new Vec3(x, stairs.post().y, stairs.post().z);
                        check(stairs.waypoint(committed, bottom).equals(bottom), "do not turn back for a rear post");
                    }
                }
            }
        }
    }

    private static void legacyTopDeck(JsonObject base) {
        var offset = new BlockPos(1028, -19, -2912);
        var old = JsonParser.parseString("""
                {"zoneId":"BotZoneRooms","name":"会议室与船员舱","stage":6,"aabb":{"min":[-21,88,32],"max":[21,99,78]},"counts":[4,5,6,6],"selection":"first N positions including boss","spawns":[{"id":"BotZoneRooms_01","role":"black_division","feet":[11,88,49],"pos":[11.5,88,49.5],"yaw":180},
                {"id":"BotZoneRooms_02","role":"black_division","feet":[-6,88,57],"pos":[-5.5,88,57.5],"yaw":-120},
                {"id":"BotZoneRooms_03","role":"black_division","feet":[-11,92,53],"pos":[-10.5,92,53.5],"yaw":-170},
                {"id":"BotZoneRooms_04","role":"black_division","feet":[11,96,57],"pos":[11.5,96,57.5],"yaw":180},
                {"id":"BotZoneRooms_05","role":"black_division","feet":[11,92,63],"pos":[11.5,92,63.5],"yaw":130},
                {"id":"BotZoneRooms_06","role":"black_division","feet":[-10,96,69],"pos":[-9.5,96,69.5],"yaw":-110}]}
                """).getAsJsonObject();
        var stock = base.getAsJsonArray("botZones").get(6).getAsJsonObject();
        var expected = RaidZoneUpgrade.translated(stock, offset);
        var preview = expected.deepCopy();
        preview.add("counts", JsonParser.parseString("[4,5,6,6]"));
        for (var source : List.of(RaidZoneUpgrade.translated(old, offset), preview)) {
            var pack = base.deepCopy();
            pack.getAsJsonArray("botZones").set(6, source);
            pack.add("enemyTotals", JsonParser.parseString("[33,40,47,49]"));
            var custom = pack.deepCopy();
            custom.getAsJsonArray("botZones").get(6).getAsJsonObject().getAsJsonArray("spawns")
                    .get(0).getAsJsonObject().addProperty("yaw", 42);
            var saved = custom.deepCopy();
            RaidZoneUpgrade.upgrade(custom, base, offset);
            check(custom.equals(saved), "custom translated spawn preserved");
            RaidZoneUpgrade.upgrade(pack, base, offset);
            RaidZoneUpgrade.upgrade(pack, base, offset);
            check(pack.getAsJsonArray("botZones").get(6).equals(expected), "translated rooms migrated once");
            check(pack.get("enemyTotals").equals(base.get("enemyTotals")), "translated totals corrected once");
            for (int p = 1; p <= 4; ++p) {
                var team = RaidZones.read(pack, p).get(6);
                check(team.placements().size() == 5 && team.placements().stream().allMatch(u -> u.pos().y == 77),
                        "translated top floor party " + p);
            }
        }
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static void reject(JsonObject data, int players) {
        try {
            RaidZones.read(data, players);
            throw new AssertionError("invalid plan accepted");
        } catch (IllegalArgumentException expected) {
            // Validation runs before the first entity can be created.
        }
    }

    private static void spawnEquipment() {
        var registries = VanillaRegistries.createLookup();
        int[] tiers = {0, 4, 4, 5, 6, 5, 6, 0, 4, 0, 5, 5, 5, 4, 5};
        int[] helmets = {0, 24, 24, 32, 39, 32, 39, 0, 24, 0, 32, 32, 32, 24, 32};
        int[] body = {0, 39, 39, 51, 63, 51, 63, 0, 39, 0, 51, 51, 51, 39, 51};
        var slots = EnumSet.noneOf(EquipmentSlot.class);
        for (var slot : RaidArmor.SLOTS) check(slots.add(slot), "duplicate armor slot " + slot);
        check(slots.equals(EnumSet.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)),
                "full suit");
        for (var role : BotRole.values()) {
            int index = role.ordinal();
            check(role.armorTier == tiers[index], role + " armor tier");
            for (var slot : slots) {
                var piece = RaidZones.spawnArmor(role, slot, registries);
                check(piece.isEmpty() == (role.armorTier == 0), role + " spawn " + slot);
                if (piece.isEmpty()) continue;
                check(RaidArmor.tier(piece) == tiers[index], role + " tier " + slot);
                int expected = slot == EquipmentSlot.HEAD ? helmets[index] : body[index];
                check(piece.getDamageValue() == expected, role + " initial wear " + slot);
            }
        }
    }

    private static void bendFallback() {
        var box = new AABB(-2, 68, -2, 3, 72, 3);
        var start = new Vec3(.5, 68, .5);
        var across = start.add(2, 0, 0);
        var flat = RaidDoorRegression.grid(java.util.Map.of());
        check(BotNavigation.bendFallback(flat, start, box, p -> p.x != 1.5, across::equals) == null,
                "occupied point cannot displace a bot through the wall");
        check(BotNavigation.bendFallback(flat, start, box, p -> true, p -> p.y != 68) == null, "no deck change");
        check(BotNavigation.bendFallback(flat, start, box.move(-2, 0, 0), p -> true, across::equals) == null,
                "stay in the assigned zone");
        check(across.equals(BotNavigation.bendFallback(flat, start, box, p -> true, across::equals)),
                "free spot on a connected deck");
        var base = BlockPos.containing(start);
        var slab = Blocks.SPRUCE_SLAB.defaultBlockState();
        var path = RaidDoorRegression.grid(java.util.Map.of(base, slab, base.east(), slab, base.east(2), slab));
        var target = across.add(0, .5, 0);
        check(target.equals(BotNavigation.bendFallback(path, start.add(0, .5, 0), box,
                p -> BotNavigation.hasFooting(path, p), target::equals)), "connected lower slab fallback");
        var gap = RaidDoorRegression.grid(java.util.Map.of(base, slab, base.east(2), slab));
        check(BotNavigation.bendFallback(gap, start.add(0, .5, 0), box, p -> true, target::equals) == null,
                "bend fallback never crosses between decks to reach a slab");
    }

    private static void shift(com.google.gson.JsonElement node, BlockPos offset) {
        if (node.isJsonObject()) {
            node.getAsJsonObject().entrySet().forEach(entry -> shift(entry.getValue(), offset));
        } else if (node.isJsonArray()) {
            var a = node.getAsJsonArray();
            if (a.size() == 3 && a.get(0).isJsonPrimitive()) {
                a.set(0, new com.google.gson.JsonPrimitive(a.get(0).getAsDouble() + offset.getX()));
                a.set(1, new com.google.gson.JsonPrimitive(a.get(1).getAsDouble() + offset.getY()));
                a.set(2, new com.google.gson.JsonPrimitive(a.get(2).getAsDouble() + offset.getZ()));
            } else a.forEach(child -> shift(child, offset));
        }
    }

    private static void wedgeRoamFilter(JsonObject data) {
        for (var offset : List.of(BlockPos.ZERO, new BlockPos(1028, -19, -2912))) {
            var map = data.deepCopy();
            if (!offset.equals(BlockPos.ZERO)) {
                shift(map.getAsJsonArray("gates"), offset);
                shift(map.getAsJsonObject("interactions").getAsJsonObject("engine_keycard"), offset);
                shift(map.getAsJsonArray("botZones"), offset);
            }
            var excluded = RaidZones.wedgeRoamExcluded(map);
            check(excluded.size() == 2, "wedge exclusion boxes " + offset);
            var wedgeZone = RaidZones.read(map, 4).get(5);
            check(wedgeZone.id().equals("BotZoneWedge"), "wedge zone index");
            check(wedgeZone.patrolPoints().size() == 20, "raw patrol points untouched");
            check(wedgeZone.placements().stream().anyMatch(u -> u.role() == BotRole.BLACK_DIV_ELITE
                    && u.pos().equals(new Vec3(offset.getX() + 1.5, offset.getY() + 80.0, offset.getZ() + 66.5))),
                    "elite BotZoneWedge_04 in stairwell");
            var filtered = RaidZones.filterWedgePatrol(wedgeZone.patrolPoints(), excluded);
            check(filtered.size() == 20 && filtered.contains(Vec3.atBottomCenterOf(offset.offset(1, 80, 66))),
                    "stairwell patrol retained, got " + filtered.size());
            var room = RaidShipDoors.read(map).bendToolRoom();
            for (var p : List.of(offset.offset(1, 68, -111), offset.offset(2, 69, -111),
                    offset.offset(-14, 68, -106), offset.offset(4, 71, -82))) {
                check(room.contains(Vec3.atBottomCenterOf(p)), "bend interior " + p);
            }
            for (var p : List.of(offset.offset(2, 68, -112), offset.offset(1, 72, -111),
                    offset.offset(5, 68, -96), offset.offset(-15, 69, -96))) {
                check(!room.contains(Vec3.atBottomCenterOf(p)), "bend outer route " + p);
            }
            for (var z : RaidZones.read(map, 4)) if (z.id().equals("BotZoneKorr_t2")) {
                check(z.placements().stream().noneMatch(p -> room.contains(p.pos())), "outside spawns");
            }
            var entrance = RaidShipDoors.read(map).chainApproach();
            for (var p : List.of(offset.offset(10, 80, 33), offset.offset(11, 80, 36), offset.offset(21, 83, 42))) {
                check(entrance.contains(Vec3.atBottomCenterOf(p)), "guard entrance " + p);
            }
            for (var p : List.of(offset.offset(1, 80, 66), offset.offset(11, 80, 43), offset.offset(11, 84, 36))) {
                check(!entrance.contains(Vec3.atBottomCenterOf(p)), "allow stairwell, inner passage and 4F " + p);
            }
            check(filtered.stream().noneMatch(entrance::contains), "no patrol into entrance");
            check(filtered.contains(new Vec3(offset.getX() + 0.5, offset.getY() + 80.0, offset.getZ() + 50.5))
                    && filtered.contains(new Vec3(offset.getX() + 10.5, offset.getY() + 80.0, offset.getZ() + 76.5))
                    && filtered.contains(new Vec3(offset.getX() - 10.5, offset.getY() + 80.0, offset.getZ() + 46.5))
                    && filtered.contains(new Vec3(offset.getX() + 11.5, offset.getY() + 84.0, offset.getZ() + 58.5)),
                    "other 3F/4F patrol points preserved");
            for (var point : List.of(
                    new Vec3(11.5, 80.0, 46.5),
                    new Vec3(10.5, 80.0, 36.5), new Vec3(11.5, 80.0, 36.5),
                    new Vec3(10.5, 80.0, 37.5), new Vec3(12.5, 80.0, 55.5), new Vec3(11.5, 80.0, 71.5),
                    new Vec3(10.5, 80.0, 33.5), new Vec3(21.5, 80.0, 35.5))) {
                var shifted = point.add(offset.getX(), offset.getY(), offset.getZ());
                check(excluded.stream().anyMatch(box -> box.contains(shifted)), "excluded point " + shifted);
            }
            check(filtered.stream().noneMatch(p -> excluded.stream().anyMatch(box -> box.contains(p))),
                    "no excluded point remains for Wedge");
            for (var point : List.of(
                    new Vec3(0.5, 80.0, 50.5),
                    new Vec3(10.5, 80.0, 76.5),
                    new Vec3(-10.5, 80.0, 46.5),
                    new Vec3(11.5, 84.0, 58.5))) {
                var shifted = point.add(offset.getX(), offset.getY(), offset.getZ());
                check(excluded.stream().noneMatch(box -> box.contains(shifted)), "allowed point " + shifted);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        RaidDoorRegression.bootstrap();
        bendFallback();
        RaidHitEligibilityRegression.verify();
        spawnEquipment();
        var data = JsonParser.parseString(Files.readString(Path.of(
                "../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/raid_v3.json"))).getAsJsonObject();
        RaidDeploymentRegression.verify(data);
        wedgeRoamFilter(data);
        var names = List.of("BotZoneMash_t1", "BotZoneEngineCenter", "BotZoneStern", "BotZoneKorr_t2",
                "BotZoneChain", "BotZoneWedge", "BotZoneRooms");
        legacyTopDeck(data);
        crewStairs(data);
        legacyPatrol(data);
        legacyWedge(data);
        int[][] sizes = {{10, 4, 3, 5, 3, 4, 5}, {11, 6, 4, 6, 3, 5, 5},
                         {12, 8, 5, 7, 3, 6, 5}, {13, 8, 5, 8, 3, 6, 5}};
        int[] stages = {1, 2, 3, 4, 4, 5, 6};
        int[] totals = {34, 40, 46, 48};
        int[] knightHealth = {28, 32, 36, 41};
        for (int p = 1; p <= 4; p++) {
            int[] health = {20, knightHealth[p - 1], 24, 34, 140};
            var plan = RaidZones.read(data, p);
            check(plan.size() == names.size(), "zone count");
            int sum = 0;
            for (int i = 0; i < names.size(); i++) {
                var zone = plan.get(i);
                check(zone.id().equals(names.get(i)) && zone.stage() == stages[i], "route " + zone);
                for (int stage = 1; stage <= 7; stage++) {
                    boolean expected = stage == 3 && (i == 2 || i == 3) || stage == 5 && i == 5;
                    check(RaidZones.activatedAt(stage, zone.id()) == expected, "alarm " + stage + "/" + i);
                }
                check(zone.placements().size() == sizes[p - 1][i], "size " + p + "/" + i);
                for (var unit : zone.placements()) {
                    var expected = switch (i) {
                        case 0 -> unit == zone.placements().getFirst() ? BotRole.KNIGHT : BotRole.ROGUE;
                        case 5 -> unit == zone.placements().getFirst() ? BotRole.WEDGE : BotRole.BLACK_DIV_ELITE;
                        default -> BotRole.BLACK_DIV;
                    };
                    check(unit.role() == expected, "role " + unit);
                    check(unit.role().health(p) == health[expected.ordinal()], "spawn health " + p + "/" + expected);
                    check(plan.stream().filter(z -> z.bounds().contains(unit.pos())).count() == 1, "exclusive zone");
                    check(RaidCombat.inZone(List.of("cs2_zone." + zone.id()), zone.id()), "same zone");
                    check(!RaidCombat.inZone(List.of("cs2_zone." + names.get((i + 1) % names.size())), zone.id()), "peer");
                    if (zone.id().equals("BotZoneEngineCenter")) {
                        check((unit.pos().y == 68.0 || unit.pos().y == 72.0) && unit.pos().z <= -23.5,
                                "EngineHide spawn must sit on y=68/72 aft/side deck: " + unit.pos());
                    }
                    if (zone.id().equals("BotZoneRooms")) {
                        check(unit.pos().y == 96.0, "top-deck BotZoneRooms spawn must stay on y=96: " + unit.pos());
                    }
                    sum++;
                }
                if (zone.id().equals("BotZoneStern")) {
                    check(zone.bounds().contains(0.5, 80.5, -90.5) && zone.bounds().contains(0.5, 84.5, -90.5),
                            "BotZoneStern must cover y=80..84 crates/jumps");
                    check(!zone.patrolPoints().isEmpty() && zone.patrolPoints().stream().allMatch(pt -> pt.z <= -80.0),
                            "BotZoneStern patrol points stay on helipad body");
                }
                if (zone.id().equals("BotZoneWedge")) {
                    check(zone.placements().stream().anyMatch(u -> u.pos().equals(new Vec3(0.5, 80.0, 71.5)))
                            && zone.placements().stream().anyMatch(u -> u.pos().equals(new Vec3(-4.5, 80.0, 64.5))),
                            "BotZoneWedge solo roster must cover kitchen and dining room");
                    check(zone.patrolPoints().contains(new Vec3(0.5, 80.0, 71.5))
                            && zone.patrolPoints().contains(new Vec3(-4.5, 80.0, 64.5)),
                            "BotZoneWedge patrol points must include kitchen and dining room");
                }
            }
            for (var offset : List.of(BlockPos.ZERO, new BlockPos(1028, -19, -2912))) {
                var engBox = AABB.encapsulatingFullBlocks(offset.offset(-18, 56, -39), offset.offset(18, 75, 6));
                for (int z : new int[]{5, 0, -10}) {
                    check(!RaidZones.engineMidpoint(engBox, new Vec3(offset.getX() + .5, offset.getY() + 72, offset.getZ() + z + .5)),
                            "engine entry must not trigger mid-spawn at z=" + z);
                }
                for (int z : new int[]{-15, -20, -35}) {
                    check(RaidZones.engineMidpoint(engBox, new Vec3(offset.getX() + .5, offset.getY() + 68, offset.getZ() + z + .5)),
                            "engine midpoint must trigger spawn at z=" + z);
                }
            }
            check(sum == totals[p - 1], "total " + p);
            var bend = plan.get(3);
            var rules = new RaidRules(data, 0);
            rules.stage = 3;
            // Both stairs descend one more deck from the S10 landing to the same B1 passage.
            for (int side : new int[] {-1, 1}) {
                var landing = new BlockPos(16 * side, 68, -92);
                check(rules.walk(landing) == 4 && bend.bounds().contains(landing.getBottomCenter()),
                        "B1 stair entry " + side);
                check(!bend.bounds().contains(16 * side, 72, -87)
                        && !bend.bounds().contains(16 * side, 76, -101), "exclude 1F and helipad");
                check(bend.placements().stream().anyMatch(u -> u.pos().x * side >= 16 && u.pos().z > -102)
                        && bend.placements().stream().anyMatch(u -> u.pos().x * side >= 16 && u.pos().z < -110),
                        "both entrances and turns even in solo " + side);
            }
            check(!bend.bounds().contains(1.5, 72, -63.5)
                    && bend.placements().stream().anyMatch(u -> Math.abs(u.pos().x) < 4 && u.pos().z < -112),
                    "B1 stern crossing, not the old engine-side corridor");
            var helipad = RaidRules.pos(data.getAsJsonObject("checkpoints").getAsJsonObject("helipad")
                    .getAsJsonArray("feet"));
            for (var unit : bend.placements()) {
                var pos = unit.pos();
                check(pos.y == helipad.getY() - 8 && Math.abs(pos.z - helipad.getZ()) <= 20,
                        "spawn under the helipad " + pos);
            }
            check(!plan.get(3).bounds().contains(17.5, 80.5, 25.5)
                    && plan.get(4).bounds().contains(17.5, 80.5, 25.5), "chain approach");
            System.out.println("V3-Doors raid roster P=" + p + " total=" + sum + " validated");
        }
        reject(data, 0);
        reject(data, 5);
        var bad = data.deepCopy();
        bad.getAsJsonArray("botZones").get(1).getAsJsonObject().addProperty("zoneId", names.getFirst());
        reject(bad, 1);
        bad = data.deepCopy();
        bad.getAsJsonArray("botZones").get(5).getAsJsonObject().getAsJsonArray("spawns")
                .get(0).getAsJsonObject().addProperty("role", "elite");
        reject(bad, 4);
        var withBosses = data.deepCopy();
        var spawns0 = withBosses.getAsJsonArray("botZones").get(0).getAsJsonObject().getAsJsonArray("spawns");
        spawns0.get(1).getAsJsonObject().addProperty("role", "boss_killa");
        spawns0.get(2).getAsJsonObject().addProperty("role", "boss_tagilla");
        spawns0.get(3).getAsJsonObject().addProperty("role", "boss_reshala");
        spawns0.get(4).getAsJsonObject().addProperty("role", "guard_reshala");
        spawns0.get(5).getAsJsonObject().addProperty("role", "boss_sanitar");
        spawns0.get(6).getAsJsonObject().addProperty("role", "guard_sanitar");
        spawns0.get(7).getAsJsonObject().addProperty("role", "boss_gluhar");
        spawns0.get(8).getAsJsonObject().addProperty("role", "guard_gluhar_assault");
        spawns0.get(9).getAsJsonObject().addProperty("role", "guard_gluhar_scout");
        spawns0.get(10).getAsJsonObject().addProperty("role", "guard_gluhar_security");
        var bossPlan = RaidZones.read(withBosses, 4);
        var p0 = bossPlan.getFirst().placements();
        check(p0.get(1).role() == BotRole.BOSS_KILLA
                && p0.get(2).role() == BotRole.BOSS_TAGILLA
                && p0.get(3).role() == BotRole.BOSS_RESHALA
                && p0.get(4).role() == BotRole.GUARD_RESHALA
                && p0.get(5).role() == BotRole.BOSS_SANITAR
                && p0.get(6).role() == BotRole.GUARD_SANITAR
                && p0.get(7).role() == BotRole.BOSS_GLUHAR
                && p0.get(8).role() == BotRole.GUARD_GLUHAR_ASSAULT
                && p0.get(9).role() == BotRole.GUARD_GLUHAR_SCOUT
                && p0.get(10).role() == BotRole.GUARD_GLUHAR_SECURITY, "parse all terminal boss and guard roles");
    }
}
