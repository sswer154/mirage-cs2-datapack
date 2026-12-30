package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import static com.sandrone.cs2ai.RaidBallot.Choice.*;

final class RaidUiRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void playerBox(RaidRules rules) {
        var gear = new ArrayList<ItemStack>();
        for (int i = 0; i < 36; i++) gear.add(new ItemStack(Items.IRON_NUGGET, i + 1));
        var worn = new ItemStack(Items.DIAMOND_CHESTPLATE);
        worn.setDamageValue(120);
        gear.add(worn);
        gear.add(RaidKit.supply("impact")); // Never eligible for an AI corpse.
        gear.add(RaidKit.supply("medkit"));
        gear.add(RaidLoop.item("c4"));
        gear.add(RaidLoop.item(rules.stations.get(new BlockPos(0, 81, 73))));
        gear.add(RaidLoop.item(rules.stations.get(new BlockPos(2, 89, 66))));
        var expected = gear.stream().map(ItemStack::copy).toList();
        var box = new CorpseLoot.PlayerBox(rules, "A", new Vec3(3.5, 68, .5), gear);
        var stored = new ArrayList<ItemStack>();
        box.forEach(stored::add);
        check(stored.size() == expected.size() && RaidLoop.token(stored.getFirst()).equals("c4"),
                "full player gear and priority mission items across 27-slot page");
        for (var stack : expected)
            check(stored.stream().filter(s -> ItemStack.matches(s, stack)).count() == 1,
                    "preserve every count, component and unfiltered player item: " + stack);
        var boxes = List.of(box);
        var origin = new BlockPos(0, 68, 0);
        var locations = RaidSupplies.stored(boxes, origin);
        check(locations.get("c4").contains("A 的遗物箱") && locations.get("c4").contains("东3格")
                && locations.containsKey("blowtorch_kitchen") && locations.containsKey("blowtorch_crew"),
                "both torches and C4 are locatable");
        box.clear();
        stored.clear();
        box.forEach(stored::add);
        check(stored.isEmpty() && RaidSupplies.stored(boxes, origin).isEmpty(), "no hidden leftovers on cleanup");
    }

    private static void torches(RaidRules rules) {
        var pos = new BlockPos(0, 81, 73);
        var kitchen = rules.stations.get(pos);
        var crew = rules.stations.get(new BlockPos(2, 89, 66));
        check(kitchen != null && kitchen.id().equals("blowtorch_kitchen") && kitchen.item().equals("blowtorch")
                && RaidSupplies.label(kitchen).contains("餐厅后厨"), "3F kitchen furnace");
        check(crew != null && crew.id().equals("blowtorch_crew") && crew.item().equals(kitchen.item()), "crew spare");
        rules.stage = 4;
        check(RaidSupplies.state(rules, kitchen, Map.of(), "").contains("阶段 5"), "kitchen not open early");
        rules.stage = 5;
        check(RaidSupplies.state(rules, kitchen, Map.of(), "").contains("待领取")
                && RaidSupplies.state(rules, crew, Map.of(), "").contains("阶段 6"), "Wedge stage");

        var world = RaidDoorRegression.grid(Map.of(pos, Blocks.BLAST_FURNACE.defaultBlockState(),
                pos.south(), Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState(),
                pos.above(2), Blocks.OAK_PLANKS.defaultBlockState()));
        var center = Vec3.atCenterOf(pos);
        java.util.function.Predicate<Vec3> visible = eye -> RaidSupplies.visible(kitchen, pos,
                world.clip(new ClipContext(eye, center, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE,
                        CollisionContext.empty())));
        check(visible.test(center.add(0, .12, -2)) && !visible.test(center.add(0, .12, 2))
                && !visible.test(center.add(0, 4.12, 0)), "reach furnace inside kitchen only");

        rules.taken.add(kitchen.id());
        rules.stage = 6;
        check(RaidSupplies.state(rules, crew, Map.of("blowtorch", "A"), "").contains("备用"), "alternate torch");
        rules.taken.add(crew.id());
        var first = RaidLoop.item(kitchen).copy();
        var second = RaidLoop.item(crew).copy();
        check(RaidLoop.token(first).equals("blowtorch") && RaidLoop.token(second).equals("blowtorch"),
                "both station items unlock the same hatch");
        check(rules.taken.remove(RaidLoop.stockId(first)) && rules.taken.contains(crew.id())
                && rules.taken.remove(RaidLoop.stockId(second)), "handoff copies retain independent station stock");
        rules.opened.add("frozen");
        check(RaidSupplies.done(rules, kitchen.item()) && RaidSupplies.done(rules, crew.item()), "hatch completes both");
    }

    static void run(JsonObject map) {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var poll = new RaidBallot();
        check(poll.open("A", 90) && poll.remaining(90) == 600, "30 second ballot");
        var id = poll.id;
        check(!poll.passed(List.of(a), true, 91) && !poll.open("B", 91), "no automatic solo loss or restart");
        check(poll.cast(id, a, YES, 92) && !poll.cast(id, a, YES, 93)
                && poll.passed(List.of(a), true, 94), "explicit solo consent");
        check(!poll.passed(List.of(a,b), true, 94) && poll.cast(id, b, NO, 95)
                && poll.count(NO) == 1 && poll.count(YES) == 1, "downed voter still needed");
        check(poll.cast(id, b, YES, 96) && poll.passed(List.of(a,b), true, 96)
                && !poll.passed(List.of(a,b), false, 96), "online unanimity");
        check(poll.cast(id, a, UNDO, 97) && !poll.passed(List.of(a,b), true, 97), "withdraw");
        poll.votes.remove(b);
        check(poll.count(YES) == 0 && !poll.passed(List.of(), true, 98), "reconnect never counts as consent");
        check(poll.cast(id, b, YES, 689) && !poll.cast(id, a, YES, 690)
                && !poll.passed(List.of(b), true, 690), "expiry boundary");
        poll.close();
        check(poll.votes.isEmpty() && !poll.open("B", 1289) && poll.cooldown(1289) == 1
                && poll.open("B", 1290) && !poll.cast(id, b, YES, 1291), "cooldown and stale links");

        var aCart = new RaidKit.Cart();
        var bCart = new RaidKit.Cart();
        var initial = RaidKitMenu.Seat.from("B", bCart);
        check(RaidKitMenu.withBuyers(List.of(initial))[0].contains("无人选购 C4"), "explicitly show missing C4");
        aCart.change(RaidKit.C4_SLOT, true, 5);
        aCart.ready = true;
        bCart.change(RaidKit.C4_SLOT, true, 5);
        var seats = List.of(RaidKitMenu.Seat.from("A", aCart), RaidKitMenu.Seat.from("B", bCart));
        check(RaidKitMenu.teamTitle(seats).equals("小队 2/4 · 已准备 1/2"), "live occupancy and readiness");
        check(!initial.equals(seats.get(1)), "C4 change alone invalidates the roster");
        var buyers = RaidKitMenu.withBuyers(seats, "说明");
        check(buyers.length == 3 && buyers[0].equals("说明") && buyers[1].contains("A")
                && buyers[1].contains("已准备") && buyers[2].contains("B") && buyers[2].contains("配装中"),
                "multiple C4 buyers, readiness kept separate");
        bCart.change(RaidKit.C4_SLOT, false, 5);
        var refunded = RaidKitMenu.Seat.from("B", bCart);
        check(initial.equals(refunded) && RaidKitMenu.withBuyers(List.of(seats.getFirst(), refunded)).length == 1
                && RaidKitMenu.withBuyers(List.of(refunded))[0].contains("无人选购"), "refund then last buyer leaves");
        check(RaidKitMenu.EXIT >= RaidKit.SLOT_COUNT && RaidKitMenu.TEAM != RaidKitMenu.EXIT
                && RaidKitMenu.TEAM != RaidKitMenu.BACK, "independent controls");
        for (var type : ClickType.values()) for (int i = 0; i < 54; i++) {
            check(RaidKitMenu.joinClick(i, 0, type) == (type == ClickType.PICKUP && i == RaidKitMenu.JOIN)
                    && !RaidKitMenu.joinClick(i, 1, type), "viewing or alternate click must not enroll");
        }

        var rules = new RaidRules(map, 0);
        var card = rules.stations.values().stream().filter(s -> s.id().equals("engine_keycard")).findFirst().orElseThrow();
        check(RaidSupplies.label(card).contains("医务室") && RaidSupplies.label(card).contains(card.name()), "card location");
        var start = new BlockPos(-12, 71, 0);
        var target = start.offset(3, 4, -4);
        check(RaidSupplies.direction(start, target).equals("东北5格 ↑4格")
                && RaidSupplies.direction(start.offset(118, -9, -761), target.offset(118, -9, -761))
                .equals(RaidSupplies.direction(start, target)), "translated heading");
        check(rules.objective(false).equals("绞车室取绿棒 · 医务室取更衣室门卡"), "only actionable first-stage prompts");
        check(RaidSupplies.state(rules, card, Map.of(), "").contains("待领取"), "missing stock");
        rules.taken.add(card.id());
        check(RaidSupplies.state(rules, card, Map.of(card.item(), "B"), "").contains("已领取"), "taken");
        rules.opened.add("locker");
        check(RaidSupplies.done(rules, card.item()), "card consumed by correct room");
        playerBox(rules);
        torches(rules);
        int idValue = 726001;
        for (String key : List.of("green_flare", "engine_keycard", "blowtorch", "c4")) {
            var stack = RaidLoop.item(key);
            check(RaidLoop.token(stack.copy()).equals(key) && stack.get(DataComponents.CUSTOM_MODEL_DATA).value() == idValue++,
                    "mission identity and appearance survive transfer");
        }
        check(RaidKit.supply("c4").get(DataComponents.CUSTOM_MODEL_DATA).value() == 726004
                && !Items.PAPER.getDefaultInstance().has(DataComponents.CUSTOM_MODEL_DATA), "preview and ordinary paper");
        System.out.println("Raid UI regression passed (ballots, lobby, C4 buyers, player loot, supply directions, model IDs)");
    }
}
