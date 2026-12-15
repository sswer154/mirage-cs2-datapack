package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.entity.EquipmentSlot;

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

    private static void spawnEquipment() {
        RaidDoorRegression.bootstrap();
        var registries = VanillaRegistries.createLookup();
        int[] tiers = {0, 4, 4, 5, 6};
        int[] helmets = {0, 24, 24, 32, 39};
        int[] body = {0, 39, 39, 51, 63};
        var slots = EnumSet.noneOf(EquipmentSlot.class);
        for (var slot : RaidArmor.SLOTS) check(slots.add(slot), "duplicate armor slot " + slot);
        check(slots.equals(EnumSet.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)),
                "full suit");
        for (var role : BotRole.values()) {
            int index = role.ordinal();
            check(role.armorTier == tiers[index], role + " armor tier");
            for (var slot : slots) {
                var piece = RaidZones.spawnArmor(role, slot, registries);
                check(piece.isEmpty() == (role == BotRole.ROGUE), role + " spawn " + slot);
                if (piece.isEmpty()) continue;
                check(RaidArmor.tier(piece) == tiers[index], role + " tier " + slot);
                int expected = slot == EquipmentSlot.HEAD ? helmets[index] : body[index];
                check(piece.getDamageValue() == expected, role + " initial wear " + slot);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        RaidHitEligibilityRegression.verify();
        spawnEquipment();
        var data = JsonParser.parseString(Files.readString(Path.of(
                "../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/raid_v3.json"))).getAsJsonObject();
        var names = List.of("BotZoneMash_t1", "BotZoneEngineCenter", "BotZoneStern", "BotZoneKorr_t2",
                "BotZoneChain", "BotZoneWedge", "BotZoneRooms");
        int[][] sizes = {{10, 4, 3, 5, 3, 4, 4}, {11, 6, 4, 6, 3, 5, 5},
                         {12, 8, 5, 7, 3, 6, 6}, {13, 8, 5, 8, 3, 6, 6}};
        int[] stages = {1, 2, 3, 4, 4, 5, 6};
        int[] totals = {33, 40, 47, 49};
        int[] knightHealth = {28, 32, 36, 41};
        for (int p = 1; p <= 4; p++) {
            int[] health = {20, knightHealth[p - 1], 24, 34, 140};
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
                    check(unit.role().health(p) == health[expected.ordinal()], "spawn health " + p + "/" + expected);
                    check(plan.stream().filter(z -> z.bounds().contains(unit.pos())).count() == 1, "exclusive zone");
                    check(RaidCombat.inZone(List.of("cs2_zone." + zone.id()), zone.id()), "same zone");
                    check(!RaidCombat.inZone(List.of("cs2_zone." + names.get((i + 1) % names.size())), zone.id()), "peer");
                    sum++;
                }
            }
            check(sum == totals[p - 1], "total " + p);
            check(plan.get(3).bounds().contains(-16.5, 72.5, -55.5), "west uturn deck");
            var bend = plan.get(3);
            check(bend.bounds().contains(-19.5, 72, -65.5) && bend.bounds().contains(.5, 72, -63.5)
                    && bend.bounds().contains(17.5, 72, -58.5)
                    && !bend.bounds().contains(-12, 75, -69), "cover the turn and return without the upper landing");
            check(bend.placements().stream().anyMatch(u -> u.pos().distanceToSqr(-18.5, 72, -64.5) <= 16)
                    && bend.placements().stream().anyMatch(u -> u.pos().x >= 0 && u.pos().x < 12 && u.pos().z < -62)
                    && bend.placements().stream().anyMatch(u -> u.pos().x >= 14 && u.pos().z > -60),
                    "even solo has a bend, corridor and return contact");
            var slope = RaidRules.pos(data.getAsJsonObject("checkpoints").getAsJsonObject("slope").getAsJsonArray("feet"));
            for (var unit : plan.get(3).placements()) {
                double dist = Math.hypot(unit.pos().x - (slope.getX() + 0.5), unit.pos().z - (slope.getZ() + 0.5));
                check(dist >= 11.0, "uturn spawn too close to S10 stairs: " + unit.pos() + " dist=" + dist);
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
    }
}
