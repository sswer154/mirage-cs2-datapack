package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

/** Validate every old state before a checkpoint. A native replacement owns exactly two stacked cells. */
final class RaidGateLayout {
    private RaidGateLayout() {}

    static final class Mismatch extends IllegalStateException {
        Mismatch(RaidWorldPlan.Face face, BlockState found, String reason) {
            super("门禁 " + face.gate() + " (" + face.pos().toShortString() + ") · " + reason
                    + " · 配置 " + face.state() + " · 现场 " + BuiltInRegistries.BLOCK.getKey(found.getBlock()));
        }
    }

    static boolean pair(BlockState lower, BlockState upper) {
        return lower.getBlock() instanceof DoorBlock && upper.is(lower.getBlock())
                && lower.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                && upper.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER
                && lower.getValue(DoorBlock.FACING) == upper.getValue(DoorBlock.FACING)
                && lower.getValue(DoorBlock.HINGE) == upper.getValue(DoorBlock.HINGE)
                && lower.getValue(DoorBlock.OPEN) == upper.getValue(DoorBlock.OPEN)
                && lower.getValue(DoorBlock.POWERED) == upper.getValue(DoorBlock.POWERED);
    }

    private static boolean vertical(RaidRules.Box b) {
        return b.max().getY() > b.min().getY()
                && (b.min().getX() == b.max().getX() || b.min().getZ() == b.max().getZ());
    }

    static Map<BlockPos, BlockState> doors(List<RaidWorldPlan.Face> faces,
            Function<BlockPos, BlockState> read, Predicate<BlockPos> hasBlockEntity) {
        Map<BlockPos, RaidWorldPlan.Face> cells = new LinkedHashMap<>();
        for (var face : faces) cells.put(face.pos(), face);
        Map<BlockPos, BlockState> result = new LinkedHashMap<>();
        for (var face : faces) {
            var pos = face.pos();
            var state = read.apply(pos);
            var box = face.box();
            if (hasBlockEntity.test(pos)) throw new Mismatch(face, state, "门面含方块实体");
            if (state.getBlock() instanceof DoorBlock) {
                var bottom = RaidDoors.lowerPos(pos, state);
                var low = cells.get(bottom);
                var high = cells.get(bottom.above());
                if (!vertical(box) || bottom.getY() != box.min().getY() || low == null || high == null
                        || !box.equals(low.box()) || !box.equals(high.box())
                        || !face.gate().equals(low.gate()) || !face.gate().equals(high.gate())
                        || !pair(read.apply(bottom), read.apply(bottom.above())))
                    throw new Mismatch(face, state, "门上下半部不完整、属性不一致或超出门面");
                var axis = state.getValue(DoorBlock.FACING).getAxis();
                if (box.min().get(axis) != box.max().get(axis) || state.getValue(DoorBlock.POWERED))
                    throw new Mismatch(face, state, "门朝向与门面不符或受红石供电");
                result.put(pos, state.setValue(DoorBlock.OPEN, false));
            } else if (!face.state().equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())) {
                // A builder may clear the old third-high lintel. Never accept an empty doorway.
                if (!(state.isAir() && vertical(box) && pos.getY() == box.min().getY() + 2
                        && pair(read.apply(pos.below(2)), read.apply(pos.below()))))
                    throw new Mismatch(face, state, "请核对地图偏移和材质，或放置完整原生门");
            }
        }
        // Give plain two-wide vertical panels recognizable handles and animated leaves in-game.
        // The saved journal still contains the actual original blocks, including custom door states.
        for (var face : faces) {
            var b = face.box();
            var pos = face.pos();
            if (!vertical(b) || pos.getY() != b.min().getY() || result.containsKey(pos)) continue;
            var high = cells.get(pos.above());
            if (high == null || !high.box().equals(b) || !high.gate().equals(face.gate())) continue;
            var facing = b.min().getX() == b.max().getX() ? Direction.WEST : Direction.NORTH;
            var along = facing.getClockWise().getAxis();
            if (b.max().get(along) - b.min().get(along) != 1) continue;
            boolean left = b.has(pos.relative(facing.getClockWise()));
            var lower = Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, left ? DoorHingeSide.LEFT : DoorHingeSide.RIGHT);
            result.put(pos, lower);
            result.put(pos.above(), lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        }
        return result;
    }

    // Recognize older translated 3.1-doors packs by both panel and station coordinates.
    // Do not infer a locker on the unrelated V4 map or a custom layout.
    static void upgrade(JsonObject map) {
        if (!map.has("mapId") || !"Icebreaker-Raid-V3-Doors".equals(map.get("mapId").getAsString())
                || !map.has("gates") || !map.has("interactions")) return;
        JsonObject engine = null;
        for (var element : map.getAsJsonArray("gates")) {
            var gate = element.getAsJsonObject();
            if (gate.get("id").getAsString().equals("locker")) return;
            if (gate.get("id").getAsString().equals("engine")) engine = gate;
        }
        var card = map.getAsJsonObject("interactions").getAsJsonObject("engine_keycard");
        if (engine == null || card == null || !card.has("block") || !engine.has("interactBlock")
                || !engine.has("blocks") || engine.getAsJsonArray("blocks").size() != 32
                || !card.has("unlocks") || !card.get("unlocks").getAsString().equals("engine")) return;
        var offset = RaidRules.pos(card.getAsJsonArray("block")).offset(3, -73, -59);
        if (!offset.offset(16, 73, 7).equals(RaidRules.pos(engine.getAsJsonArray("interactBlock")))) return;
        var locker = new JsonObject();
        locker.addProperty("id", "locker");
        locker.addProperty("name", "更衣室 · 双入口刷卡门");
        locker.addProperty("ticks", 60);
        var faces = new JsonArray();
        var buttons = new JsonArray();
        var blocks = new JsonArray();
        for (var origin : List.of(offset.offset(-17, 68, 43), offset.offset(-12, 68, 32))) {
            boolean first = faces.isEmpty();
            var other = first ? origin.south() : origin.east();
            var box = new JsonObject();
            box.add("min", xyz(origin));
            box.add("max", xyz(other.above()));
            faces.add(box);
            buttons.add(xyz(origin.above()));
            for (var point : List.of(origin, origin.above(), other, other.above())) {
                var cell = new JsonObject();
                cell.add("block", xyz(point));
                cell.addProperty("state", first ? "minecraft:waxed_copper_door" : "minecraft:waxed_exposed_copper_door");
                blocks.add(cell);
            }
        }
        locker.add("faces", faces);
        locker.add("interactBlocks", buttons);
        locker.add("blocks", blocks);
        map.getAsJsonArray("gates").add(locker);
        card.addProperty("name", "更衣室门卡");
        card.addProperty("unlocks", "locker");
        engine.addProperty("name", "轮机舱 · 自由通行");
        engine.addProperty("ticks", 16);
    }

    private static JsonArray xyz(BlockPos p) {
        var out = new JsonArray();
        out.add(p.getX());
        out.add(p.getY());
        out.add(p.getZ());
        return out;
    }
}
