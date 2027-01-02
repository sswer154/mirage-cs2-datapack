package com.sandrone.cs2ai;

import java.util.List;
import java.util.Map;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.phys.Vec3;

/** Deterministic checks against real block states and paths, without a running server. */
public final class BotNavigationRegression {
    private static int checks;

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
        checks++;
    }

    private static void trajectory(String name, IntFunction<Vec3> feet, int ticks, String expected) {
        var progress = new BotProgress();
        var goal = new Vec3(80, 0, 0);
        for (int tick = 0; tick <= ticks; tick++) {
            String failure = progress.advance(goal, feet.apply(tick), tick);
            if (tick < ticks || expected == null) check(failure == null, name + " stopped at " + tick);
            else check(expected.equals(failure), name + " failed to stop at " + tick);
        }
    }

    private static void doorNavigation() {
        var feet = new Vec3(.5, 64, .5);
        var one = new BlockPos(1, 64, 0);
        var two = one.east();
        var path = new Path(List.of(new Node(1, 64, 0), new Node(2, 64, 0)), two, true);
        var contact = feet.add(10, 0, 0);
        Predicate<BlockPos> clear = p -> false;
        for (var block : List.of(Blocks.OAK_DOOR, Blocks.SPRUCE_DOOR, Blocks.BIRCH_DOOR, Blocks.JUNGLE_DOOR,
                Blocks.ACACIA_DOOR, Blocks.CHERRY_DOOR, Blocks.DARK_OAK_DOOR, Blocks.MANGROVE_DOOR,
                Blocks.BAMBOO_DOOR, Blocks.CRIMSON_DOOR, Blocks.WARPED_DOOR, Blocks.COPPER_DOOR,
                Blocks.EXPOSED_COPPER_DOOR, Blocks.WEATHERED_COPPER_DOOR, Blocks.OXIDIZED_COPPER_DOOR,
                Blocks.WAXED_COPPER_DOOR, Blocks.WAXED_EXPOSED_COPPER_DOOR,
                Blocks.WAXED_WEATHERED_COPPER_DOOR, Blocks.WAXED_OXIDIZED_COPPER_DOOR)) {
            var closed = block.defaultBlockState();
            var open = closed.setValue(DoorBlock.OPEN, true);
            check(BotNavigation.doorType(closed, false, true) == PathType.WALKABLE_DOOR, "route " + block);
            check(BotNavigation.doorType(open, false, true) == PathType.DOOR_OPEN, "open route " + block);
            check(BotNavigation.doorType(closed, false, false) == PathType.BLOCKED, "preview " + block);
            check(BotNavigation.doorType(closed, true, true) == PathType.BLOCKED, "locked gate " + block);
            var world = RaidDoorRegression.grid(Map.of(two, closed));
            check(two.equals(BotOpenDoorGoal.findDoor(world, clear, feet, path, Vec3.ZERO, null)), "path " + block);
            check(two.equals(BotOpenDoorGoal.findDoor(world, clear, feet, null, Vec3.ZERO, contact)), "contact " + block);
            var opened = RaidDoorRegression.grid(Map.of(two, open));
            check(BotOpenDoorGoal.findDoor(opened, clear, feet, path, Vec3.ZERO, contact) == null,
                    "never toggle an already open door " + block);
        }
        var copper = Blocks.WAXED_OXIDIZED_COPPER_DOOR.defaultBlockState();
        var iron = Blocks.IRON_DOOR.defaultBlockState();
        for (var state : List.of(iron, iron.setValue(DoorBlock.OPEN, true))) {
            check(BotNavigation.doorType(state, false, true) == PathType.BLOCKED, "iron never passable");
            var world = RaidDoorRegression.grid(Map.of(one, state, two, copper));
            check(BotOpenDoorGoal.findDoor(world, clear, feet, path, Vec3.ZERO, contact) == null, "iron on path");
            check(BotOpenDoorGoal.findDoor(world, clear, feet, null, Vec3.ZERO, contact) == null, "iron on approach");
        }
        check(BotNavigation.doorType(Blocks.CHAIN.defaultBlockState(), true, true) == PathType.BLOCKED,
                "non-door mechanism");
        check(BotNavigation.doorType(Blocks.AIR.defaultBlockState(), false, true) == null, "ordinary terrain");
        var world = RaidDoorRegression.grid(Map.of(two, copper));
        check(BotOpenDoorGoal.findDoor(world, one::equals, feet, null, Vec3.ZERO, contact) == null, "through gate");
        check(BotOpenDoorGoal.findDoor(world, two::equals, feet, path, Vec3.ZERO, null) == null, "gate leaf");
        check(BotOpenDoorGoal.findDoor(world, two.above()::equals, feet, path, Vec3.ZERO, null) == null, "upper gate");
        check(BotOpenDoorGoal.findDoor(world, clear, feet, null, Vec3.ZERO, null) == null, "idle");
        check(BotOpenDoorGoal.findDoor(world, clear, feet, null, Vec3.ZERO, feet.add(-8, 0, 0)) == null, "behind");
        check(BotOpenDoorGoal.findDoor(world, clear, feet.add(-1, 0, 0), null, Vec3.ZERO, contact) == null, "range");
        var blocked = RaidDoorRegression.grid(Map.of(one, Blocks.STONE.defaultBlockState(), two, copper));
        check(BotOpenDoorGoal.findDoor(blocked, clear, feet, path, Vec3.ZERO, null) == null, "path behind wall");
        check(BotOpenDoorGoal.findDoor(blocked, clear, feet, null, Vec3.ZERO, contact) == null, "contact behind wall");
        var firstOpen = RaidDoorRegression.grid(Map.of(one, copper.setValue(DoorBlock.OPEN, true), two, copper));
        check(BotOpenDoorGoal.findDoor(firstOpen, clear, feet, null, Vec3.ZERO, contact) == null, "second doorway");
        var flank = new BlockPos(0, 64, -1);
        var side = RaidDoorRegression.grid(Map.of(flank, copper, two, copper));
        check(flank.equals(BotOpenDoorGoal.findDoor(side, clear, feet, null, new Vec3(0, 0, -.18), contact)),
                "tactical flank without navigation path");
        var upper = RaidDoorRegression.grid(Map.of(one, copper,
                one.above(), copper.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER)));
        check(one.equals(BotOpenDoorGoal.findDoor(upper, clear, feet.add(0, .75, 0), null, Vec3.ZERO, contact)),
                "step-down approach resolves upper half");
        path.setNextNodeIndex(1);
        check(BotOpenDoorGoal.findDoor(upper, clear, feet, path, Vec3.ZERO, null) == null, "past path node");
        var inDoorway = RaidDoorRegression.grid(Map.of(BlockPos.containing(feet), copper));
        check(BlockPos.containing(feet).equals(BotOpenDoorGoal.findDoor(inDoorway, clear, feet, null, Vec3.ZERO, null)),
                "standing inside closed door opens immediately");
        var farPath = new Path(List.of(new Node(1, 64, 0), new Node(1, 64, 1), new Node(2, 64, 0)), two, true);
        var farWorld = RaidDoorRegression.grid(Map.of(two, copper));
        check(two.equals(BotOpenDoorGoal.findDoor(farPathWorld(farWorld), clear, feet, farPath, Vec3.ZERO, null)),
                "next+2 path node within extended reach opens door");
        check(BotOpenDoorGoal.findDoor(blocked, clear, feet, farPath, Vec3.ZERO, null) == null,
                "extended path check still stops at solid wall");
    }

    private static net.minecraft.world.level.BlockGetter farPathWorld(net.minecraft.world.level.BlockGetter world) {
        return world;
    }

    private static void elevation() {
        var feet = new Vec3(.5, 64, .5);
        for (double dy : new double[]{-2, -1, 1, 2}) {
            check(!BotNavigation.arrived(feet, feet.add(.8, dy, 0), 1.35),
                    "wrong level near a ledge " + dy);
            for (boolean last : List.of(false, true)) {
                check(!BotNavigation.canAdvance(.1, Math.abs(dy), .1, last, true),
                        "do not skip an untraversed rise/drop " + dy);
            }
        }
        check(BotNavigation.arrived(feet, feet.add(.8, .5, 0), 1.35)
                && !BotNavigation.arrived(feet, feet.add(1.2, 0, 0), 1.35), "slab and range");
        check(BotNavigation.canAdvance(.14, .5, .14, false, false)
                && !BotNavigation.canAdvance(.6, .5, .14, false, false)
                && BotNavigation.canAdvance(.6, .5, .14, false, true)
                && !BotNavigation.canAdvance(.6, 0, 0, true, true), "corner sweep and endpoint radius");
        var base = BlockPos.containing(feet);
        var slab = RaidDoorRegression.grid(Map.of(base, Blocks.OAK_SLAB.defaultBlockState()));
        var stair = RaidDoorRegression.grid(Map.of(base, Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(net.minecraft.world.level.block.StairBlock.FACING, net.minecraft.core.Direction.NORTH)));
        check(BotNavigation.hasFooting(slab, feet.add(0, .5, 0))
                && !BotNavigation.hasFooting(slab, feet.add(0, 1, 0)), "lower slab has no floating upper surface");
        check(BotNavigation.hasFooting(stair, feet.add(0, .5, .35))
                && BotNavigation.hasFooting(stair, feet.add(0, 1, -.35))
                && !BotNavigation.hasFooting(stair, feet.add(0, 1, .35)), "stair tread footprint");
        check(!BotNavigation.hasFooting(RaidDoorRegression.grid(Map.of()), feet), "no support in open air");
        var bottom = Blocks.SPRUCE_SLAB.defaultBlockState();
        var top = bottom.setValue(net.minecraft.world.level.block.SlabBlock.TYPE,
                net.minecraft.world.level.block.state.properties.SlabType.TOP);
        var half = RaidDoorRegression.grid(Map.of(base, bottom, base.east(), top));
        var lowerFeet = feet.add(0, .5, 0);
        var upperFeet = feet.add(1, 1, 0);
        check(BotNavigation.hasFooting(half, lowerFeet) && BotNavigation.hasFooting(half, upperFeet)
                && !BotNavigation.hasFooting(half, feet.add(0, 1, 0)), "suspended lower and upper slab spawns");
        check(lowerFeet.equals(BotNavigation.nearbySpawn(half, upperFeet, null,
                p -> !p.equals(upperFeet) && BotNavigation.hasFooting(half, p))), "occupied top to lower slab");
        check(upperFeet.equals(BotNavigation.nearbySpawn(half, lowerFeet, null,
                p -> !p.equals(lowerFeet) && BotNavigation.hasFooting(half, p))), "occupied lower to upper slab");
        var zone = new net.minecraft.world.phys.AABB(0, 65, 0, 3, 67, 1);
        check(BotNavigation.nearbySpawn(half, upperFeet, zone, lowerFeet::equals) == null,
                "fallback checks bounds at actual slab height");
        var deck = RaidDoorRegression.grid(Map.of(base, bottom, base.east(), bottom, base.east(2), top));
        check(feet.add(2, 1, 0).equals(BotNavigation.nearbySpawn(deck, upperFeet, zone,
                p -> BotNavigation.hasFooting(deck, p))), "skip nearer out-of-zone slab before choosing fallback");
        check(BotNavigation.nearbySpawn(deck, lowerFeet, null, p -> false) == null,
                "no free substitute remains when every surface is occupied");
        check(BotNavigation.nearbySpawn(RaidDoorRegression.grid(Map.of()), lowerFeet, null,
                p -> p.y == lowerFeet.y) == null, "no invented half-step in air");
        check(BotNavigation.landing(half, base.above()).equals(feet.add(0, .5, 0))
                && BotNavigation.landing(half, base.east().above()).equals(feet.add(1, 1, 0)), "real node heights");
        var path = new Path(List.of(new Node(0, 65, 0)), base.above(), true);
        check(!BotNavigation.roamSafePath(half, p -> p.y < 65, feet.add(1, 1, 0), path, true),
                "lower slab inside excluded level");
        check(BotNavigation.stepSurface(half, feet).equals(feet.add(0, .5, 0))
                && BotNavigation.stepSurface(half, feet.add(1, .5, 0)).equals(feet.add(1, 1, 0)),
                "bottom to top slab");
        check(BotNavigation.stepSurface(half, feet.add(.19, 1, 0)).y == 64.5
                && BotNavigation.stepSurface(half, feet.add(.21, .5, 0)).y == 65,
                "leading and trailing foot at lip");
        check(BotNavigation.stepSurface(stair, feet.add(0, 1, .34)).y == 64.5
                && BotNavigation.stepSurface(stair, feet.add(0, .5, .2)).y == 65, "stair treads");
        check(BotNavigation.stepSurface(half, feet.add(-.51, .5, 0)) == null
                && BotNavigation.stepSurface(half, feet.add(1, 0, 0)) == null
                && BotNavigation.stepSurface(half, feet.add(0, 1.1, 0)) == null,
                "no bridge, high ledge or drop");
        var corner = RaidDoorRegression.grid(Map.of(base, bottom, base.east().south(), top));
        check(BotNavigation.stepSurface(corner, feet.add(.25, .5, .25)).y == 65,
                "diagonal edge of footprint");
        var grate = RaidDoorRegression.grid(Map.of(base.below(), Blocks.WAXED_WEATHERED_COPPER_GRATE.defaultBlockState()));
        check(BotNavigation.hasFooting(grate, feet), "copper grate supports footing in engine room");
        for (double dy : new double[]{0, .5, -.5, 1, -1, -1.5, -2}) {
            var landing = feet.add(0, dy, 0);
            check(landing.equals(BotNavigation.detourLanding(feet, landing::equals)), "side detour " + dy);
        }
        check(BotNavigation.detourLanding(feet, p -> Math.abs(p.y - feet.y) > 2) == null,
                "no unsafe step or deep fall");
    }

    private static void proximity() {
        var feet = new Vec3(-5.5, 76, -56.5);
        for (var role : BotRole.values()) {
            boolean special = role == BotRole.WEDGE || role == BotRole.BLACK_DIV_ELITE;
            for (double dy : new double[]{-2, 0, 2}) {
                for (int sign : new int[]{-1, 1}) {
                    check(RaidCombat.sensesThroughCover(role, feet, feet.add(4 * sign, dy, 0)) == special,
                            role + " lateral boundary");
                    check(RaidCombat.sensesThroughCover(role, feet, feet.add(0, dy, 4 * sign)) == special,
                            role + " front and rear boundary");
                    check(RaidCombat.sensesThroughCover(role, feet, feet.add(2 * sign, dy, -3)) == special,
                            role + " diagonal");
                }
            }
            check(!RaidCombat.sensesThroughCover(role, feet, feet.add(4, 0, .001)), "circular radius");
            check(!RaidCombat.sensesThroughCover(role, feet, feet.add(0, 2.001, 0)), "upper floor");
            check(!RaidCombat.sensesThroughCover(role, feet, feet.add(0, -2.001, 0)), "lower floor");
        }
    }

    private static void roamPathSafety() {
        var excludedArea = net.minecraft.world.phys.AABB.encapsulatingFullBlocks(
                new BlockPos(10, 80, 36), new BlockPos(12, 83, 71));
        Predicate<Vec3> excluded = excludedArea::contains;
        var outsideStart = new Vec3(5.5, 80.0, 54.5);
        var insideStart = new Vec3(11.5, 80.0, 44.5);
        var outsidePath = new Path(List.of(new Node(5, 80, 54), new Node(5, 80, 64), new Node(10, 80, 76)),
                new BlockPos(10, 80, 76), true);
        check(BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, outsideStart, outsidePath, true), "outside path allowed");
        var shortcutPath = new Path(List.of(new Node(8, 80, 54), new Node(11, 80, 55), new Node(10, 80, 76)),
                new BlockPos(10, 80, 76), true);
        check(!BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, outsideStart, shortcutPath, true), "corridor shortcut rejected");
        check(!BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, outsideStart, shortcutPath, false), "partial shortcut rejected");
        var exitPath = new Path(List.of(new Node(11, 80, 50), new Node(8, 80, 54), new Node(5, 80, 54)),
                new BlockPos(5, 80, 54), true);
        check(BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, insideStart, exitPath, true), "retreat out of corridor allowed");
        var reentryPath = new Path(List.of(new Node(11, 80, 48), new Node(8, 80, 54), new Node(11, 80, 58)),
                new BlockPos(11, 80, 58), true);
        check(!BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, insideStart, reentryPath, true), "exit then re-entry rejected");
        var stayInsidePath = new Path(List.of(new Node(11, 80, 46), new Node(11, 80, 50)),
                new BlockPos(11, 80, 50), true);
        check(!BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, insideStart, stayInsidePath, true), "ending inside rejected when exit required");
        check(BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, insideStart, stayInsidePath, false), "partial retreat segment inside allowed");
        check(!BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, outsideStart, null, false), "null path rejected");
        check(!BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), excluded, outsideStart, new Path(List.of(), BlockPos.ZERO, false), false),
                "empty path rejected");
    }

    private static void smokeSafety() {
        var outside = new Vec3(.5, 64, .5);
        var inside = new Vec3(2.5, 64, .5);
        var destination = new BlockPos(5, 64, 0);
        Predicate<Vec3> bank = p -> p.x >= 2 && p.x < 4 && p.z >= 0 && p.z < 1;
        check(BotNavigation.smokeWalkLimit(bank, outside, destination.getBottomCenter(), 28) == 48,
                "allow a longer route around a nearby smoke seal");
        check(BotNavigation.smokeWalkLimit(bank, outside, outside.add(0, 0, 6), 28) == 28,
                "unrelated bank does not increase search range");
        check(BotNavigation.smokeWalkLimit(bank, outside, outside.add(29, 0, 0), 28) == 28,
                "do not acquire more distant goals");
        check(BotNavigation.smokeWalkLimit(bank, outside, inside, 28) == 28,
                "no extra range for a goal covered by smoke");
        var route = new Path(List.of(new Node(1, 64, 0), new Node(1, 64, 1),
                new Node(4, 64, 1), new Node(5, 64, 0)), destination, true);
        check(BotNavigation.smokeSafePath(bank, outside, route, Vec3::atBottomCenterOf), "route around bank");
        var sealed = new Path(List.of(new Node(1, 64, 0), new Node(4, 64, 0)), destination, false);
        check(!BotNavigation.smokeSafePath(bank, outside, sealed, Vec3::atBottomCenterOf), "sealed lane, even partial");
        var watch = new Path(List.of(new Node(1, 64, 0)), destination, false);
        check(BotNavigation.smokeSafePath(bank, outside, watch, Vec3::atBottomCenterOf), "hold outside");
        check(BotNavigation.smokeSafePath(p -> false, outside, sealed, Vec3::atBottomCenterOf), "dissipation");
        check(!BotNavigation.smokeSafePath(p -> p.z >= 1, outside, route, Vec3::atBottomCenterOf),
                "bank appears on a cached detour");
        route.setNextNodeIndex(3);
        check(BotNavigation.smokeSafePath(bank, new Vec3(4.5, 64, .5), route, Vec3::atBottomCenterOf),
                "ignore already traversed nodes");
        check(!BotNavigation.smokeSafePath(bank, inside, new Path(List.of(new Node(3, 64, 0)),
                destination, true), Vec3::atBottomCenterOf), "no endpoint in smoke");
        var exit = new Path(List.of(new Node(3, 64, 0), new Node(4, 64, 0)), destination, true);
        check(BotNavigation.smokeSafePath(bank, inside, exit, Vec3::atBottomCenterOf), "walk out from inside");
        check(!BotNavigation.smokeSafePath(p -> bank.test(p) && (p.x < 3 || p.x >= 3.5),
                inside, exit, Vec3::atBottomCenterOf), "no re-entry through a second bank");
        check(!BotNavigation.smokeStep(p -> p.x < 0 && p.z >= .5,
                new Vec3(-.501, 64, 0), new Vec3(.499, 64, 1)), "thin diagonal cut in negative coordinates");
        check(!BotNavigation.smokeStep(p -> p.x < 0 && p.z >= .5,
                new Vec3(.499, 64, 1), new Vec3(-.501, 64, 0)), "reverse diagonal");
        check(!BotNavigation.smokeStep(p -> p.y >= 63.375 && p.y < 63.875,
                new Vec3(0, 64, 0), new Vec3(0, 63, 0)), "descending into a low bank");
        check(BotNavigation.smokeStep(bank, inside, outside), "established exit step");
        check(!BotNavigation.smokeStep(bank, outside, inside), "no reverse entry");
        check(!BotNavigation.smokeSafePath(bank, outside, null, Vec3::atBottomCenterOf), "null exit");

        var grenade = new com.sandrone.cs2grenade.GrenadeManager.BotThreat(new java.util.UUID(0, 1),
                new Vec3(6, 64, 0), 5, false, new Vec3(7, 64, 0), 8, true);
        var towards = new Vec3(4.5, 64, .5);
        check(!FoxSmokeEscape.saferExit(inside, towards, grenade, p -> false), "avoid an exposed HE exit");
        check(FoxSmokeEscape.saferExit(inside, towards, grenade, p -> true), "allow a shielded escape");
        check(FoxSmokeEscape.saferExit(inside, outside, grenade, p -> false), "escape away from HE");
        check(FoxSmokeEscape.saferExit(inside, towards, null, p -> false), "nearest exit without a warning");

        var costs = new DangerZone();
        costs.burning(outside, 7);
        check(costs.cost(outside, outside, 7, true) == 18, "a smoke-safe path still pays for fire");
        check(costs.cost(outside, outside, 17, true) == 0, "expired fire cannot trigger another detour");
        var crossing = new com.sandrone.cs2grenade.GrenadeManager.BotThreat(new java.util.UUID(0, 2),
                new Vec3(2.5, 64, .5), 6, false, new Vec3(2.5, 64, .5), 8, true);
        var origin = new Node(0, 64, 0);
        var left = new Node(-1, 64, 0);
        var right = new Node(1, 64, 0);
        var shield = new Node(-6, 64, 0);
        var beyond = new Node(5, 64, 0);
        Predicate<Node> safe = n -> FoxSmokeEscape.saferExit(outside,
                n.asBlockPos().getBottomCenter(), crossing, p -> false);
        check(safe.test(beyond) && !safe.test(right), "safe endpoint alone misses the grenade on the way");
        var away = FoxSmokeEscape.nearest(origin, (edges, node) -> {
            if (node == origin) { edges[0] = right; edges[1] = left; return 2; }
            if (node == left || node == right) { edges[0] = node == left ? shield : beyond; return 1; }
            return 0;
        }, safe, n -> n == shield || n == beyond);
        check(away != null && away.getEndNode() == shield, "take the longer safe exit around a live HE");

        var start = new Node(2, 64, 0);
        var fire = new Node(2, 64, -1);
        var turn = new Node(3, 64, 0);
        var near = new Node(4, 64, 0);
        var far = new Node(3, 65, 1);
        var escape = FoxSmokeEscape.nearest(start, (edges, node) -> {
            if (node == start) { edges[0] = fire; edges[1] = turn; return 2; }
            if (node == turn) { edges[0] = far; edges[1] = near; return 2; }
            return 0;
        }, node -> node != fire, node -> !bank.test(Vec3.atBottomCenterOf(node.asBlockPos())));
        check(escape != null && escape.canReach() && escape.getNodeCount() == 3 && escape.getEndNode() == near
                && BotNavigation.smokeSafePath(bank, inside, escape, Vec3::atBottomCenterOf),
                "nearest safe ground exit wins over closer fire and a longer stair");
        check(FoxSmokeEscape.nearest(new Node(2, 64, 0), (edges, node) -> 0, n -> true, n -> false) == null,
                "sealed room holds instead of crossing a wall");
    }

    public static void main(String[] args) {
        RaidDoorRegression.bootstrap();
        proximity();
        doorNavigation();
        elevation();
        roamPathSafety();
        smokeSafety();
        check(RaidTactics.runLeg(36, false, false) && !RaidTactics.runLeg(25, false, false), "long route sprint");
        check(RaidTactics.runLeg(25, true, false) && !RaidTactics.runLeg(9, true, false), "brake before arrival");
        check(!RaidTactics.runLeg(400, true, true), "break sprint on contact, reload or silent flank");
        for (var offset : List.of(BlockPos.ZERO, new BlockPos(1028, -19, -2912))) {
            var room = new RaidShipDoors(offset, List.of(), List.of()).bendToolRoom();
            var outside = offset.offset(1, 68, -113);
            var inside = offset.offset(2, 68, -108);
            var door = offset.offset(2, 68, -111);
            var path = new Path(List.of(new Node(door.getX(), door.getY(), door.getZ()),
                    new Node(outside.getX(), outside.getY(), outside.getZ())), outside, true);
            check(!BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), room::contains, Vec3.atBottomCenterOf(outside), path, true),
                    "no shortcut via the open tool room");
            check(BotNavigation.roamSafePath(RaidDoorRegression.grid(Map.of()), room::contains, Vec3.atBottomCenterOf(inside), path, true),
                    "allow outward path for a displaced guard");
        }
        trajectory("straight", t -> new Vec3(t * .2, 0, 0), 160, null);
        trajectory("long wall", t -> new Vec3(0, 0, t * .2), 160, null);
        trajectory("backtrack", t -> new Vec3(-t * .16, 0, 0), 160, null);
        trajectory("stationary", t -> Vec3.ZERO, 75, "stationary");
        trajectory("oscillation", t -> new Vec3(0, 0, Math.min(t % 40, 40 - t % 40) * .2), 140, "no_approach");
        trajectory("endless detour", t -> new Vec3(0, 0, .2 * t), 420, "no_approach");

        var retry = new InquiryRetry();
        for (int i = 0; i < 12; i++) check(!retry.failed(Vec3.ZERO, true), "budget exhausted");
        for (int i = 1; i <= 3; i++) check(retry.failed(Vec3.ZERO, false) == (i == 3), "failure limit");
        check(!retry.failed(new Vec3(5, 0, 0), false), "new clue");
        var forward = new Vec3(1, 0, 0);
        check(BotCoordination.exitCrowding(forward, forward.scale(6)) > 0, "occupied exit");
        check(BotCoordination.exitCrowding(forward, new Vec3(0, 0, 6)) == 0, "side exit");
        System.out.println("BotNavigationRegression: " + checks + " checks passed");
    }
}
