package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;

/** Door roles unique to the standard V3-Doors ship, including translated copies. */
record RaidShipDoors(BlockPos offset, List<RaidRules.Box> entrances, List<RaidRules.Box> service) {
    static RaidShipDoors read(JsonObject map) {
        if (!map.has("mapId") || !"Icebreaker-Raid-V3-Doors".equals(map.get("mapId").getAsString())
                || !map.has("gates") || !map.has("interactions")) return null;
        var card = map.getAsJsonObject("interactions").getAsJsonObject("engine_keycard");
        if (card == null || !card.has("block")) return null;
        var offset = RaidRules.pos(card.getAsJsonArray("block")).offset(3, -73, -59);
        for (var element : map.getAsJsonArray("gates")) {
            var gate = element.getAsJsonObject();
            if (!gate.has("id") || !"engine".equals(gate.get("id").getAsString())) continue;
            if (!gate.has("blocks") || gate.getAsJsonArray("blocks").size() != 32) return null;
            // Require the complete engine geometry relative to the station. A custom map can
            // reuse the same mapId, and old and new releases use different interaction buttons.
            var faces = RaidRules.Gate.read(gate).faces();
            var entrances = new ArrayList<RaidRules.Box>();
            var service = new ArrayList<RaidRules.Box>();
            for (int x : new int[]{-17, 16}) for (int y : new int[]{68, 72}) {
                var foot = offset.offset(x, y, 7);
                entrances.add(new RaidRules.Box(foot, foot.east().above(2)));
            }
            for (int x : new int[]{-13, 13}) {
                var foot = offset.offset(x, 72, -9);
                service.add(new RaidRules.Box(foot, foot.south().above()));
            }
            if (faces.size() != 6 || !faces.containsAll(entrances) || !faces.containsAll(service)) return null;
            return new RaidShipDoors(offset, List.copyOf(entrances), List.copyOf(service));
        }
        return null;
    }

    RaidRules.Gate serviceGate(RaidRules.Gate engine) {
        return new RaidRules.Gate(engine.id(), engine.name(), service,
                service.stream().map(box -> box.min().above()).toList(), engine.ticks(),
                engine.insideOnly(), engine.approachBox());
    }

    RaidWorldPlan.Use use(String id, RaidRules.Box box) {
        if ("engine".equals(id) && entrances.contains(box)) return RaidWorldPlan.Use.ORDINARY;
        // Keep the auxiliary return-route panels and the service mechanism unchanged.
        if (box.max().getY() - box.min().getY() == 2) {
            return switch (id) {
                case "code_1", "code_2", "captain", "return" -> RaidWorldPlan.Use.COPPER_GATE;
                default -> RaidWorldPlan.Use.GATE;
            };
        }
        return RaidWorldPlan.Use.GATE;
    }
}
