package com.sandrone.cs2ai;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.util.HashMap;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

final class RaidShipDoorsRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    static void verify(JsonObject map, RaidWorldPlan plan) {
        var rules = new RaidRules(map, 0);
        var engine = rules.gates.get("engine");
        check(engine.faces().size() == 2 && engine.buttons().size() == 2, "service pair only");
        check(plan.faces().stream().filter(RaidWorldPlan.Face::ordinary).count() == 12, "two 1F ordinary panels");
        for (var face : plan.faces()) {
            if (face.gate().equals("engine")) {
                check(face.pos().getY() >= 72, "B1 engine doors removed");
                check(face.ordinary() == (face.pos().getZ() == 7), "only outer panels are ordinary");
                check(engine.matches(face.pos()) != face.ordinary(), "linked switch excludes ordinary panels");
            }
        }
        check(rules.gates.get("code_2").matches(new BlockPos(10, 97, 32))
                && rules.gates.get("code_2").matches(new BlockPos(-10, 96, 32))
                && !rules.gates.get("code_2").matches(new BlockPos(14, 98, 33)), "D167 and D168 replace stair gate");
        check(RaidShipDoors.read(RaidWorldRegression.v3(map)) == null, "custom geometry left alone");
        legacyLocker(map);
        legacyLowerEngineRemoved(map);
        stairs(plan);
        journal();
    }

    private static void legacyLowerEngineRemoved(JsonObject map) {
        var old = map.deepCopy();
        var engine = RaidWorldRegression.gate(old, "engine");
        engine.getAsJsonArray("faces").add(JsonParser.parseString("{\"min\":[16,68,7],\"max\":[17,70,7]}"));
        engine.getAsJsonArray("faces").add(JsonParser.parseString("{\"min\":[-17,68,7],\"max\":[-16,70,7]}"));
        var blocks = engine.getAsJsonArray("blocks");
        for (int x : new int[]{16, -17}) {
            blocks.add(JsonParser.parseString("{\"block\":[" + x + ",68,7],\"state\":\"minecraft:waxed_oxidized_cut_copper\"}"));
            blocks.add(JsonParser.parseString("{\"block\":[" + (x + 1) + ",68,7],\"state\":\"minecraft:waxed_oxidized_cut_copper\"}"));
            blocks.add(JsonParser.parseString("{\"block\":[" + x + ",69,7],\"state\":\"minecraft:waxed_chiseled_copper\"}"));
            blocks.add(JsonParser.parseString("{\"block\":[" + (x + 1) + ",69,7],\"state\":\"minecraft:yellow_concrete\"}"));
            blocks.add(JsonParser.parseString("{\"block\":[" + x + ",70,7],\"state\":\"minecraft:iron_block\"}"));
            blocks.add(JsonParser.parseString("{\"block\":[" + (x + 1) + ",70,7],\"state\":\"minecraft:iron_block\"}"));
        }
        engine.addProperty("blockCount", blocks.size());
        shift(old.getAsJsonArray("gates"));
        shift(old.getAsJsonObject("interactions").getAsJsonObject("engine_keycard"));
        check(RaidShipDoors.read(old) != null, "legacy 32-cell ship recognized");
        RaidGateLayout.upgrade(old);
        var upgraded = old.deepCopy();
        RaidGateLayout.upgrade(old);
        check(old.equals(upgraded), "idempotent lower engine door strip");
        var upgradedEngine = RaidWorldRegression.gate(old, "engine");
        check(upgradedEngine.getAsJsonArray("faces").size() == 4
                && upgradedEngine.getAsJsonArray("blocks").size() == 20
                && upgradedEngine.get("blockCount").getAsInt() == 20, "stripped to 4 faces and 20 blocks");
        var loot = JsonParser.parseString("{\"minRolls\":1,\"maxRolls\":1,\"pools\":{\"supply\":[\"ammo\"],\"medical\":[\"medkit\"],\"potion\":[\"speed\"]}}").getAsJsonObject();
        var plan = RaidWorldPlan.parse(old, loot);
        var states = new HashMap<BlockPos, BlockState>();
        for (var face : plan.faces()) {
            var block = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                    .get(net.minecraft.resources.ResourceLocation.parse(face.state())).defaultBlockState();
            if (block.getBlock() instanceof net.minecraft.world.level.block.DoorBlock) {
                var dir = face.box().min().getX() == face.box().max().getX()
                        ? net.minecraft.core.Direction.WEST : net.minecraft.core.Direction.SOUTH;
                block = block.setValue(net.minecraft.world.level.block.DoorBlock.FACING, dir)
                        .setValue(net.minecraft.world.level.block.DoorBlock.HALF,
                                face.pos().getY() == face.box().min().getY()
                                        ? net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                                        : net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER);
            }
            states.put(face.pos(), block);
        }
        var eastLower = new BlockPos(112, 60, 167);
        var westLower = new BlockPos(79, 60, 167);
        states.put(eastLower, Blocks.IRON_BLOCK.defaultBlockState());
        states.put(westLower, Blocks.IRON_BLOCK.defaultBlockState());
        var leaves = RaidGateLayout.doors(plan.faces(), p -> states.getOrDefault(p, Blocks.AIR.defaultBlockState()), p -> false);
        check(!leaves.containsKey(eastLower) && !leaves.containsKey(westLower),
                "iron_block at removed B1 positions accepted and untouched");
    }

    private static void shift(JsonElement node) {
        if (node.isJsonObject()) {
            node.getAsJsonObject().entrySet().forEach(entry -> shift(entry.getValue()));
        } else if (node.isJsonArray()) {
            var a = node.getAsJsonArray();
            if (a.size() == 3 && a.get(0).isJsonPrimitive()) {
                a.set(0, new JsonPrimitive(a.get(0).getAsInt() + 96));
                a.set(1, new JsonPrimitive(a.get(1).getAsInt() - 8));
                a.set(2, new JsonPrimitive(a.get(2).getAsInt() + 160));
            } else a.forEach(RaidShipDoorsRegression::shift);
        }
    }

    private static void legacyLocker(JsonObject map) {
        var old = map.deepCopy();
        var locker = RaidWorldRegression.gate(old, "locker");
        locker.getAsJsonArray("faces").add(JsonParser.parseString(
                "{\"min\":[-12,68,32],\"max\":[-11,69,32]}"));
        locker.getAsJsonArray("interactBlocks").add(JsonParser.parseString("[-12,69,32]"));
        var engine = RaidWorldRegression.gate(old, "engine");
        engine.add("interactBlock", JsonParser.parseString("[16,73,7]"));
        engine.add("interactBlocks", JsonParser.parseString("[[16,73,7],[-17,73,7],[16,69,7],[-17,69,7]]"));
        shift(old.getAsJsonArray("gates"));
        shift(old.getAsJsonObject("interactions").getAsJsonObject("engine_keycard"));
        RaidGateLayout.upgrade(old);
        var upgraded = old.deepCopy();
        RaidGateLayout.upgrade(old);
        check(old.equals(upgraded), "idempotent translated upgrade");
        var rules = new RaidRules(old, 0);
        check(rules.gates.get("locker").matches(new BlockPos(79, 61, 203))
                && !rules.gates.get("locker").matches(new BlockPos(84, 61, 192))
                && !rules.gates.get("engine").matches(new BlockPos(112, 65, 167))
                && rules.gates.get("engine").matches(new BlockPos(83, 65, 151)), "translated dual locker");
    }

    private static void stairs(RaidWorldPlan plan) {
        check(RaidGateLayout.oldStairs(plan, p -> Blocks.AIR.defaultBlockState(), p -> false).isEmpty(),
                "current stairs untouched");
        var blocks = new HashMap<BlockPos, BlockState>();
        for (int x : new int[]{-15, -14, 14, 15}) {
            var foot = new BlockPos(x, 97, 33);
            blocks.put(foot, Blocks.CHISELED_TUFF_BRICKS.defaultBlockState());
            blocks.put(foot.above(), (x == -15 || x == 14 ? Blocks.SEA_LANTERN : Blocks.LIGHT_BLUE_CONCRETE)
                    .defaultBlockState());
            blocks.put(foot.above(2), Blocks.IRON_BLOCK.defaultBlockState());
        }
        check(new HashSet<>(RaidGateLayout.oldStairs(plan, blocks::get, p -> false)).equals(blocks.keySet()),
                "all twelve old cells and no stair supports");
        blocks.put(new BlockPos(14, 97, 33), Blocks.STONE.defaultBlockState());
        try {
            RaidGateLayout.oldStairs(plan, blocks::get, p -> false);
            throw new AssertionError("accepted a modified stair panel");
        } catch (RaidGateLayout.Mismatch expected) {
            check(expected.getMessage().contains("14, 97, 33") && expected.getMessage().contains("配套"),
                    "report mismatched map before any mutation");
        }
    }

    private static void journal() {
        var pos = new BlockPos(16, 72, 7);
        var cell = new CompoundTag();
        cell.putLong("pos", pos.asLong());
        var blocks = new ListTag();
        blocks.add(cell);
        var saved = new CompoundTag();
        saved.put("blocks", blocks);
        var raid = new RaidWorld(saved);
        raid.recordDoor(pos, false, () -> { throw new AssertionError("duplicate engine door journal"); });
        raid.recordDoor(new BlockPos(-12, 68, 32), true, () -> {});
        var after = raid.save(new CompoundTag(), null);
        var entries = after.getList("doors", Tag.TAG_COMPOUND);
        check(entries.size() == 1 && entries.getCompound(0).getBoolean("open"), "only D050 needs ordinary recovery");
    }
}
