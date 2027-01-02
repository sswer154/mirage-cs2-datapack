package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potions;

/** Offline contracts for the shipped site, roles, objectives, resource IDs and consumables. */
public final class TerminalCampaignRegression {
    private static void check(boolean value, String reason) {
        if (!value) throw new AssertionError(reason);
    }

    private static JsonObject anchor(int x, int y, int z) {
        var site = new JsonObject();
        site.addProperty("layout", "terminal-2.2");
        site.addProperty("dimension", "minecraft:overworld");
        var point = new JsonArray();
        for (var n : List.of(x, y, z)) point.add(n);
        site.add("anchor", point);
        return site;
    }

    private static void invalid(JsonObject plan, JsonObject site) {
        try {
            new TerminalSite(plan, site);
            throw new AssertionError("unsafe placement accepted " + site);
        } catch (IllegalArgumentException expected) { }
    }

    private static void placement() throws Exception {
        var path = Path.of("../../数据包/cs2_bomb_datapack/data/cs2/terminal/campaign.json");
        var plan = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        var original = new TerminalSite(plan, anchor(910, 65, 375));
        check(original.scavSurgePercent == 20, "independent surge odds");
        var raised = plan.deepCopy();
        raised.addProperty("actorCap", 30);
        check(new TerminalSite(raised, anchor(910, 65, 375)).cap == 26, "hard encounter ceiling");
        TerminalHordeRegression.run(original);
        for (var origin : List.of(new BlockPos(3982, 65, -2697), new BlockPos(5518, 81, -2697),
                new BlockPos(-4721, 70, 3377))) {
            var port = new TerminalSite(plan, anchor(origin.getX(), origin.getY(), origin.getZ()));
            var delta = origin.subtract(original.point("spawn"));
            check(port.point("rations").equals(origin.north(4)) && port.approach("rations").equals(origin.north(3)),
                    "translated barracks tabletop");
            check(port.ticks == 54000 && port.boardingTicks == 3600 && port.cap == 26, "clock or active cap");
            check(port.zone(origin) == 1 && port.zone(origin.below(8)) == 0, "spawn floor boundary");
            check(port.zone(port.point("exit")) == 10 && port.aboard(port.feet("exit"))
                    && !port.aboard(port.feet("exit").add(4, 0, 0)), "extraction radius");
            for (var key : plan.getAsJsonObject("points").keySet()) {
                check(port.point(key).equals(original.point(key).offset(delta)), "target " + key);
                check(port.approach(key).equals(original.approach(key).offset(delta)), "interaction " + key);
                check(port.zone(port.approach(key)) > 0, "unreachable " + key);
            }
            check(port.perimeter(new BlockPos(727, 65, 480).offset(delta))
                    && port.perimeter(new BlockPos(257, 65, 540).offset(delta))
                    && !port.perimeter(origin) && !port.perimeter(port.point("exit"))
                    && !port.perimeter(new BlockPos(257, 65, 505).offset(delta)), "shore warning exclusions");
            check(port.groups.size() == 43, "squad count");
            var groups = port.groups.stream().collect(java.util.stream.Collectors.toMap(TerminalSite.Group::id, g -> g));
            TerminalRouteRegression.run(port, groups, delta);
            for (String name : List.of("garrison1", "scav1", "scav1b")) {
                var g = groups.get(name);
                check(g.phase() == TerminalMission.Step.KEY && g.center().distSqr(origin) <= g.radius() * g.radius(),
                        "missed opening " + name);
            }
            var support = groups.get("garrison1");
            check(support.spawn().size() == 4 && groups.get("scav1").spawn().size() == 3
                    && groups.get("scav1b").spawn().size() == 3, "barracks deployment budget");
            check(TerminalEncounters.barracks(support, RaidFaction.RUAF)
                    && !TerminalEncounters.barracks(support, RaidFaction.FOX)
                    && port.groups.stream().filter(g -> TerminalEncounters.barracks(g, RaidFaction.RUAF)).count() == 1,
                    "support is local to Z01");
            check(port.point("aid").equals(origin.offset(-5, 0, -1))
                    && port.approach("aid").equals(port.point("aid").north()), "aid desk");
            check(groups.get("scav1b").delay() > groups.get("scav1").delay(), "unstaggered entry");
            for (String name : List.of("civilian1", "civilian2")) {
                var civilian = groups.get(name);
                var spawn = civilian.spawn().getFirst();
                var route = civilian.paths().getFirst().stream()
                        .map(net.minecraft.world.phys.Vec3::atBottomCenterOf).toList();
                check(civilian.side().equals("civilian") && civilian.spawn().size() == 1
                        && route.size() >= 3 && spawn.distSqr(civilian.center()) >= 400, "short escape " + name);
                var escape = new TerminalEscape(route);
                escape.advance(spawn.getBottomCenter());
                for (var point : route) {
                    check(!escape.finished(), "skipped a civilian waypoint");
                    escape.advance(point);
                }
                escape.advance(spawn.getBottomCenter());
                check(escape.finished(), "civilian returned to patrol");
                var blocked = new TerminalEscape(route);
                for (int t = 0; t < 500; t++) blocked.advance(spawn.getBottomCenter());
                check(blocked.finished(), "stalled civilian keeps requesting paths");
                var pushed = new TerminalEscape(route);
                for (int t = 0; t < 500; t++) pushed.advance(spawn.getBottomCenter().add(t % 2, 0, 0));
                check(pushed.finished(), "civilian bouncing against a crowd keeps requesting paths");
            }
            var boss = groups.get("command");
            check(boss.spawn().stream().allMatch(p -> p.distSqr(port.approach("fork")) >= 16),
                    "fork blocks command deployment");
            check(port.groups.stream().noneMatch(g -> g.side().equals("civilian") && g.index() == 10),
                    "no ship civilian");
            var used = new HashSet<BlockPos>();
            var count = new java.util.HashMap<String, Integer>();
            for (int i = 0; i < port.groups.size(); i++) {
                var wave = port.groups.get(i);
                var source = original.groups.get(i);
                for (int j = 0; j < wave.spawn().size(); j++) {
                    var feet = wave.spawn().get(j);
                    check(wave.paths().get(j).equals(source.paths().get(j).stream()
                            .map(v -> v.offset(delta)).toList()), "patrol drift");
                    check(used.add(feet) && feet.equals(source.spawn().get(j).offset(delta)), "spawn collision");
                    check(port.zone(feet) == wave.index() && feet.distSqr(wave.center()) < 62 * 62, "spawn sector");
                }
                count.merge(wave.side(), wave.spawn().size(), Integer::sum);
            }
            check(count.equals(Map.of("fox", 36, "scav", 100, "garrison", 13, "civilian", 2, "boss", 7)), "roster " + count);
            check(port.groups.stream().filter(g -> "garrison".equals(g.side())
                    && TerminalGuard.assigned(g.id(), g.zone(), RaidFaction.RUAF)).mapToInt(g -> g.spawn().size()).sum() == 3,
                    "Zubr guard team after relocation");
            check(port.bosses.size() == 5 && port.bosses.containsAll(TerminalBossSquad.Z08_POOL), "single commander roll");
        }
        var site = anchor(3982, 65, -2697);
        invalid(plan, anchor(3982, 240, -2697));
        invalid(plan, anchor(3982, -52, -2697));
        invalid(plan, anchor(30000000, 65, -2697));
        var obsolete = site.deepCopy();
        obsolete.addProperty("layout", "terminal-2.1");
        invalid(plan, obsolete);
        var broken = plan.deepCopy();
        broken.getAsJsonArray("bundStairs").remove(0);
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonArray("bundStairs").get(0).getAsJsonObject().addProperty("width", 3);
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.addProperty("armoryCardPercent", 101);
        invalid(broken, site);
        for (int value : new int[]{-1, 101}) {
            broken = plan.deepCopy();
            broken.addProperty("scavSurgePercent", value);
            invalid(broken, site);
        }
        broken = plan.deepCopy();
        broken.addProperty("scavSurgePercent", 0.75);
        invalid(broken, site);
        broken.remove("scavSurgePercent");
        invalid(broken, site);
        broken = plan.deepCopy();
        for (var g : broken.getAsJsonArray("groups")) {
            if ("scav4d".equals(g.getAsJsonObject().get("id").getAsString()))
                g.getAsJsonObject().addProperty("phase", "KEY");
        }
        invalid(broken, site);
        broken = plan.deepCopy();
        for (var row : broken.getAsJsonArray("groups")) {
            var g = row.getAsJsonObject();
            if (g.get("id").getAsString().equals("scav3b")) {
                g.getAsJsonArray("spawn").remove(0);
                g.getAsJsonArray("paths").remove(0);
            }
        }
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonArray("groups").get(0).getAsJsonObject().getAsJsonArray("paths").remove(0);
        invalid(broken, site);
        broken = plan.deepCopy();
        for (var row : broken.getAsJsonArray("groups")) {
            var group = row.getAsJsonObject();
            if (!group.get("id").getAsString().equals("pier")) continue;
            var pierPath = group.getAsJsonArray("paths").get(0).getAsJsonArray();
            while (pierPath.size() > 2) pierPath.remove(pierPath.size() - 1);
        }
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonObject("fixtures").remove("lobby");
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonObject("fixtures").getAsJsonArray("side").remove(1);
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonObject("fixtures").getAsJsonArray("side").get(1).getAsJsonObject()
                .getAsJsonArray("at").set(2, new com.google.gson.JsonPrimitive(290));
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonObject("gates").remove("heavy");
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonArray("bosses").remove(1);
        invalid(broken, site);
        broken = plan.deepCopy();
        broken.getAsJsonArray("groups").get(0).getAsJsonObject().getAsJsonArray("spawn").remove(6);
        invalid(broken, site);
        site.addProperty("dimension", "minecraft:the_end");
        invalid(plan, site);
    }

    private static void supplies() {
        check(TerminalKit.SIZE == 36, "inventory limit");
        var allowed = Map.of("heal", Potions.STRONG_HEALING, "regen", Potions.REGENERATION,
                "speed", Potions.SWIFTNESS, "strength", Potions.STRENGTH);
        var other = Set.of("he", "impact", "flash", "smoke", "teargas", "medkit", "bandage", "repair_kit");
        var meals = Map.of("kelp", 12, "salmon", 4, "steak", 3, "carrot", 3);
        check(TerminalKit.SUPPLIES.size() == allowed.size() + other.size() + meals.size()
                && TerminalKit.SUPPLIES.containsAll(meals.keySet())
                && TerminalKit.SUPPLIES.containsAll(other) && TerminalKit.SUPPLIES.containsAll(allowed.keySet()), "supply pool");
        for (var key : TerminalKit.SUPPLIES) {
            var stack = TerminalKit.supply(key);
            check(stack.getCount() == meals.getOrDefault(key, 1) && stack.get(DataComponents.CUSTOM_DATA).copyTag()
                    .getString(TerminalArt.TAG).equals(key), "supply model " + key);
            if (meals.containsKey(key)) {
                check(TerminalRations.food(stack) && stack.getMaxStackSize() >= stack.getCount(), "edible " + key);
            } else if (allowed.containsKey(key)) {
                check(stack.is(Items.POTION) && stack.get(DataComponents.POTION_CONTENTS)
                        .potion().orElseThrow().equals(allowed.get(key)), "potion type " + key);
            } else check(stack.get(DataComponents.CUSTOM_DATA).copyTag().getBoolean("cs2_raid"), "inert item " + key);
        }
        check(TerminalRations.serving("bread").getCount() == 2 && TerminalRations.serving("potato").getCount() == 1,
                "per-person barracks amounts");
        var aid = TerminalRations.firstAid();
        check(aid.stream().allMatch(TerminalRations::isFirstAid) && aid.stream().map(item ->
                item.get(DataComponents.CUSTOM_DATA).copyTag().getString(TerminalArt.TAG)).toList()
                .equals(List.of("heal", "medkit", "bandage", "bandage")), "barracks kit");
        check(aid.get(1).get(DataComponents.CUSTOM_DATA).copyTag().getInt("cs2_uses") == 3
                && aid.get(2) != aid.get(3) && !TerminalRations.isFirstAid(TerminalKit.supply("medkit")),
                "independent first aid, no normal kit carryover");
        check(!TerminalRations.food(new net.minecraft.world.item.ItemStack(Items.BREAD)), "no overworld transfer");
        for (var key : List.of("fire", "night_vision", "invisibility", "jump", "c4", "ammo", "bread", "potato",
                "golden_apple", "enchanted_golden_apple", "suspicious_stew")) {
            try {
                TerminalKit.supply(key);
                throw new AssertionError("unexpected supply " + key);
            } catch (IllegalArgumentException expected) { }
        }
    }

    private static void guardRules() {
        var guard = new TerminalGuard();
        check(TerminalGuard.assigned("garrison7", "Z10", RaidFaction.RUAF)
                && !TerminalGuard.assigned("garrison6", "Z10", RaidFaction.RUAF)
                && !TerminalGuard.assigned("garrison7", "Z08", RaidFaction.RUAF)
                && !TerminalGuard.assigned("garrison7", "Z10", RaidFaction.CIVILIAN), "specific guard post");
        var a = java.util.UUID.randomUUID();
        var b = java.util.UUID.randomUUID();
        guard.fired(a, 10);
        guard.fired(b, 10);
        int first = guard.discharge(a, 10), second = guard.discharge(b, 10);
        check(first > 0 && second > 0 && first != second && guard.discharge(a, 11) == 0, "independent squad fire");
        guard.fired(a, 10);
        int third = guard.discharge(a, 10);
        check(third != first && guard.count() == 0, "miss or rapid fire");
        check(!guard.record(RaidFaction.CIVILIAN, first) && guard.count() == 0, "civilian not counted");
        for (int pellet : List.of(first, second, third, first, second, third))
            check(!guard.record(RaidFaction.RUAF, pellet), "premature reaction to a pellet");
        check(guard.count() == 3, "each actual discharge counts once");
        var blast = new Object();
        guard.record(RaidFaction.RUAF, blast);
        guard.record(RaidFaction.RUAF, blast);
        check(guard.count() == 4 && guard.covers(), "one blast, several soldiers");
        check(guard.record(RaidFaction.RUAF, new Object()) && !guard.covers()
                && guard.response() == TerminalGuard.Response.STAND_DOWN, "five hits");
        check(!guard.record(RaidFaction.RUAF, new Object()) && !guard.refused(), "six hits");
        check(guard.record(RaidFaction.RUAF, new Object())
                && guard.response() == TerminalGuard.Response.WARN, "seven hits");
        check(guard.canSignal(100), "first warning");
        guard.signalled(100);
        check(!guard.canSignal(100) && !guard.canSignal(109) && guard.canSignal(110), "shared warning interval");
        guard.signalled(110);
        check(!guard.canSignal(130), "no repeated warning from a second sentry");
        for (int i = 8; i <= 9; i++) check(!guard.record(RaidFaction.RUAF, new Object()) && !guard.refused()
                && guard.response() == TerminalGuard.Response.WARN, "may still leave at " + i);
        check(guard.record(RaidFaction.RUAF, new Object()) && guard.refused(), "ten hits");
        check(!guard.record(RaidFaction.RUAF, new Object()) && guard.count() == 10 && guard.refused(),
                "no repeat notices or runaway history");
        check(new TerminalGuard().covers(), "new run has a fresh ledger");
    }

    private static void assets() throws Exception {
        var base = Path.of("src/main/resources/assets/cs2ai");
        var textures = base.resolve("textures");
        check(new HashSet<>(TerminalArt.KEYS).size() == 33, "distinct assets");
        for (var key : TerminalArt.KEYS) {
            String ref = "item/terminal/" + key;
            var model = JsonParser.parseString(Files.readString(base.resolve("models/" + ref + ".json"))).getAsJsonObject();
            check(model.getAsJsonObject("textures").get("layer0").getAsString().equals("cs2ai:" + ref), ref);
            var icon = ImageIO.read(textures.resolve(ref + ".png").toFile());
            check(icon.getWidth() == 32 && icon.getHeight() == 32, key);
        }
        var uniforms = new HashSet<>(List.of("civilian", "ruaf", "scav", "fox"));
        for (var commander : TerminalBossSquad.Z08_POOL) {
            var roles = TerminalEncounters.roles(commander);
            check(roles.getFirst().terminalBoss() && roles.size() <= 7, "invalid commander");
            for (var role : roles) uniforms.add(role.name().toLowerCase(java.util.Locale.ROOT));
        }
        check(uniforms.size() == 14, "missing faction");
        for (var name : uniforms) {
            var skin = ImageIO.read(textures.resolve("entity/terminal/" + name + ".png").toFile());
            check(skin.getWidth() == 64 && skin.getHeight() == 64, name);
        }
    }

    public static void main(String[] args) throws Exception {
        RaidDoorRegression.bootstrap();
        placement();
        guardRules();
        supplies();
        assets();
        System.out.println("TerminalCampaignRegression PASS (placement, routes, timing, horde rolls, 5 bosses, guard thresholds, consumables, 40 textures)");
    }
}
