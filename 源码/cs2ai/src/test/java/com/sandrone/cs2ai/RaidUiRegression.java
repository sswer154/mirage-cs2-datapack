package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;

import static com.sandrone.cs2ai.RaidBallot.Choice.*;

final class RaidUiRegression {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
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

        var seats = List.of(new RaidKitMenu.Seat("A", true), new RaidKitMenu.Seat("B", false));
        check(RaidKitMenu.teamTitle(seats).equals("小队 2/4 · 已准备 1/2"), "live occupancy and readiness");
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
        check(RaidSupplies.state(rules, card, Map.of(), "").contains("待领取"), "missing stock");
        rules.taken.add(card.id());
        check(RaidSupplies.state(rules, card, Map.of(card.item(), "B"), "").contains("已领取"), "taken");
        rules.opened.add("locker");
        check(RaidSupplies.done(rules, card.item()), "card consumed by correct room");
        var torch = rules.stations.values().stream().filter(s -> s.id().equals("blowtorch_crew")).findFirst().orElseThrow();
        check(RaidSupplies.state(rules, torch, Map.of(), "").contains("阶段 6"), "later stock locked");
        rules.stage = 6;
        check(RaidSupplies.state(rules, torch, Map.of("blowtorch", "A"), "").contains("备用"), "alternate torch");
        int idValue = 726001;
        for (String key : List.of("green_flare", "engine_keycard", "blowtorch", "c4")) {
            var stack = RaidLoop.item(key);
            check(RaidLoop.token(stack.copy()).equals(key) && stack.get(DataComponents.CUSTOM_MODEL_DATA).value() == idValue++,
                    "mission identity and appearance survive transfer");
        }
        check(RaidKit.supply("c4").get(DataComponents.CUSTOM_MODEL_DATA).value() == 726004
                && !Items.PAPER.getDefaultInstance().has(DataComponents.CUSTOM_MODEL_DATA), "preview and ordinary paper");
        System.out.println("Raid UI regression passed (ballots, lobby, supply directions, model IDs)");
    }
}
