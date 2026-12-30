package com.sandrone.cs2ai;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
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
                if ((face.ordinary() || face.gate().equals("code_1") && RaidRules.archivePair(box))
                        && !RaidDoors.handOpenable(state))
                    state = Blocks.WAXED_COPPER_DOOR.withPropertiesOf(state);
                result.put(pos, state.setValue(DoorBlock.OPEN, false));
            } else if (!face.state().equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())) {
                // A builder may clear the old third-high lintel. Never accept an empty doorway.
                if (!(state.isAir() && vertical(box) && pos.getY() == box.min().getY() + 2
                        && pair(read.apply(pos.below(2)), read.apply(pos.below()))))
                    throw new Mismatch(face, state, face.gate().equals("code_2")
                            ? "二号密码门位置或材质不匹配，请使用配套的破冰船地图和数据包"
                            : "请核对地图偏移和材质，或放置完整原生门");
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
            var material = face.use() == RaidWorldPlan.Use.GATE && !face.gate().equals("code_1")
                    ? Blocks.IRON_DOOR : Blocks.WAXED_COPPER_DOOR;
            var lower = material.defaultBlockState().setValue(DoorBlock.FACING, facing)
                    .setValue(DoorBlock.HINGE, left ? DoorHingeSide.LEFT : DoorHingeSide.RIGHT);
            result.put(pos, lower);
            result.put(pos.above(), lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        }
        return result;
    }

    // Replace the 3F D117 east-foyer waxed exposed copper double doors with solid birch doors
    // so closed doors block sightlines into the corridor. Already-patched or custom worlds stay untouched.
    static Map<BlockPos, BlockState> eastFoyerDoors(RaidWorldPlan plan, Function<BlockPos, BlockState> read,
                                                    Predicate<BlockPos> hasBlockEntity) {
        if (plan.ship() == null) return Map.of();
        var feet = plan.ship().eastFoyerDoors();
        if (feet.size() != 2) return Map.of();
        var lowers = new BlockState[2];
        var uppers = new BlockState[2];
        for (int i = 0; i < 2; i++) {
            var lowerPos = feet.get(i);
            var upperPos = lowerPos.above();
            if (hasBlockEntity.test(lowerPos) || hasBlockEntity.test(upperPos)) return Map.of();
            if (plan.faces().stream().anyMatch(f -> f.pos().equals(lowerPos) || f.pos().equals(upperPos))
                    || plan.caches().stream().anyMatch(c -> c.pos().equals(lowerPos) || c.pos().equals(upperPos))) {
                return Map.of();
            }
            var lower = read.apply(lowerPos);
            var upper = read.apply(upperPos);
            if (!lower.is(Blocks.WAXED_EXPOSED_COPPER_DOOR) || !pair(lower, upper)
                    || lower.getValue(DoorBlock.FACING).getAxis() != Direction.Axis.Z
                    || lower.getValue(DoorBlock.POWERED)) {
                return Map.of();
            }
            lowers[i] = lower;
            uppers[i] = upper;
        }
        if (lowers[0].getValue(DoorBlock.FACING) != lowers[1].getValue(DoorBlock.FACING)
                || lowers[0].getValue(DoorBlock.HINGE) == lowers[1].getValue(DoorBlock.HINGE)) {
            return Map.of();
        }
        var result = new LinkedHashMap<BlockPos, BlockState>(4);
        for (int i = 0; i < 2; i++) {
            var lowerPos = feet.get(i);
            result.put(lowerPos, Blocks.BIRCH_DOOR.withPropertiesOf(lowers[i]).setValue(DoorBlock.OPEN, false));
            result.put(lowerPos.above(), Blocks.BIRCH_DOOR.withPropertiesOf(uppers[i]).setValue(DoorBlock.OPEN, false));
        }
        return result;
    }

    // Only a complete pair of original panels may be temporarily cleared from the stairs.
    // Leave a current ship alone, and never guess which custom support blocks are expendable.
    static List<BlockPos> oldStairs(RaidWorldPlan plan, Function<BlockPos, BlockState> read,
                                    Predicate<BlockPos> hasBlockEntity) {
        if (plan.ship() == null) return List.of();
        var offset = plan.ship().offset();
        var doors = plan.faces().stream().filter(f -> f.gate().equals("code_2")).toList();
        if (doors.size() != 8) return List.of();
        for (int x : new int[]{-11, 10}) {
            var foot = offset.offset(x, 96, 32);
            var box = new RaidRules.Box(foot, foot.east().above());
            if (doors.stream().filter(f -> f.box().equals(box)).count() != 4) return List.of();
        }
        var old = new ArrayList<RaidWorldPlan.Face>();
        for (int x : new int[]{-15, 14}) {
            var foot = offset.offset(x, 97, 33);
            var box = new RaidRules.Box(foot, foot.east().above(2));
            for (int y = 0; y < 3; y++) for (int i = 0; i < 2; i++) {
                var type = switch (y) {
                    case 0 -> "chiseled_tuff_bricks";
                    case 1 -> i == 0 ? "sea_lantern" : "light_blue_concrete";
                    default -> "iron_block";
                };
                old.add(new RaidWorldPlan.Face("code_2", foot.offset(i, y, 0), "minecraft:" + type, box,
                        RaidWorldPlan.Use.GATE));
            }
        }
        if (old.stream().allMatch(face -> read.apply(face.pos()).isAir())) return List.of();
        for (var face : old) {
            var pos = face.pos();
            var state = read.apply(pos);
            if (!face.state().equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString())
                    || hasBlockEntity.test(pos) || plan.faces().stream().anyMatch(f -> f.pos().equals(pos)))
                throw new Mismatch(face, state, "旧二号密码门残留或楼梯已被修改，请使用配套的破冰船地图和数据包");
        }
        return old.stream().map(RaidWorldPlan.Face::pos).toList();
    }

    private static void stripLowerEngineDoors(JsonObject engine, BlockPos offset) {
        var lower = RaidShipDoors.legacyLowerEntrances(offset);
        if (engine.has("faces")) {
            var keptFaces = new JsonArray();
            for (var el : engine.getAsJsonArray("faces")) {
                var box = new RaidRules.Box(el.getAsJsonObject());
                if (!lower.contains(box)) keptFaces.add(el);
            }
            if (keptFaces.size() != engine.getAsJsonArray("faces").size()) {
                engine.add("faces", keptFaces);
                if (engine.has("face") && lower.contains(new RaidRules.Box(engine.getAsJsonObject("face")))
                        && !keptFaces.isEmpty()) {
                    engine.add("face", keptFaces.get(0).deepCopy());
                }
            }
        }
        if (engine.has("blocks")) {
            var keptBlocks = new JsonArray();
            for (var el : engine.getAsJsonArray("blocks")) {
                var pos = RaidRules.pos(el.getAsJsonObject().getAsJsonArray("block"));
                if (lower.stream().noneMatch(b -> b.has(pos))) keptBlocks.add(el);
            }
            if (keptBlocks.size() != engine.getAsJsonArray("blocks").size()) {
                engine.add("blocks", keptBlocks);
                if (engine.has("blockCount")) engine.addProperty("blockCount", keptBlocks.size());
            }
        }
    }

    // Upgrade both pre-locker and dual-entrance manifests. D050 is an ordinary spare-room door.
    static void upgrade(JsonObject map) {
        var ship = RaidShipDoors.read(map);
        if (ship == null) return;
        var offset = ship.offset();
        JsonObject engine = null, locker = null;
        for (var element : map.getAsJsonArray("gates")) {
            var gate = element.getAsJsonObject();
            if (gate.get("id").getAsString().equals("locker")) locker = gate;
            if (gate.get("id").getAsString().equals("engine")) engine = gate;
        }
        if (engine != null) stripLowerEngineDoors(engine, offset);
        var card = map.getAsJsonObject("interactions").getAsJsonObject("engine_keycard");
        if (engine == null || !card.has("unlocks")) return;
        var origin = offset.offset(-17, 68, 43);
        if (locker == null) {
            if (!card.get("unlocks").getAsString().equals("engine")) return;
            locker = new JsonObject();
            locker.addProperty("id", "locker");
            locker.addProperty("ticks", 60);
            map.getAsJsonArray("gates").add(locker);
            card.addProperty("name", "更衣室门卡");
            card.addProperty("unlocks", "locker");
            engine.addProperty("ticks", 16);
        } else {
            if (!card.get("unlocks").getAsString().equals("locker")) return;
            var old = RaidRules.Gate.read(locker);
            var other = offset.offset(-12, 68, 32);
            if (old.faces().size() != 2 || !old.faces().contains(new RaidRules.Box(origin, origin.south().above()))
                    || !old.faces().contains(new RaidRules.Box(other, other.east().above()))) return;
            locker.remove("face");
            locker.remove("interactBlock");
        }
        locker.addProperty("name", "更衣室 · 走道刷卡门");
        var faces = new JsonArray();
        var buttons = new JsonArray();
        var blocks = new JsonArray();
        var box = new JsonObject();
        box.add("min", xyz(origin));
        box.add("max", xyz(origin.south().above()));
        faces.add(box);
        buttons.add(xyz(origin.above()));
        for (var point : List.of(origin, origin.above(), origin.south(), origin.south().above())) {
            var cell = new JsonObject();
            cell.add("block", xyz(point));
            cell.addProperty("state", "minecraft:waxed_copper_door");
            blocks.add(cell);
        }
        locker.add("faces", faces);
        locker.add("interactBlocks", buttons);
        locker.add("blocks", blocks);
        locker.addProperty("blockCount", blocks.size());
        engine.addProperty("name", "轮机舱 · 检修门");
        var controls = new JsonArray();
        for (var panel : ship.service()) controls.add(xyz(panel.min().above()));
        engine.add("interactBlock", controls.get(0).deepCopy());
        engine.add("interactBlocks", controls);
    }

    private static JsonArray xyz(BlockPos p) {
        var out = new JsonArray();
        out.add(p.getX());
        out.add(p.getY());
        out.add(p.getZ());
        return out;
    }
}
