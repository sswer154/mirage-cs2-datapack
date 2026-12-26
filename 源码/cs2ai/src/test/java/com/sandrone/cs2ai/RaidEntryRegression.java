package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class RaidEntryRegression {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static void reject(RaidWorldPlan plan, Map<BlockPos, BlockState> states, String reason) {
        try {
            RaidGateLayout.doors(plan.faces(), states::get, p -> false);
            throw new AssertionError("accepted " + reason);
        } catch (RaidGateLayout.Mismatch expected) {
            check(expected.getMessage().contains("engine") && expected.getMessage().contains("16, 72, 7"),
                    "exact gate and coordinate for " + reason);
        }
    }

    static void verify(JsonObject map, RaidWorldPlan plan) {
        var states = new HashMap<BlockPos, BlockState>();
        for (var face : plan.faces()) {
            var state = BuiltInRegistries.BLOCK.get(ResourceLocation.parse(face.state())).defaultBlockState();
            if (state.getBlock() instanceof DoorBlock) {
                var direction = face.box().min().getX() == face.box().max().getX() ? Direction.WEST : Direction.SOUTH;
                state = state.setValue(DoorBlock.FACING, direction).setValue(DoorBlock.HALF,
                        face.pos().getY() == face.box().min().getY() ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
            }
            states.put(face.pos(), state);
        }
        var panel = new BlockPos(16, 72, 7);
        var doors = RaidGateLayout.doors(plan.faces(), states::get, p -> false);
        check(doors.get(panel).is(Blocks.WAXED_COPPER_DOOR) && RaidGateLayout.pair(doors.get(panel), doors.get(panel.above())),
                "solid panel becomes a door only in the runtime plan");
        check(doors.get(panel).getValue(DoorBlock.HINGE) != doors.get(panel.east()).getValue(DoorBlock.HINGE),
                "paired leaves face outward");
        check(doors.get(new BlockPos(-17, 68, 44)).is(Blocks.WAXED_COPPER_DOOR)
                && !doors.containsKey(new BlockPos(-12, 68, 32)),
                "D011 accepts the card and D050 stays ordinary");
        check(doors.get(new BlockPos(17, 84, 32)).is(Blocks.WAXED_COPPER_DOOR)
                && doors.get(new BlockPos(10, 96, 32)).is(Blocks.WAXED_COPPER_DOOR)
                && doors.get(new BlockPos(-15, 104, 66)).is(Blocks.WAXED_COPPER_DOOR)
                && doors.get(new BlockPos(-13, 104, 63)).is(Blocks.WAXED_COPPER_DOOR),
                "main password, captain and return doors");
        check(doors.get(new BlockPos(-13, 72, -9)).is(Blocks.IRON_DOOR)
                && doors.get(new BlockPos(16, 81, 25)).is(Blocks.IRON_DOOR)
                && !doors.containsKey(new BlockPos(-19, 72, 70)), "service, shortcut and locked iron doors untouched");
        check(!doors.containsKey(new BlockPos(2, 107, 59)), "horizontal ice remains a hatch");
        // The reported failure is the eastern 1F panel at the paste anchor + (16,17,7).
        // Replace both sides of the engine entrance, without editing the old expected panel IDs.
        var edited = new HashMap<>(states);
        for (int x : new int[]{-17, -16, 16, 17}) {
            var foot = new BlockPos(x, 72, 7);
            var copper = Blocks.WAXED_COPPER_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH)
                    .setValue(DoorBlock.HINGE, x == -17 || x == 16
                            ? net.minecraft.world.level.block.state.properties.DoorHingeSide.LEFT
                            : net.minecraft.world.level.block.state.properties.DoorHingeSide.RIGHT);
            edited.put(foot, copper);
            edited.put(foot.above(), copper.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        }
        edited.put(new BlockPos(16, 68, 7), Blocks.IRON_BLOCK.defaultBlockState());
        edited.put(new BlockPos(-17, 68, 7), Blocks.IRON_BLOCK.defaultBlockState());
        var copper = RaidGateLayout.doors(plan.faces(), edited::get, p -> false);
        check(copper.get(panel).is(Blocks.WAXED_COPPER_DOOR)
                && copper.get(new BlockPos(-17, 73, 7)).is(Blocks.WAXED_COPPER_DOOR)
                && !copper.containsKey(new BlockPos(16, 68, 7))
                && !copper.containsKey(new BlockPos(-17, 68, 7)), "1F copper ignores removed B1 engine doors");
        var old = map.deepCopy();
        old.getAsJsonArray("gates").remove(7);
        old.getAsJsonObject("interactions").getAsJsonObject("engine_keycard").addProperty("unlocks","engine");
        RaidGateLayout.upgrade(old);
        RaidGateLayout.upgrade(old);
        var upgraded = new RaidRules(old, 0).gates.get("locker");
        check(old.getAsJsonArray("gates").size() == 8 && upgraded.matches(new BlockPos(-17, 69, 44))
                && !upgraded.matches(new BlockPos(-11, 69, 32)), "upgrade 3.1-doors once, excluding D050");

        states.put(panel, Blocks.STONE.defaultBlockState());
        reject(plan, states, "unrelated block");
        var leaf = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.OPEN, true);
        states.put(panel, leaf);
        reject(plan, states, "missing upper");
        states.put(panel.above(), leaf.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        states.put(panel.above(2), Blocks.AIR.defaultBlockState());
        var changed = RaidGateLayout.doors(plan.faces(), states::get, p -> false);
        check(changed.get(panel).is(Blocks.OAK_DOOR) && !changed.get(panel).getValue(DoorBlock.OPEN)
                && states.get(panel).getValue(DoorBlock.OPEN), "keep original open state separate from match state");
        states.put(panel, leaf.setValue(DoorBlock.FACING, Direction.WEST));
        reject(plan, states, "mismatched half");
        states.put(panel.above(), states.get(panel).setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
        reject(plan, states, "sideways replacement");
        var member = new RaidLoop.Member(null);
        member.gate = new RaidRules(map, 0).gates.get("locker");
        member.progress = 37;
        check(member.usingDoor(1) && member.progress == 37, "duplicate use-item leaves progress intact");
        member.cancel();
        check(!member.usingDoor(2), "explicit cancellation still supported");

        var floor = new AABB(1, 67, 4, 4, 68, 8);
        check(ExpeditionRun.containsFeet(floor, new Vec3(1.5,68,4.5)), "walk onto selected floor");
        check(!ExpeditionRun.containsFeet(floor, new Vec3(1.5,69,4.5))
                && !ExpeditionRun.containsFeet(floor, new Vec3(4,68,4.5)), "upper floor and adjacent area excluded");
        persistedTrigger();
        System.out.println("Raid entry regression passed (door replacement, D011/D050, timing, area)");
    }

    private static void persistedTrigger() {
        var layout = new net.minecraft.nbt.CompoundTag();
        var bindings = new net.minecraft.nbt.CompoundTag();
        var groups = new net.minecraft.nbt.CompoundTag();
        var row = new net.minecraft.nbt.CompoundTag();
        row.putString("map", "ship");
        row.putString("region", "deck");
        row.putString("action", "activate_group");
        row.putString("group", "watch");
        var group = new net.minecraft.nbt.CompoundTag();
        group.putString("map", "ship");
        groups.put("watch", group);
        bindings.put("trigger", row);
        layout.put("groups", groups);
        layout.put("interactions", bindings);
        ExpeditionPlan.savePlans(layout, "ship", ExpeditionPlan.planRows(layout, "ship"), "default");
        var edit = row.copy();
        edit.putString("event", "enter");
        edit.putInt("players", 2);
        check(ExpeditionEditor.saveInteraction(layout, "ship", "trigger", edit).isEmpty(), "save active plan");
        var runtime = ExpeditionPlan.interactions(layout.copy(), "ship", false).getCompound("trigger");
        check("deck".equals(runtime.getString("region")) && "watch".equals(runtime.getString("group"))
                && "enter".equals(runtime.getString("event")) && runtime.getInt("players") == 2,
                "reload region, group, event and required players");
        edit.putString("event", "click");
        check(!ExpeditionEditor.saveInteraction(layout, "ship", "trigger", edit).isEmpty(),
                "reject clicks on area bindings");
    }
}
