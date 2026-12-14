package com.sandrone.cs2fairplay;

import com.sandrone.cs2fairplay.Deathmatch.Spawn;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Zombie;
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
    private int nextPoint;

    Action advance(Vec3 position, boolean paused, boolean engaged) {
        if (engaged || anchor == null || anchor.distanceToSqr(position) >= 4) {
            anchor = position;
            stalled = failedSearches = 0;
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
                boolean paused, boolean protectedMob) {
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
        if (action == Action.RELOCATE && !relocate(mob, alive, points)) return Action.NONE;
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

    private boolean relocate(Zombie mob, List<ServerPlayer> alive, List<Spawn> points) {
        if (!hasLocalPlayer(mob, alive)) return false;
        for (int i = 0; i < points.size(); i++) {
            var spawn = points.get(nextPoint++ % points.size());
            var level = spawn.level();
            if (level != mob.level()) continue;
            var pos = BlockPos.containing(spawn.position());
            var dest = Vec3.atBottomCenterOf(pos);
            if (mob.position().distanceToSqr(dest) < 4
                    || level.isOutsideBuildHeight(pos.below()) || level.isOutsideBuildHeight(pos.above())
                    || !level.isPositionEntityTicking(pos)
                    || !level.isAreaLoaded(pos, 1)) continue;
            var box = mob.getDimensions(mob.getPose()).makeBoundingBox(dest);
            if (!level.getWorldBorder().isWithinBounds(box)
                    || level.players().stream().anyMatch(p -> !p.isSpectator() && p.position().distanceToSqr(dest) < 64)
                    || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)
                    || WalkNodeEvaluator.getPathTypeStatic(mob, pos) != PathType.WALKABLE
                    || !level.noCollision(mob, box) || level.containsAnyLiquid(box)
                    || !level.getEntities(mob, box).isEmpty()) continue;
            mob.getNavigation().stop();
            mob.teleportTo(dest.x, dest.y, dest.z);
            mob.setDeltaMovement(Vec3.ZERO);
            mob.resetFallDistance();
            movedTo(mob.position());
            mob.setTarget(target(mob, alive, level.getServer().getTickCount()));
            return true;
        }
        return false;
    }
}
