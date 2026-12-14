package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.Deathmatch.Spawn;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.PathType;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.Vec3;

/** One watch per live challenge mob. Count active server ticks, not wall time or the mob's AI ticks. */
final class ChallengeRecovery {
    enum Action { NONE, REPATH, RETARGET, HINT, RELOCATE, CHECK, DISCARD, ABORT }

    private Vec3 anchor;
    private int stalled;
    private int failedSearches;
    private int previousMobTick = -1;
    private UUID preferred;
    private int preferUntil;
    private final List<BlockPos> recentProbes = new ArrayList<>();
    private static final int MAX_PROBES = 4;
    private static final int MAX_RANGE = 160;

    Action advance(Vec3 position, boolean paused, boolean engaged) {
        if (engaged || anchor == null || anchor.distanceToSqr(position) >= 4) {
            anchor = position;
            stalled = failedSearches = 0;
            recentProbes.clear();
        }
        if (paused || engaged) return Action.NONE;
        return switch (++stalled) {
            case 200 -> Action.REPATH;
            case 400 -> Action.RETARGET;
            case 600 -> Action.HINT;
            case 900, 1500 -> Action.RELOCATE;
            case 1000, 1100, 1200 -> Action.CHECK;
            case 1800 -> Action.ABORT;
            default -> Action.NONE;
        };
    }

    Action confirm(boolean protectedMob, boolean stable, boolean reachable) {
        // A single failed search (e.g. as a player jumps) is insufficient evidence.
        if (reachable) failedSearches = 0;
        else if (stable) failedSearches++;
        if (stalled < 1200) return Action.NONE;
        if (!protectedMob && stable && !reachable && failedSearches >= 2) return Action.DISCARD;
        return reachable ? Action.NONE : Action.RELOCATE;
    }

    void movedTo(Vec3 position) {
        // A forced teleport isn't evidence that the AI started making progress.
        anchor = position;
        preferred = null;
        failedSearches = 0;
        recentProbes.clear();
    }

    ServerPlayer target(Zombie mob, List<ServerPlayer> alive, int now) {
        ServerPlayer nearest = null;
        for (var player : alive) {
            if (player.level() != mob.level()) continue;
            if (now < preferUntil && player.getUUID().equals(preferred)) return player;
            if (nearest == null || mob.distanceToSqr(player) < mob.distanceToSqr(nearest)) nearest = player;
        }
        return nearest;
    }

    Action tick(Zombie mob, List<ServerPlayer> alive, List<Spawn> points, int now,
                boolean paused, boolean protectedMob, boolean campaign) {
        // Sample line of sight once per second, staggered across entities. Normal AI needs no path probes.
        boolean engaged = mob.hurtTime > 0 && mob.tickCount != previousMobTick
                || !paused && (now + mob.getId()) % 20 == 0
                && alive.stream().anyMatch(p -> p.level() == mob.level() && mob.isWithinMeleeAttackRange(p)
                && mob.hasLineOfSight(p));
        previousMobTick = mob.tickCount;
        var action = advance(mob.position(), paused, engaged);
        if (action == Action.REPATH) {
            var player = target(mob, alive, now);
            if (player != null) {
                var nav = mob.getNavigation();
                nav.stop();
                var path = nav.createPath(player.blockPosition(), 0);
                if (path != null) nav.moveTo(path, 1);
            }
        } else if (action == Action.RETARGET || action == Action.CHECK) {
            boolean reachable = retarget(mob, alive, now);
            if (action == Action.CHECK) {
                boolean stable = grounded(mob) && hasLocalPlayer(mob, alive)
                        && alive.stream().allMatch(p -> p.level() != mob.level() || grounded(p));
                action = confirm(protectedMob, stable, reachable);
            }
        }
        if (action == Action.RELOCATE && !relocate(mob, alive, points, now, campaign)) return Action.NONE;
        return action;
    }

    private static boolean grounded(LivingEntity entity) {
        // Teleports can clear the on-ground flag even when the feet are on solid ground.
        return entity.onGround() || !entity.level().noCollision(entity, entity.getBoundingBox().move(0, -0.05, 0));
    }

    private static boolean hasLocalPlayer(Zombie mob, List<ServerPlayer> alive) {
        return alive.stream().anyMatch(p -> p.level() == mob.level());
    }

    private boolean retarget(Zombie mob, List<ServerPlayer> alive, int now) {
        // A single search for the whole squad. moveTo also accepts partial paths.
        var destinations = new HashSet<BlockPos>();
        for (var player : alive) if (player.level() == mob.level()) destinations.add(player.blockPosition());
        if (destinations.isEmpty()) return false;
        var nav = mob.getNavigation();
        nav.stop();
        var path = nav.createPath(destinations, 1);
        if (path == null || !path.canReach()) return false;
        for (var player : alive) {
            if (player.level() != mob.level() || !player.blockPosition().equals(path.getTarget())) continue;
            preferred = player.getUUID();
            preferUntil = now + 200;
            mob.setTarget(player);
            nav.moveTo(path, 1);
            return true;
        }
        return false;
    }

    static boolean inSpawnBand(double distanceSquared) {
        return distanceSquared >= 16 * 16 && distanceSquared <= 64 * 64;
    }

    // Rank by the nearest standing squad member. A distant loaded chunk is not a reason to go there.
    static List<BlockPos> candidates(List<BlockPos> points, List<Vec3> players, Vec3 origin,
                                     int offset, boolean campaign) {
        var preferred = new ArrayList<BlockPos>();
        var close = new ArrayList<BlockPos>();
        var stage = new ArrayList<BlockPos>();
        if (players.isEmpty()) return preferred;
        var seen = new HashSet<BlockPos>();
        for (int i = 0; i < points.size(); i++) {
            var pos = points.get((offset + i) % points.size());
            if (!seen.add(pos)) continue;
            var dest = Vec3.atBottomCenterOf(pos);
            if (origin.distanceToSqr(dest) < 4) continue;
            double nearest = Double.POSITIVE_INFINITY;
            for (var player : players) nearest = Math.min(nearest, player.distanceToSqr(dest));
            if (nearest < 8 * 8) continue;
            if (inSpawnBand(nearest)) preferred.add(pos);
            else if (nearest < 16 * 16) close.add(pos);
            else if (campaign && nearest <= MAX_RANGE * MAX_RANGE) stage.add(pos);
        }
        preferred.addAll(close);
        preferred.addAll(stage);
        return preferred;
    }

    // Keep distance priorities among untried points. Retry failed routes oldest first only
    // after fresh candidates, so four blocked paths cannot starve the fallback band.
    boolean probe(List<BlockPos> ordered, Predicate<BlockPos> safe, Predicate<BlockPos> move) {
        if (!recentProbes.isEmpty()) {
            ordered = new ArrayList<>(ordered);
            ordered.sort(Comparator.comparingInt(recentProbes::indexOf));
        }
        int probes = 0;
        for (var pos : ordered) {
            if (!safe.test(pos)) continue;
            if (move.test(pos)) return true;
            recentProbes.remove(pos);
            recentProbes.add(pos);
            if (++probes == MAX_PROBES) break;
        }
        return false;
    }

    // Search from the prospective feet without moving the live entity or spawning a probe.
    private static Path pathFrom(Zombie mob, BlockPos pos, Set<BlockPos> targets) {
        var evaluator = new WalkNodeEvaluator() {
            @Override public Node getStart() { return getStartNode(pos); }
        };
        var original = mob.getNavigation().getNodeEvaluator();
        evaluator.setCanPassDoors(original.canPassDoors());
        evaluator.setCanOpenDoors(original.canOpenDoors());
        evaluator.setCanFloat(original.canFloat());
        evaluator.setCanWalkOverFences(original.canWalkOverFences());
        int r = MAX_RANGE + 8;
        var region = new PathNavigationRegion(mob.level(), pos.offset(-r, -r, -r), pos.offset(r, r, r));
        return new PathFinder(evaluator, 1024).findPath(region, mob, targets, MAX_RANGE, 1, 1);
    }

    private boolean relocate(Zombie mob, List<ServerPlayer> alive, List<Spawn> points, int now, boolean campaign) {
        var level = (net.minecraft.server.level.ServerLevel) mob.level();
        var local = alive.stream().filter(p -> p.level() == level).toList();
        if (local.isEmpty()) return false;
        var positions = points.stream().filter(p -> p.level() == level)
                .map(p -> BlockPos.containing(p.position())).toList();
        var ordered = candidates(positions, local.stream().map(ServerPlayer::position).toList(),
                mob.position(), 0, campaign);
        return probe(ordered, pos -> {
            var dest = Vec3.atBottomCenterOf(pos);
            if (level.isOutsideBuildHeight(pos.below()) || level.isOutsideBuildHeight(pos.above())
                    || !level.isPositionEntityTicking(pos)
                    || !level.isAreaLoaded(pos, 1)) return false;
            var box = mob.getDimensions(mob.getPose()).makeBoundingBox(dest);
            return level.getWorldBorder().isWithinBounds(box)
                    && level.players().stream().noneMatch(p -> !p.isSpectator() && p.position().distanceToSqr(dest) < 64)
                    && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                    && WalkNodeEvaluator.getPathTypeStatic(mob, pos) == PathType.WALKABLE
                    && level.noCollision(mob, box) && !level.containsAnyLiquid(box)
                    && level.getEntities(mob, box).isEmpty();
        }, pos -> {
            var dest = Vec3.atBottomCenterOf(pos);
            var targets = new LinkedHashSet<BlockPos>();
            for (var player : local) {
                if (campaign || player.position().distanceToSqr(dest) <= 64 * 64)
                    targets.add(player.blockPosition());
            }
            if (targets.isEmpty()) return false;
            var path = pathFrom(mob, pos, targets);
            if (path == null || !path.canReach()) return false;
            var player = local.stream().filter(p -> p.blockPosition().equals(path.getTarget())).findFirst().orElse(null);
            if (player == null) return false;
            mob.getNavigation().stop();
            mob.teleportTo(dest.x, dest.y, dest.z);
            mob.setDeltaMovement(Vec3.ZERO);
            mob.resetFallDistance();
            movedTo(mob.position());
            preferred = player.getUUID();
            preferUntil = now + 200;
            mob.setTarget(player);
            mob.getNavigation().moveTo(path, 1);
            return true;
        });
    }
}
