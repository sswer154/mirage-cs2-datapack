package com.sandrone.cs2ai;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.tacz.guns.api.event.common.GunFireEvent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.EnumMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.ICancellableEvent;
import net.neoforged.fml.LogicalSide;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;

public final class RaidLoopRegression {
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static void reject(JsonObject map, String label) {
        try {
            new RaidRules(map, 0);
            throw new AssertionError(label);
        } catch (IllegalArgumentException expected) {
            // Invalid rules must not start a round.
        }
    }

    private static void flexibleRules(JsonObject base) {
        var map = RaidWorldRegression.v3(base);
        var chain = RaidWorldRegression.gate(map, "chain");
        chain.remove("ticks");
        chain.remove("countdownTicks");
        check(new RaidRules(map, 0).gates.get("chain").ticks() == 160, "chain default without legacy duration");
        chain.addProperty("countdownTicks", 120);
        check(new RaidRules(map, 0).gates.get("chain").ticks() == 120, "legacy duration");
        chain.addProperty("ticks", 47);
        var ret = RaidWorldRegression.gate(map, "return");
        ret.addProperty("ticks", 39);
        ret.add("approachBox", JsonParser.parseString("{\"min\":[6,104,34],\"max\":[8,105,36]}"));
        ret.add("face", JsonParser.parseString("{\"min\":[6,104,37],\"max\":[6,106,39]}"));
        ret.add("interactBlock", JsonParser.parseString("[6,105,40]"));
        ret.add("faces", JsonParser.parseString("[{\"min\":[12,104,37],\"max\":[12,106,39]}]"));
        ret.add("interactBlocks", JsonParser.parseString("[[12,105,40]]"));
        map.add("doors", JsonParser.parseString("{\"normalOpenTicks\":19,\"normalCloseTicks\":8,\"interactReach\":3.75}"));
        var stations = map.getAsJsonObject("interactions");
        var torch = stations.remove("blowtorch_kitchen").getAsJsonObject();
        torch.addProperty("name", "酒精喷灯 · 轮机检修台");
        torch.addProperty("stage", 2);
        stations.add("blowtorch_engine", torch);
        torch.remove("block");
        torch.add("blocks", JsonParser.parseString("[[-13,57,-27],[-13,61,-27]]"));
        var armory = stations.getAsJsonObject("armory");
        armory.remove("blocks");
        armory.add("block", JsonParser.parseString("[13,69,25]"));

        var rules = new RaidRules(map, 0);
        check(rules.normalDoorOpenTicks == 19 && rules.normalDoorCloseTicks == 8 && rules.interactReach == 3.75,
                "ordinary door overrides");
        var engine = rules.gates.get("engine");
        check(engine.matches(new BlockPos(-8,68,24)) && engine.matches(new BlockPos(8,69,24))
                && !engine.matches(new BlockPos(0,68,24)), "both faces and gap");
        check(engine.matches(new BlockPos(-9,69,24)) && engine.matches(new BlockPos(9,69,24)), "both buttons");
        check(engine.distanceToSqr(new Vec3(8.5,68.5,23.5)) == 1
                && engine.distanceToSqr(new Vec3(-9.5,69.5,24.5)) == 1, "reach from either side");
        check(engine.center().equals(new Vec3(.5,69,24.5)), "paired gate center");
        var bridge = rules.gates.get("return");
        check(bridge.matches(new BlockPos(6,104,37)) && bridge.matches(new BlockPos(12,104,37))
                && bridge.matches(new BlockPos(6,105,40)) && bridge.matches(new BlockPos(12,105,40)),
                "single and array keys together");
        check(bridge.ticks() == 39 && rules.gates.get("chain").ticks() == 47, "explicit ticks take precedence");
        rules.opened.add("frozen");
        check(bridge.allowedSide(new BlockPos(6,104,34)) && bridge.allowedSide(new BlockPos(8,105,36))
                && rules.denied(bridge, new BlockPos(7,104,35), false,false,false,false) == null,
                "approach box includes edges and supersedes X test");
        check(!bridge.allowedSide(new BlockPos(5,104,35)) && !bridge.allowedSide(new BlockPos(7,104,37))
                && !bridge.allowedSide(new BlockPos(7,106,35)), "approach box rejects outside X/Z/Y");
        var stock = rules.stations.get(new BlockPos(-13,57,-27));
        check(stock != null && stock == rules.stations.get(new BlockPos(-13,61,-27))
                && stock.item().equals("blowtorch") && stock.stage() == 2
                && RaidSupplies.label(stock).contains("轮机检修台"), "legacy multi-block station shares stock");
        check(rules.stations.values().stream().filter(s -> s.id().equals("armory")).count() == 1,
                "single-block armory");
        var split = map.deepCopy();
        split.getAsJsonArray("botZones").add(JsonParser.parseString("""
                {"zoneId":"BotZoneExtra","stage":1,"aabb":{"min":[19,68,61],"max":[20,71,62]},
                 "counts":[1,1,1,1],"spawns":[{"role":"rogue","pos":[19.5,68,61.5],"yaw":90}]}
                """));
        split.add("enemyTotals", JsonParser.parseString("[35,41,47,49]"));
        check(RaidZones.read(split, 1).size() == 8, "manifest controls zone count");
        var invalid = map.deepCopy();
        invalid.getAsJsonObject("doors").addProperty("interactReach", 0);
        reject(invalid, "zero reach");
        invalid = map.deepCopy();
        invalid.getAsJsonObject("doors").addProperty("normalCloseTicks", 1.5);
        reject(invalid, "fractional duration");
        invalid = map.deepCopy();
        RaidWorldRegression.gate(invalid, "captain").addProperty("ticks", -1);
        reject(invalid, "negative duration");
        torch.remove("blocks");
        reject(map, "station without any blocks");
    }

    private static void shiftRoute(com.google.gson.JsonElement node, BlockPos delta) {
        if (node.isJsonObject()) {
            node.getAsJsonObject().entrySet().forEach(e -> shiftRoute(e.getValue(), delta));
        } else if (node.isJsonArray()) {
            var row = node.getAsJsonArray();
            if (row.size() == 3 && row.get(0).isJsonPrimitive()) {
                int[] add = {delta.getX(), delta.getY(), delta.getZ()};
                for (int i = 0; i < 3; ++i)
                    row.set(i, new com.google.gson.JsonPrimitive(row.get(i).getAsDouble() + add[i]));
            } else row.forEach(e -> shiftRoute(e, delta));
        }
    }

    private static void engineExits(JsonObject base) {
        for (var offset : List.of(BlockPos.ZERO, new BlockPos(1028, -19, -2912))) {
            var map = base.deepCopy();
            for (var key : List.of("gates", "interactions", "checkpoints", "botZones", "extraction"))
                shiftRoute(map.get(key), offset);
            var rules = new RaidRules(map, 1500);
            check(RaidLoop.stagesToSpawn(2).isEmpty(), "stage 2 waits for engine midpoint");
            check(RaidLoop.stagesToSpawn(3).containsAll(List.of(3, 4)), "stage 3 spawns stern and bend");
            for (int size = 1; size <= 4; size++) {
                int activated = 0;
                for (var zone : RaidZones.read(map, size)) {
                    if (!RaidZones.activatedAt(3, zone.id())) continue;
                    check(RaidLoop.stagesToSpawn(3).contains(zone.stage()), "active zone missing from spawn plan");
                    activated += zone.placements().size();
                    for (var bot : zone.placements()) {
                        int deck = zone.id().equals("BotZoneStern") ? 76 : 68;
                        check(bot.pos().y == offset.getY() + deck, "landing alarm moved a fox to another deck");
                    }
                }
                check(activated == List.of(8, 10, 12, 13).get(size - 1), "landing population " + size);
            }
            var pad = offset.offset(0, 76, -101);
            var lower = offset.offset(16, 68, -92);
            for (int x : new int[]{-15, -14, -1, 0, 1, 14, 15}) {
                int z = Math.abs(x) <= 1 ? -35 : -37;
                var top = offset.offset(x, 76, z);
                rules.stage = 1;
                check(rules.walk(top) == 1, "cannot skip the engine stage");
                rules.stage = 2;
                check(rules.walk(top) == 3 && rules.walk(top.north()) == 3 && rules.walk(top.above()) == 3,
                        "upper tread and landing " + top);
                check(rules.walk(top.below()) == 2 && rules.walk(top.below(4)) == 2
                        && rules.walk(top.above(4)) == 2, "only the upper landing triggers " + top);
                check(!rules.stern.has(top) && !rules.pad.has(top), "landing is not a combat zone or extraction pad");
                rules.stage = rules.walk(top);
                check(rules.walk(top) == 3 && rules.walk(pad) == 3 && rules.walk(offset.offset(-16, 72, -87)) == 3,
                        "do not advance again on deck or the 1F platform");
                check(rules.walk(lower) == 4 && rules.walk(offset.offset(-16, 68, -92)) == 4,
                        "direct descent to either B1 entrance");
                check(rules.denied(rules.gates.get("chain"), top, true, true, true, true) != null,
                        "stairs alone cannot open the chain gate");
            }
            rules.stage = 2;
            check(rules.walk(pad) == 3 && rules.walk(lower) == 2 && rules.walk(offset.offset(6, 76, -35)) == 2,
                    "helipad fallback, no B1 or unrelated hangar shortcut");
            if (!offset.equals(BlockPos.ZERO))
                check(rules.walk(new BlockPos(-1, 76, -35)) == 2, "original coordinates disabled after translation");
            map.remove("doors");
            RaidWorldRegression.gate(map, "engine").remove("faces");
            var legacy = new RaidRules(map, 1500);
            legacy.stage = 2;
            check(legacy.walk(offset.offset(-1, 76, -35)) == 3, "legacy ship without service door array");
        }
    }

    private static void repairs(JsonObject map) {
        var rules = new RaidRules(map, 1200);
        var member = new RaidLoop.Member(null);
        var gear = new EnumMap<EquipmentSlot, ItemStack>(EquipmentSlot.class);
        for (var slot : RaidArmor.SLOTS) gear.put(slot, RaidArmor.create(4, slot, null));
        var kit = RaidKit.supply("repair_kit");
        var pos = Vec3.atCenterOf(new BlockPos(-5, 76, -56));
        var paid = new RaidLoop.Repair(pos, InteractionHand.MAIN_HAND, kit);
        var free = new RaidLoop.Repair(pos, null, ItemStack.EMPTY);
        check(member.startRepair(rules, paid, 3, gear::get) != null && kit.getCount() == 1, "no wear, no kit");
        gear.values().forEach(piece -> piece.setDamageValue(50));
        check(member.startRepair(rules, free, 3, gear::get) != null && !member.repaired, "stage one");
        rules.stage = 2;
        Runnable start = () -> {
            check(member.startRepair(rules, paid, 3, gear::get) == null, "begin repair");
            check(!member.stepRepair(rules, 3, pos, kit, gear::get) && member.progress == 1, "first tick");
        };
        Runnable cancelled = () -> check(member.repair == null && member.progress == 0 && kit.getCount() == 1
                && !member.repaired && gear.values().stream().allMatch(piece -> piece.getDamageValue() == 50),
                "interrupt without payment or partial repair");
        for (var event : List.<ICancellableEvent>of(
                new GunFireEvent(null, ItemStack.EMPTY, LogicalSide.SERVER) {
                    @Override public void postEventToKubeJS(GunFireEvent ignored) {}
                }, new AttackEntityEvent(null, null), new LivingIncomingDamageEvent(null, null))) {
            start.run();
            RaidLoop.interrupt(member, event);
            cancelled.run();
        }
        start.run();
        member.cancel();
        cancelled.run();
        start.run();
        member.stepRepair(rules, 4, pos, kit, gear::get);
        cancelled.run();
        start.run();
        member.stepRepair(rules, 3, pos, ItemStack.EMPTY, gear::get);
        cancelled.run();
        start.run();
        member.stepRepair(rules, 3, pos, kit.copy(), gear::get);
        cancelled.run();
        start.run();
        member.stepRepair(rules, 3, pos.add(2.01, 0, 0), kit, gear::get);
        cancelled.run();
        start.run();
        member.bleed = 1;
        member.stepRepair(rules, 3, pos, kit, gear::get);
        cancelled.run();
        member.bleed = 0;
        check(member.startRepair(rules, free, 3, gear::get) == null, "bench stage 2");
        member.stepRepair(rules, 3, pos.add(5.01, 0, 0), ItemStack.EMPTY, gear::get);
        cancelled.run();
        for (var action : List.of(paid, free)) {
            if (action.bench()) {
                check(member.startRepair(rules, free, 3, gear::get) != null && !member.repaired, "perfect armor");
                gear.values().forEach(piece -> piece.setDamageValue(50));
                rules.stage = 3;
            }
            check(member.startRepair(rules, action, 3, gear::get) == null, "valid start");
            var boundary = pos.add(action.bench() ? 5 : 2, 0, 0);
            for (int t = 1; t <= 200; t++) {
                boolean done = member.stepRepair(rules, 3, boundary, action.kit(), gear::get);
                check(done == (t == 200), "200t duration " + t);
                if (!done) check(!member.repaired && (action.bench() || kit.getCount() == 1)
                        && RaidArmor.damaged(gear::get) && member.progress == t, "no early charge");
            }
            check(kit.isEmpty() && member.repair == null && member.repaired == action.bench()
                    && gear.values().stream().allMatch(piece -> piece.getDamageValue() == 0), "repair full set");
        }
        gear.get(EquipmentSlot.FEET).setDamageValue(1);
        check(member.startRepair(rules, free, 3, gear::get).contains("已使用") && rules.points == 1200,
                "free bench only once");
        check(new RaidLoop.Member(null).startRepair(rules, free, 3, gear::get) == null, "per member");
    }

    private static void rescue() {
        var hit = RaidDamage.attacker(Component.literal("巴维尔"), Component.literal("M4A1"), true);
        check(RaidLoop.casualty("队员", hit, false).getString().contains("被 巴维尔 [M4A1] [爆头] 击倒"),
                "down message preserves source and gun");
        var he = RaidDamage.attacker(Component.literal("敌人"), Component.literal("高爆手雷"), false);
        String death = RaidLoop.casualty("队员", he, true).getString();
        check(death.contains("[高爆手雷] 击杀") && !death.contains("爆头") && !death.contains("20 秒"),
                "second lethal hit has no rescue prompt or previous gun");
        check(!RaidLoop.casualty("队员", null, false).getString().contains("被 "), "no invented attacker");
        var victim = new RaidLoop.Member(null);
        var first = new RaidLoop.Member(null);
        var second = new RaidLoop.Member(null);
        var team = List.of(victim, first, second);
        var pose = new AtomicReference<Pose>();
        victim.startBleed(Vec3.ZERO, pose::set);
        check(victim.bleed == RaidRules.BLEED && !victim.up() && pose.get() == Pose.SWIMMING,
                "knockdown forces prone immediately");
        for (int i = 1; i < RaidRules.BLEED; i++) {
            pose.set(null);
            check(!victim.stepBleed(team, pose::set) && pose.get() == Pose.SWIMMING
                    && victim.bleed == RaidRules.BLEED - i, "unassisted bleed reapplies prone");
        }
        first.target = victim;
        for (int i = 1; i < RaidRules.RESCUE; i++) {
            pose.set(null);
            check(!first.stepRescue(team, pose::set) && first.progress == i, "full rescue duration");
            check(!victim.stepBleed(team, pose::set) && victim.bleed == 1 && !victim.dead
                    && pose.get() == Pose.SWIMMING && victim.bleedStatus(team).contains("倒计时已锁定"),
                    "last bleed tick held while being rescued");
        }
        second.target = victim;
        second.progress = 3;
        check(first.stepRescue(team, pose::set) && victim.up() && pose.get() == null
                && first.target == null && second.target == null && second.progress == 0,
                "revive releases pose and clears all helpers");
        check(victim.downs == 1 && first.rescues == 1 && second.rescues == 0, "credit a successful rescue once");
        check(!victim.stepBleed(team, pose::set) && victim.up() && pose.get() == null, "no bleed after revive");

        victim.stay = 15;
        victim.target = first;
        victim.progress = 11;
        victim.startBleed(Vec3.ZERO, pose::set);
        check(victim.dead && victim.downs == 1 && victim.bleed == 0 && victim.stay == 0
                && victim.target == null && victim.progress == 0 && pose.get() == null,
                "second lethal hit after rescue bypasses bleed and cancels interaction");
        victim.startBleed(Vec3.ZERO, pose::set);
        check(victim.dead && victim.downs == 1 && !victim.up(), "dead player cannot re-enter rescue");
        victim = new RaidLoop.Member(null);
        team = List.of(victim, first, second);
        victim.startBleed(Vec3.ZERO, pose::set);
        victim.bleed = 2;
        victim.startBleed(Vec3.ZERO, pose::set);
        check(!victim.dead && victim.downs == 1 && victim.bleed == 2, "duplicate hit during bleed ignored");
        first.target = second.target = victim;
        first.cancel();
        check(!victim.stepBleed(team, pose::set) && victim.bleed == 2, "any remaining helper keeps lock");
        RaidLoop.interrupt(second, new AttackEntityEvent(null, null));
        check(!victim.stepBleed(team, pose::set) && victim.bleed == 1 && !victim.bleedStatus(team).contains("锁定")
                && pose.get() == Pose.SWIMMING, "interruption resumes exact remaining bleed time");
        first.bleed = 1;
        second.dead = true;
        first.target = second.target = victim;
        check(victim.stepBleed(team, pose::set) && victim.dead && !victim.up() && pose.get() == null,
                "downed or dead helpers cannot prevent timeout and pose release");
    }

    private static void reconnect() {
        for (int phase = 0; phase <= 9; phase++) {
            check(RaidLoop.idle(phase) == (phase == 0 || phase == 7), "post-match lobby " + phase);
        }
        var seats = new ReconnectWindow();
        var first = java.util.UUID.randomUUID();
        var last = java.util.UUID.randomUUID();
        seats.disconnect(first, 2, 100);
        check(!seats.paused() && seats.reconnect(first, 100 + 119 * 20), "119s individual return");
        check(!seats.reconnect(first, 2490), "no duplicate resume");
        seats.disconnect(first, 2, 2500);
        seats.disconnect(first, 2, 4700);
        seats.disconnect(last, 2, 4800);
        check(seats.paused() && seats.expired(4899).isEmpty(), "no early timeout");
        check(seats.expired(4900).isEmpty() && seats.serverDeadline(4900, 4900) == 5000,
                "personal deadline is frozen during a team pause");
        check(seats.paused() && seats.reconnect(last, 4800 + 59 * 20), "last member returns after 59s");
        check(!seats.paused() && seats.now(5981) == 4801, "match timers advanced once");
        check(seats.expired(6079).isEmpty() && seats.expired(6080).equals(List.of(first))
                && !seats.reconnect(first, 6080), "100 active ticks left, duplicate logout did not extend it");
        seats.remove(first, 6080);
        seats.clear();
        seats.disconnect(last, 1, 6000);
        check(!seats.teamExpired(7199) && seats.teamExpired(7200) && !seats.reconnect(last, 7200),
                "solo grace expires at 60s, including login at the deadline");
        seats.clear();
        check(!seats.offline(last) && !seats.paused() && seats.now(7200) == 7200, "no cross-match state");
    }

    private static void nightLock() {
        var time = new AtomicLong(50_000L);
        var rules = new GameRules();
        var cycle = rules.getRule(GameRules.RULE_DAYLIGHT);
        var midnight = RaidWorld.Time.MIDNIGHT;
        check(midnight.apply(time.get(), rules, null, time::set)
                && time.get() == 18_000L && !cycle.get(), "lock at midnight on entry");
        check(!midnight.apply(time.get(), rules, null, time::set), "no repeated sync while locked");
        time.set(6_000L);
        check(midnight.apply(time.get(), rules, null, time::set)
                && time.get() == 18_000L && !cycle.get(), "repair external time change");
        cycle.set(true, null);
        check(midnight.apply(time.get(), rules, null, time::set)
                && !cycle.get() && time.get() == 18_000L, "repair external cycle change");
    }

    public static void main(String[] args) throws Exception {
        var map = JsonParser.parseString(Files.readString(Path.of(
                "../../数据包/cs2_bomb_datapack/data/cs2/icebreaker/raid_v3.json"))).getAsJsonObject();
        for (int i = 1; i <= 4; ++i) {
            check(RaidRules.budget(i) == List.of(5200,4500,4200,4000).get(i-1), "budget");
        }
        var r = new RaidRules(map, 1499);
        check(r.normalDoorOpenTicks == 16 && r.normalDoorCloseTicks == 12 && r.interactReach == 5, "door defaults");
        check(r.gates.values().stream().map(RaidRules.Gate::ticks).toList()
                .equals(List.of(16,160,16,80,100,60,80,60)), "gate durations");
        var p = new BlockPos(0,104,65);
        var ret = r.gates.get("return");
        check(r.denied(ret,p,true,true,true,true) != null, "sequence");
        r.opened.add("frozen");
        check(r.denied(ret,p,false,false,false,true) == null, "bridge");
        check(r.denied(ret,new BlockPos(0,104,62),true,true,true,true) != null, "one way");
        check(r.denied(r.gates.get("engine"),p,false,true,true,true) == null, "free engine passage");
        check(r.denied(r.gates.get("locker"),p,false,true,true,true) != null
                && r.denied(r.gates.get("locker"),p,true,true,true,true) == null, "changing room requires key");
        check(r.walk(new BlockPos(16,68,6)) == 2 && r.walk(new BlockPos(-13,68,39)) == 1
                && r.walk(new BlockPos(0,76,-101)) == 1, "engine zone only, no skipping stages");
        check(r.denied(r.gates.get("chain"),p,false,true,true,true) != null, "no skip");
        check(r.denied(r.gates.get("code_2"),p,true,true,true,false) != null, "code_2 requires code_1");
        r.opened.add("code_1");
        check(r.denied(r.gates.get("code_2"),p,true,true,true,false) == null, "code_2 opens without rooms clear");
        r.opened.remove("frozen");
        check(r.denied(r.gates.get("frozen"),p,true,true,true,false) != null, "frozen requires code_2 and rooms clear");
        r.opened.add("code_2");
        check(r.denied(r.gates.get("frozen"),p,true,true,true,false) != null, "frozen waits for rooms clear");
        check(r.denied(r.gates.get("frozen"),p,true,true,false,true) != null, "frozen requires blowtorch");
        check(r.denied(r.gates.get("frozen"),p,true,true,true,true) == null, "frozen opens when clear and torch held");
        r.opened.remove("code_1");
        r.opened.remove("code_2");
        r.opened.add("frozen");
        check(!r.stations.containsKey(new BlockPos(-7,61,-26))
                && r.stations.values().stream().noneMatch(s -> s.id().equals("blowtorch_engine"))
                && r.stations.values().stream().filter(s -> s.item().equals("blowtorch")).count() == 2,
                "no engine torch or implicit station coordinates");
        check(r.stations.values().stream().filter(s -> s.id().equals("armory")).count()==5, "armory");
        r.stage = 2;
        check(r.walk(new BlockPos(0,76,-101))==3, "pad");
        r.stage = 3;
        check(r.walk(new BlockPos(0,76,-101))==3 && r.walk(new BlockPos(-12,72,-69))==4, "fork");
        check(RaidLoop.stagesToSpawn(1).equals(List.of(1)), "stage 1 spawns deck");
        check(RaidLoop.stagesToSpawn(2).isEmpty(), "stage 2 waits for engine midpoint without pre-spawning helipad");
        check(RaidLoop.stagesToSpawn(3).equals(List.of(3, 4)), "stage 3 pre-spawns uturn and chain");
        check(RaidLoop.stagesToSpawn(4).equals(List.of(4)), "stage 4 fallback spawn");
        check(RaidLoop.stagesToSpawn(5).equals(List.of(5)), "stage 5 spawns wedge");
        check(RaidLoop.stagesToSpawn(6).equals(List.of(6)), "stage 6 retains the idempotent rooms fallback");
        check(RaidLoop.stagesToSpawn(7).isEmpty(), "stage 7 spawns nothing");
        check(!r.signal(true, true) && !r.paid && r.points == 1499, "short");
        r.stage = 5;
        r.award(false);
        check(r.points == 1499, "no award");
        var archive = r.gates.get("code_1");
        check(!r.manual(archive) && r.denied(archive, p, true, true, true, true) != null, "archive locked");
        check(r.award(true) && !r.award(true) && r.points == 3499, "single award");
        check(r.manual(archive) && r.stage == 5 && !r.opened.contains("code_1")
                && !r.objective(false).contains("一号") && r.denied(r.gates.get("code_2"), p, true, true, true, true) != null,
                "reward makes both archive doors manual, does not advance the stage");
        check(!r.archiveOpened(p) && r.archiveOpened(archive.faces().getFirst().min())
                && !r.archiveOpened(archive.faces().getLast().min())
                && r.denied(r.gates.get("code_2"), p, true, true, true, true) == null, "first actual opening is sticky");
        var deck = new RaidRules(map, 0);
        deck.stage = 6;
        deck.opened.addAll(List.of("code_1", "code_2"));
        check(deck.objective(false).contains("船员区黑狐") && !deck.objective(true).contains("黑狐")
                && deck.objective(true).contains("喷灯"), "no stale clear objective after early kills");
        deck.opened.add("frozen");
        check(!deck.objective(true).contains("喷灯") && deck.objective(true).contains("船长室"),
                "open hatch leads to the cabin");
        check(!r.signal(false,true) && !r.signal(true,false) && r.signal(true,true)
                && !r.signal(true,true) && r.points==1999 && r.extractTicks==300, "single payment");
        check(RaidRules.blastDamage(2)>=20 && RaidRules.blastDamage(3)>RaidRules.blastDamage(5)
                && RaidRules.blastDamage(5)>0 && RaidRules.blastDamage(5.01)==0, "radius");
        check(r.left == 60000 && RaidRules.BLEED==2400 && RaidRules.RESCUE==400, "limits");
        engineExits(map);
        flexibleRules(map);
        RaidDoorRegression.bootstrap();
        RaidUiRegression.run(map);
        nightLock();
        rescue();
        reconnect();
        repairs(map);
        System.out.println("RaidLoopRegression passed");
    }
}
