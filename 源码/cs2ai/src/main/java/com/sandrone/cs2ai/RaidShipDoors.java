package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/** Door roles unique to the standard V3-Doors ship, including translated copies. */
record RaidShipDoors(BlockPos offset, List<RaidRules.Box> entrances, List<RaidRules.Box> service) {
    static List<RaidRules.Box> legacyLowerEntrances(BlockPos offset) {
        var lower = new ArrayList<RaidRules.Box>(2);
        for (int x : new int[]{-17, 16}) {
            var foot = offset.offset(x, 68, 7);
            lower.add(new RaidRules.Box(foot, foot.east().above(2)));
        }
        return List.copyOf(lower);
    }

    static RaidShipDoors read(JsonObject map) {
        if (!map.has("mapId") || !"Icebreaker-Raid-V3-Doors".equals(map.get("mapId").getAsString())
                || !map.has("gates") || !map.has("interactions")) return null;
        var card = map.getAsJsonObject("interactions").getAsJsonObject("engine_keycard");
        if (card == null || !card.has("block")) return null;
        var offset = RaidRules.pos(card.getAsJsonArray("block")).offset(3, -73, -59);
        for (var element : map.getAsJsonArray("gates")) {
            var gate = element.getAsJsonObject();
            if (!gate.has("id") || !"engine".equals(gate.get("id").getAsString())) continue;
            if (!gate.has("blocks")) return null;
            int blockCount = gate.getAsJsonArray("blocks").size();
            if (blockCount != 20 && blockCount != 32) return null;
            // Require the complete engine geometry relative to the station. A custom map can
            // reuse the same mapId, and old and new releases use different interaction buttons.
            var faces = RaidRules.Gate.read(gate).faces();
            var entrances = new ArrayList<RaidRules.Box>();
            var service = new ArrayList<RaidRules.Box>();
            for (int x : new int[]{-17, 16}) {
                var foot = offset.offset(x, 72, 7);
                entrances.add(new RaidRules.Box(foot, foot.east().above(2)));
            }
            for (int x : new int[]{-13, 13}) {
                var foot = offset.offset(x, 72, -9);
                service.add(new RaidRules.Box(foot, foot.south().above()));
            }
            boolean current = blockCount == 20 && faces.size() == 4
                    && faces.containsAll(entrances) && faces.containsAll(service);
            boolean legacy = blockCount == 32 && faces.size() == 6
                    && faces.containsAll(entrances) && faces.containsAll(legacyLowerEntrances(offset))
                    && faces.containsAll(service);
            if (!current && !legacy) return null;
            return new RaidShipDoors(offset, List.copyOf(entrances), List.copyOf(service));
        }
        return null;
    }

    RaidRules.Gate serviceGate(RaidRules.Gate engine) {
        return new RaidRules.Gate(engine.id(), engine.name(), service,
                service.stream().map(box -> box.min().above()).toList(), engine.ticks(),
                engine.insideOnly(), engine.approachBox());
    }

    List<BlockPos> eastFoyerDoors() {
        return List.of(offset.offset(10, 80, 36), offset.offset(11, 80, 36));
    }

    AABB bendToolRoom() {
        return AABB.encapsulatingFullBlocks(offset.offset(-14, 68, -111), offset.offset(4, 71, -82));
    }

    // D116 opens into the foyer. Leave the D117 threshold and its straight approach
    // clear, while the rest of the east passage remains usable during a fight.
    AABB chainApproach() {
        return AABB.encapsulatingFullBlocks(offset.offset(10, 80, 33), offset.offset(21, 83, 42));
    }

    // 3F east corridor (X=10..12, Z=36..71 including D117 threshold and D121 doorway)
    // and post-chain-door east foyer (X=10..21, Z=33..36), 3F deck only (Y=80..83).
    List<AABB> wedgeRoamExcluded() {
        return List.of(
                AABB.encapsulatingFullBlocks(offset.offset(10, 80, 36), offset.offset(12, 83, 71)),
                AABB.encapsulatingFullBlocks(offset.offset(10, 80, 33), offset.offset(21, 83, 36)));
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
