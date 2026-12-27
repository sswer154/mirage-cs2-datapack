package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;

final class RaidStageRegression {
    private static int checks;
    private static final UUID MATCH = new UUID(1294, 1293);

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        ++checks;
    }

    private static void reject(Runnable test, String message) {
        try {
            test.run();
            throw new AssertionError(message);
        } catch (IllegalArgumentException expected) {
            ++checks;
        }
    }

    private static RaidStagePlan layout(JsonObject data, JsonObject loot, JsonObject config,
                                        JsonObject events, RaidStagePlan.Scene scene, boolean cabin) {
        var map = data.deepCopy();
        RaidGateLayout.upgrade(map);
        var plan = RaidWorldPlan.parse(map, loot).withCabin(map, p -> cabin);
        var c = RaidStagePlan.config(config);
        var result = new RaidStagePlan(plan, c);
        result.populate(map, plan, c, events, List.of(), scene, MATCH);
        return result;
    }

    static void verify(JsonObject data, JsonObject loot, JsonObject config, JsonObject events) {
        var base = layout(data, loot, config, events, RaidStagePlan.Scene.NONE, true);
        check(base.anchors.size() == 5 && base.cells.size() == 108 + 4 + 11 + 3 + 33, "registration totals");
        check(base.cells.values().stream().filter(RaidStagePlan.Cell::cache).count() == 33, "no extra loot rolls");
        check(base.cells.get(new BlockPos(-18, 104, 69)).cache() && !base.cells.containsKey(new BlockPos(-4, 104, 57)), "cabin");
        check(base.cells.get(new BlockPos(10, 80, 36)).state().startsWith("birch_door"), "D117");
        check(base.cells.get(new BlockPos(-17, 68, 43)).gate().equals("locker"), "D011 swipe");
        check(base.cells.get(new BlockPos(16, 72, 7)).gate() == null, "ordinary entrance");
        check(base.cells.get(new BlockPos(16, 74, 7)).lintel(), "keep lintel");
        check(base.cells.get(new BlockPos(-13, 72, -9)).gate().equals("engine"), "service gate");
        check(!base.cells.get(new BlockPos(17, 81, 32)).state().contains("_door"), "solid chain panel");
        for (var box : RaidShipDoors.legacyLowerEntrances(BlockPos.ZERO)) {
            for (var p : BlockPos.betweenClosed(box.min(), box.max())) check(!base.cells.containsKey(p), "retired B1");
        }
        for (var entry : base.cells.entrySet()) {
            var cell = entry.getValue();
            check(!base.anchors.containsKey(entry.getKey()), "landmarks are never written");
            if (cell.state().contains("half=lower")) {
                var upper = base.cells.get(entry.getKey().above());
                check(upper.state().equals(cell.state().replace("half=lower", "half=upper")), "paired leaves");
            }
        }
        check(RaidStagePlan.config(null) == null, "missing pack");
        check(RaidStagePlan.config(JsonParser.parseString("{\"enabled\":false}").getAsJsonObject()) == null, "disabled");
        var noEvents = layout(data, loot, config, null, RaidStagePlan.Scene.NONE, false);
        check(noEvents.cells.size() == 156 && noEvents.cells.get(new BlockPos(-4, 104, 57)).cache(), "no events and cabin occupied");
        var overlap = data.deepCopy();
        overlap.getAsJsonObject("interactions").getAsJsonObject("green_flare").add("block", JsonParser.parseString("[1,72,108]"));
        reject(() -> layout(overlap, loot, config, events, RaidStagePlan.Scene.NONE, false), "station on cache");
        var bad = config.deepCopy();
        bad.getAsJsonObject("gates").getAsJsonArray("engine").set(0, JsonParser.parseString("\"waxed_copper_door west\""));
        reject(() -> layout(data, loot, bad, events, RaidStagePlan.Scene.NONE, true), "wrong facing");
        var shortPanel = config.deepCopy();
        shortPanel.getAsJsonObject("gates").getAsJsonArray("captain").remove(0);
        reject(() -> layout(data, loot, shortPanel, events, RaidStagePlan.Scene.NONE, true), "incomplete face list");
        var station = config.deepCopy();
        station.getAsJsonObject("stations").remove("green_flare");
        reject(() -> layout(data, loot, station, events, RaidStagePlan.Scene.NONE, true), "incomplete stations");
        for (var pos : List.of(new BlockPos(16, 68, 7), new BlockPos(0, 71, 119), new BlockPos(0, 72, 108),
                new BlockPos(300, 70, 0), new BlockPos(1, 305, 1), new BlockPos(-18, 65, -31))) {
            reject(() -> layout(data, loot, config, events,
                    id -> List.of(new RaidStagePlan.Prop(pos, "iron_block")), true), "scene overlap or unsafe " + pos);
        }
        var scene = layout(data, loot, config, events, id -> {
            check(id.equals(MATCH), "match context");
            return List.of(new RaidStagePlan.Prop(new BlockPos(6, 72, 106), "iron_block"));
        }, true);
        check(scene.cells.size() == base.cells.size() + 1, "shared prop registration");
        System.out.println("RaidStageRegression passed " + checks);
    }
}
