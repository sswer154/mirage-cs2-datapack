package com.sandrone.cs2pve.hunt;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Pure Java checks for the same route, countdown, queue and checkpoint state used by the live session. */
public final class HuntRouteRegression {
    private static final UUID A = new UUID(0, 1);
    private static final UUID B = new UUID(0, 2);
    private static final List<UUID> TEAM = List.of(A, B, new UUID(0, 3), new UUID(0, 4));

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        var sample = HuntMapDef.fromJson("""
                {"id":"test","anchorOrigin":[10,2,8],"spawnOffset":[10,2,8],
                 "destructibles":[{"id":"side","kind":"NEST","pos":[19,-2,15]}],
                 "stages":[
                   {"id":"tracks","arrival":[14,2,6,20,4,10],"next":["power"],"waveBudget":8,
                    "gates":[[22,2,6,22,5,10]],"destructibleIds":["side"],
                    "portals":[{"id":"main","pos":[21,2,7]},{"id":"below","pos":[20,-2,15],"requiresNest":"side"}]},
                   {"id":"power","arrival":[25,2,6,35,4,10],"assembly":true,"confirm":true,
                    "type":"HOLD_TIMER","durationSeconds":60,"isCheckpoint":true,"next":["escape"],
                    "entryGates":[[36,2,6,36,5,10]],"destructibleIds":["side"],
                    "portals":[{"id":"front","pos":[30,2,5]},{"id":"rear","pos":[23,2,8],"requiresNest":"side"}]},
                   {"id":"escape","type":"ESCAPE_RUN","arrival":[37,2,6,39,4,10],"durationSeconds":90,
                    "assembly":true,"objectivePos":[100,2,8]}]}
                """);
        var validation = HuntStageGraph.validate(sample);
        check(validation.valid(), "fixture invalid " + validation.errors());
        var gate = sample.stages().getFirst().gates().getFirst();
        check(gate.volume() == 20 && gate.contains(gate.min()) && gate.contains(gate.max()), "inclusive gate");
        var anchor = new HuntMapDef.Vec3i(1250, 36, -2597);
        var min = gate.min().resolve(sample.anchorOrigin(), anchor);
        check(min.equals(new HuntMapDef.Vec3i(1262, 36, -2599)), "nonzero origin translation");
        check(!gate.contains(gate.min().add(new HuntMapDef.Vec3i(0, -1, 0))), "different floor is outside");
        check(!HuntStageGraph.validate(HuntMapDef.fromJson("""
                {"stages":[{"id":"x","arrival":[0,0,0,4,2,4],"gates":[[5,0,0,5,3,4]],
                "entryGates":[[5,0,0,5,2,4]]}]}
                """)).valid(), "gate overlap accepted");
        check(!HuntStageGraph.validate(HuntMapDef.fromJson("""
                {"stages":[{"id":"x","waveBudget":12,"portals":[{"id":"a","requiresNest":"missing"}]}]}
                """)).valid(), "bad route dependencies accepted");
        check(!HuntStageGraph.validate(HuntMapDef.fromJson("""
                {"stages":[{"id":"x","confirm":true,"type":"HOLD_TIMER","durationSeconds":60}]}
                """)).valid(), "confirmation without rendezvous accepted");
        check(!HuntStageGraph.validate(HuntMapDef.fromJson("""
                {"id":"metro_zero","stages":[{"id":"x","arrival":[0,0,0,4,1,4],
                "gates":[[384,0,0,384,2,4]]}]}
                """)).valid(), "outside-map gate accepted");
        activities(sample);
        spawns(sample);
        retryEconomy();
        if (args.length > 0) realMaps(Path.of(args[0]));
        System.out.println("HuntRouteRegression PASSED");
    }

    private static void activities(HuntMapDef sample) {
        var route = new HuntRoute();
        var graph = new HuntStageGraph(sample);
        route.prepare(graph.current());
        check(!route.activate(List.of(), 2), "started while approaching");
        check(route.activate(List.of(A), 2), "first arrival should start normal combat");
        check(route.destroy("side") && !route.destroy("side"), "nest rewarded twice");
        route.finish();
        route.prepare(graph.advance(null));
        route.save();
        for (int i = 0; i < 3000; i++) check(!route.countdown(true), "timer before switch");
        List<UUID> both = List.of(A, B);
        check(!route.approve(A, List.of(A), 2), "early approval");
        check(!route.approve(TEAM.get(2), both, 2), "outsider approval");
        check(route.approve(A, both, 2) && !route.approve(A, both, 2), "duplicate approval");
        check(!route.activate(both, 2), "one player started the encounter");
        check(!route.activate(List.of(B), 2) && route.confirmed() == 0, "left-zone approval persisted");
        check(route.approve(B, both, 2) && route.approve(A, both, 2), "cannot reassemble");
        check(route.activate(both, 2) && route.seconds() == 60, "hold countdown not armed");
        check(!route.activate(both, 2), "double activation");
        for (int i = 0; i < 1500; i++) check(!route.countdown(false), "vacant room counts as defence");
        for (int i = 1; i < 1200; i++) check(!route.countdown(true), "short hold");
        check(route.countdown(true) && !route.countdown(true), "hold completion must fire exactly once");
        route.finish();
        route.prepare(graph.advance(null));
        check(!route.activate(List.of(A), 2), "solo escape start");
        check(route.activate(both, 2) && route.seconds() == 90, "escape timer");
        check(!route.escaped(1, 2) && route.escaped(2, 2) && !route.escaped(0, 0),
                "escape must include every non-eliminated member");
        for (int i = 1; i < 1800; i++) check(!route.countdown(true), "short escape");
        check(route.countdown(true), "escape timeout");
        route.destroy("later");
        route.rewind();
        graph.jumpTo("power");
        route.prepare(graph.current());
        check(route.cleared("tracks") && !route.cleared("power"), "retry gate state");
        check(route.destroyed("side") && !route.destroyed("later"), "retry nest state");
        check(!route.active() && route.seconds() == 0 && route.confirmed() == 0, "retry bypassed confirmation");
        check(route.approve(A, List.of(A), 1) && route.activate(List.of(A), 1), "remaining player after logout");
    }

    private static void spawns(HuntMapDef sample) {
        var waves = new HuntWaves();
        waves.load(9);
        waves.enqueue("runner", "side", 2);
        var front = sample.stages().getFirst().portals().getFirst();
        var rear = sample.stages().get(1).portals().getLast();
        var extra = waves.poll(true);
        check(extra.accepts(rear, true) && !extra.accepts(front, true), "rear spawn escaped its zone");
        var main = waves.poll(false);
        check(main.accepts(front, false) && !main.accepts(rear, false), "regular wave spawned in service branch");
        waves.defer(main);
        waves.stop("side");
        waves.defer(extra);
        waves.enqueue("walker", "side", 2);
        check(waves.regularCount() == 9 && waves.size() == 9, "cleared nest leak or failed spawn lost");
        waves.enqueue("runner", "", 9999);
        check(waves.size() <= 9 + 36, "unbounded summon backlog");
        waves.load(0);
        check(waves.size() == 0, "stage residue");
    }

    private static void retryEconomy() {
        var state = new HuntPlayerState(A, "p", 1200, HuntFrenzySpec.MEDIC);
        var checkpoint = new HuntCheckpoint();
        check(state.freePistolRounds(135, 0) == 135 && state.freePistolRounds(135, 275) == 25
                && state.freePistolRounds(135, 360) == 0, "automatic stock cap and no confiscation");
        state.logisticsLv = 3;
        check(state.freePistolRounds(135, 450) == 30, "logistics capacity");
        state.logisticsLv = 0;
        check(state.emergencyDue(0), "first emergency magazine");
        state.emergencyReceived(20);
        check(!state.emergencyDue(419) && state.emergencyDue(420), "emergency interval");
        state.tradeGun = "tacz:hk_mp5a5";
        state.tradeCredit = 630;
        state.sidearmGun = "tacz:deagle";
        state.sidearmCredit = 455;
        state.attackLv = 1;
        checkpoint.save("depot", Map.of(A, state));
        for (int i = 0; i < 3; i++) {
            state.coins += 600;
            state.attackLv++;
            state.tradeCredit = 2100;
            state.sidearmGun = "tacz:b93r";
            state.sidearmCredit = 490;
            state.heavyGun = "tacz:rpg7";
            state.heavyTicks = 1200;
            state.restore(checkpoint.snapshotOf(A));
            check(state.coins == 1200 && state.attackLv == 1 && state.tradeCredit == 630
                    && "tacz:deagle".equals(state.sidearmGun) && state.sidearmCredit == 455
                    && state.heavyTicks == 0 && state.heavyGun.isEmpty(), "retry created money or gear");
        }
        checkpoint.beginWipeVote(HuntDifficulty.HARD);
        checkpoint.vote(B, false);
        checkpoint.remove(B);
        check(checkpoint.tickVote(HuntDifficulty.HARD, 1) == HuntCheckpoint.VoteOutcome.PENDING,
                "departed player cast the deciding vote");
    }

    private static void interruptedApproach(HuntMapDef.StageDef stage) {
        var route = new HuntRoute();
        var standing = new HuntPlayerState(A, "a", 0, HuntFrenzySpec.FIREPOWER);
        var mate = new HuntPlayerState(B, "b", 0, HuntFrenzySpec.MEDIC);
        var roster = List.of(standing, mate);
        mate.downed = true;
        mate.downRemainingTicks = 80;
        route.prepare(stage);
        check(HuntRoute.required(roster) == 2 && !mate.standing(), "downed member counts until bleed-out");
        check(!route.approve(A, List.of(A), HuntRoute.required(roster)), "downed teammate was skipped");
        mate.revive();
        check(mate.standing() && mate.downRemainingTicks == 0, "rescue state not reset");
        check(!route.approve(A, List.of(A), HuntRoute.required(roster)), "rescued but not present");
        check(route.approve(A, List.of(A, B), 2) && route.approve(B, List.of(A, B), 2)
                && route.activate(List.of(A, B), 2), "recovered teammate blocked " + stage.id());
        route.prepare(stage);
        mate.eliminated = true;
        check(HuntRoute.required(roster) == 1 && !mate.standing(), "spectator counted as live");
        if (stage.isCheckpoint()) {
            mate.revive();
            check(!route.approve(A, List.of(A), HuntRoute.required(roster)), "checkpoint revive omitted consent");
        } else {
            check(route.approve(A, List.of(A), HuntRoute.required(roster))
                    && route.activate(List.of(A), HuntRoute.required(roster)), "spectator blocked switch");
        }
    }

    private static void realMaps(Path dir) throws Exception {
        var whitebox = HuntMapDef.fromJson(Files.readString(dir.resolve("maps/whitebox_test.json")));
        check(whitebox.stages().stream().allMatch(s -> s.arrival() == null && !s.confirm()
                && s.gates().isEmpty() && s.entryGates().isEmpty()), "whitebox compatibility");
        var map = HuntMapDef.fromJson(Files.readString(dir.resolve("maps/metro_zero.json")));
        var validation = HuntStageGraph.validate(map);
        check(validation.valid(), "metro graph " + validation.errors());
        check(map.stages().size() >= 15, "missing encounters");
        var lever = new HuntMapDef.Vec3i(356, -3, 8);
        check(map.interactionAt(lever, "minecraft:lever", "substation").action()
                == HuntMapDef.InteractionAction.READY, "substation lever");
        check(map.interactionAt(lever, "minecraft:lever", "locks") == null
                && map.interactionAt(lever, "minecraft:stone", "substation") == null, "wrong stage or material");
        check(map.interactionAt(new HuntMapDef.Vec3i(319, -11, 163), "minecraft:sea_lantern", "reactor")
                .trapId().equals("reactor_crate"), "case light triggers heavy crate, not shop");
        check(map.interactionAt(new HuntMapDef.Vec3i(0, 2, -8), "minecraft:sea_lantern", "street")
                .action() == HuntMapDef.InteractionAction.SHOP, "marked shop wall");
        check(map.interactionAt(new HuntMapDef.Vec3i(0, -1, 2), "minecraft:sea_lantern", "street") == null,
                "decorative light must not open shop");
        var custom = HuntMapDef.fromJson("""
                {"id":"other","interactions":[{"action":"SHOP","area":[3,4,5,3,4,5],"blocks":["test:vendor"]}]}
                """);
        check(custom.interactionAt(new HuntMapDef.Vec3i(3,4,5), "test:vendor", "a") != null,
                "custom map and block ID");
        check(!HuntStageGraph.validate(HuntMapDef.fromJson(Files.readString(dir.resolve("maps/metro_zero.json"))
                .replace("\"trapId\": \"reactor_crate\"", "\"trapId\": \"missing\""))).valid(),
                "invalid interaction reference");
        var shop = HuntConfig.ShopConfig.fromJson(Files.readString(dir.resolve("shop.json")));
        check(shop.starters().stream().anyMatch(i -> i.isGun() && i.ammoAmount() >= 180), "insufficient starter rounds");
        check(map.stages().get(0).supplyRounds() + map.stages().get(1).supplyRounds() >= 220, "act I supplies");
        var enemies = HuntConfig.EnemyDef.fromJson(Files.readString(dir.resolve("enemies.json")));
        Set<Integer> acts = new HashSet<>();
        Set<String> linkedNests = new HashSet<>();
        int bosses = 0, holds = 0, escapes = 0;
        boolean linked = false;
        for (var stage : map.stages()) {
            acts.add(stage.act());
            check(stage.arrival() != null, "instant remote activation " + stage.id());
            if (stage.confirm()) {
                check(stage.assembly(), "confirmation before assembly " + stage.id());
                interruptedApproach(stage);
            }
            for (var portal : stage.portals()) {
                check(enemies.keySet().containsAll(portal.enemyPool()), "unknown archetype at " + portal.id());
                if (!portal.requiresNest().isEmpty()) {
                    if (stage.type() == HuntMapDef.StageType.HOLD_TIMER) linked |= linkedNests.contains(portal.requiresNest());
                    else linkedNests.add(portal.requiresNest());
                }
            }
            switch (stage.type()) {
                case BOSS_ARENA -> {
                    bosses++;
                    check(stage.isCheckpoint() && stage.confirm() && stage.arena() != null
                            && !stage.entryGates().isEmpty() && !stage.openEntryOnActivation(),
                            "unprotected boss approach " + stage.id());
                    check(!stage.arena().intersects(stage.arrival())
                            && stage.arrival().contains(stage.regroupPoint())
                            && stage.arena().contains(stage.teleportOffset()), "boss transfer " + stage.id());
                }
                case HOLD_TIMER -> {
                    if (stage.durationSeconds() == 60 && stage.confirm()) holds++;
                }
                case ESCAPE_RUN -> {
                    escapes++;
                    check(stage.durationSeconds() == 90 && stage.assembly() && stage.openEntryOnActivation(),
                            "escape window");
                }
                default -> {}
            }
        }
        check(acts.equals(Set.of(1, 2, 3, 4, 5)), "missing act");
        check(bosses == 2 && holds > 0 && escapes == 1 && linked, "encounter coverage");
        long ammoStations = map.traps().stream().filter(t -> t.type() == HuntMapDef.TrapType.AMMO_STATION).count();
        check(ammoStations == 4, "metro_zero must have 4 AMMO_STATION nodes");
        for (String expectedStage : List.of("substation", "pump", "locks", "reactor")) {
            check(map.stages().stream().filter(s -> expectedStage.equals(s.id())).findFirst()
                    .map(s -> s.trapIds().stream().anyMatch(tid -> map.trap(tid).type() == HuntMapDef.TrapType.AMMO_STATION))
                    .orElse(false), "stage missing ammo station: " + expectedStage);
        }
        for (int count = 1; count <= 4; count++) {
            var graph = new HuntStageGraph(map);
            var route = new HuntRoute();
            var members = TEAM.subList(0, count);
            while (!graph.isFinished()) {
                var stage = graph.current();
                route.prepare(stage);
                check(!route.activate(List.of(), count), "started remotely " + stage.id());
                if (stage.confirm()) {
                    check(!route.activate(members, count), "implicit consent " + stage.id());
                    for (var member : members) check(route.approve(member, members, count), "confirm " + stage.id());
                }
                check(route.activate(members, count), "cannot start " + stage.id());
                route.finish();
                graph.advance(null);
            }
        }
    }
}
