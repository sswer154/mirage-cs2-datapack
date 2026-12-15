package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class RaidZonesRegression {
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

    public static void main(String[] args) throws Exception {
        var data = JsonParser.parseString(Files.readString(Path.of(
                "../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/raid_v3.json"))).getAsJsonObject();
        var names = List.of("BotZoneMash_t1", "BotZoneEngineCenter", "BotZoneStern", "BotZoneKorr_t2",
                "BotZoneChain", "BotZoneWedge", "BotZoneRooms");
        int[][] sizes = {{10, 4, 3, 5, 3, 4, 4}, {11, 6, 4, 6, 3, 5, 5},
                         {12, 8, 5, 7, 3, 6, 6}, {13, 8, 5, 8, 3, 6, 6}};
        int[] stages = {1, 2, 3, 4, 4, 5, 6};
        int[] totals = {33, 40, 47, 49};
        for (int p = 1; p <= 4; p++) {
            var plan = RaidZones.read(data, p);
            check(plan.size() == names.size(), "zone count");
            int sum = 0;
            for (int i = 0; i < names.size(); i++) {
                var zone = plan.get(i);
                check(zone.id().equals(names.get(i)) && zone.stage() == stages[i], "route " + zone);
                check(zone.placements().size() == sizes[p - 1][i], "size " + p + "/" + i);
                for (var unit : zone.placements()) {
                    var expected = switch (i) {
                        case 0 -> unit == zone.placements().getFirst() ? BotRole.KNIGHT : BotRole.ROGUE;
                        case 5 -> unit == zone.placements().getFirst() ? BotRole.WEDGE : BotRole.BLACK_DIV_ELITE;
                        default -> BotRole.BLACK_DIV;
                    };
                    check(unit.role() == expected, "role " + unit);
                    check(plan.stream().filter(z -> z.bounds().contains(unit.pos())).count() == 1, "exclusive zone");
                    check(RaidCombat.inZone(List.of("cs2_zone." + zone.id()), zone.id()), "same zone");
                    check(!RaidCombat.inZone(List.of("cs2_zone." + names.get((i + 1) % names.size())), zone.id()), "peer");
                    sum++;
                }
            }
            check(sum == totals[p - 1], "total " + p);
            check(plan.get(3).bounds().contains(-16.5, 72.5, -55.5), "west uturn deck");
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
    }
}
