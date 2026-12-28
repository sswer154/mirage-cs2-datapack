package com.sandrone.cs2ai;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class RaidDeploymentRegression {
    private static final UUID MATCH = new UUID(0x123456789L, 1113);
    private static final LocalDate DATE = LocalDate.of(2026, 12, 27);
    private static int count;

    private static void check(boolean valid, String purpose) {
        if (!valid) throw new AssertionError(purpose);
        count++;
    }

    private static RaidDeployment.Config read(JsonObject obj) {
        return new Gson().fromJson(obj, RaidDeployment.Config.class);
    }

    static void verify(JsonObject data) throws Exception {
        var config = JsonParser.parseString(Files.readString(Path.of(
                "../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/encounters.json"))).getAsJsonObject();
        var defaults = read(config);
        check(defaults.enabled() && defaults.deployments() && defaults.events(), "pack defaults");
        var outcomes = new HashSet<Integer>();
        for (int i = 0; i < 200; i++) {
            var selected = RaidDeployment.events(defaults, i);
            check(selected.equals(RaidDeployment.events(defaults, i)), "replay");
            check(new HashSet<>(selected).size() == selected.size() && selected.size() <= 2, "unique per stage");
            outcomes.add(selected.size());
        }
        check(outcomes.equals(java.util.Set.of(0, 1, 2)), "event distribution");
        for (int party = 1; party <= 4; party++) {
            var zones = RaidZones.read(data, party);
            var formations = new java.util.HashMap<String, HashSet<List<Vec3>>>();
            for (var key : RaidDeployment.FORMATIONS) {
                config.addProperty("forceFormation", key);
                var plan = RaidDeployment.roll(read(config), data, zones, MATCH, DATE);
                for (var zone : zones) {
                    var line = plan.selected(zone.id());
                    check(line != null && line.name().equals(key), "preset " + zone.id() + "/" + key);
                    var positions = line.units().stream().map(RaidZones.Placement::pos).toList();
                    check(positions.size() == zone.placements().size() && new HashSet<>(positions).size() == positions.size(),
                            "team size and unique posts");
                    formations.computeIfAbsent(zone.id(), ignored -> new HashSet<>()).add(positions);
                    for (int i = 0; i < positions.size(); i++) {
                        var old = zone.placements().get(i);
                        var next = line.units().get(i);
                        check(next.role() == old.role() && next.pos().y == old.pos().y
                                && zone.bounds().contains(next.pos()), "preserve roster and deck");
                        if (old.role() == BotRole.WEDGE || old.role() == BotRole.KNIGHT)
                            check(next.pos().equals(old.pos()), "keep boss");
                        if (zone.id().equals(RaidDeployment.BEND)) check(next.pos().y == 68, "B1 only");
                        if (line.first().containsKey(i)) check(zone.bounds().contains(line.first().get(i)), "opening patrol");
                    }
                }
            }
            check(formations.size() == 7 && formations.values().stream().allMatch(layouts -> layouts.size() == 3),
                    "three distinct layouts at party size " + party);
        }

        var nodes = RaidZones.read(data, 4);
        config.addProperty("forceFormation", "");
        config.addProperty("weekly", true);
        var weekly = read(config);
        long week = RaidDeployment.drawSeed(weekly, MATCH, DATE, "v3");
        check(week == RaidDeployment.drawSeed(weekly, UUID.randomUUID(), DATE.minusDays(6), "v3"), "same ISO week");
        check(week != RaidDeployment.drawSeed(weekly, MATCH, DATE.plusDays(1), "v3"), "next week");
        check(week != RaidDeployment.drawSeed(weekly, MATCH, DATE, "v4"), "map version");
        config.addProperty("seed", 1113L);
        config.add("forceEvents", JsonParser.parseString("[\"rescue\",\"blackout\"]"));
        var a = RaidDeployment.roll(read(config), data, nodes, MATCH, DATE);
        var b = RaidDeployment.roll(read(config), data, nodes, new UUID(7, 2), DATE.plusDays(20));
        check(a.describe().equals(b.describe()), "fixed override");
        check(a.signals().selected().equals(List.of("rescue", "blackout")) && a.signals().breakers().size() == 2
                && a.signals().lamps().size() == 260, "both power switches and registered lamps");
        config.addProperty("deployments", false);
        var off = RaidDeployment.roll(read(config), data, nodes, MATCH, DATE);
        check(off.selected(RaidDeployment.BEND) == null && off.signals().equals(a.signals()), "events alone");
        config.addProperty("events", false);
        check(RaidDeployment.roll(read(config), data, nodes, MATCH, DATE).signals().selected().isEmpty(), "no events");
        config.addProperty("deployments", true);
        config.addProperty("forceFormation", "deep");
        var custom = data.deepCopy();
        custom.getAsJsonArray("botZones").get(3).getAsJsonObject().getAsJsonArray("spawns").get(0)
                .getAsJsonObject().add("pos", JsonParser.parseString("[-19.5,68,-96.5]"));
        var safe = RaidDeployment.roll(read(config), custom, RaidZones.read(custom, 4), MATCH, DATE);
        check(safe.selected(RaidDeployment.BEND) == null && safe.selected(RaidDeployment.ENGINE) != null, "local fallback");
        check(a.signals().selected().size() == 2, "existing draw frozen after reload");

        var roam = new RaidRoam();
        var point = new Vec3(6.5, 68, .5);
        var forbidden = new Vec3(3.5, 68, .5);
        roam.opening(List.of(forbidden, point));
        var goal = roam.next(new AABB(0, 68, 0, 8, 71, 8), new Vec3(.5, 68, .5), 1, 4,
                RandomSource.create(1280), forbidden::equals, p -> true);
        check(point.equals(goal), "skip unsafe waypoint");
        check(RaidDeployment.original().signals().selected().isEmpty(), "missing optional pack");
        var area = new AABB(0, 68, 0, 8, 71, 8);
        var start = new Vec3(.5, 68, .5);
        var rng = RandomSource.create(1113);
        roam.opening(List.of(point, forbidden));
        check(point.equals(roam.next(area, start, 1, 9, rng, p -> false, p -> true, null, true)), "convoy first post");
        check(roam.next(area, point, 1, 10, rng, p -> false, p -> true, null, true) == null
                && roam.dwelling(10), "convoy pauses on arrival");
        roam.reset();
        check(forbidden.equals(roam.next(area, start, 1, 14, rng, p -> false, p -> true, null, true)),
                "do not backtrack after combat during dwell");
        check(RaidEvents.CHANNEL == 60
                && RaidEvents.WINDOW == 2400 && RaidEvents.SUPPORT == 120, "interaction timing");
        System.out.println("RaidDeploymentRegression passed " + count);
    }
}
