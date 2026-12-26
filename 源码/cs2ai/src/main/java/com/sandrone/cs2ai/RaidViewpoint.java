package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Local observation positions for one actor. A predicted exit is a point, never a live target. */
final class RaidViewpoint {
    private static final int SCAN_DELAY = 8;
    private static final int STEPS = 4;
    private static final double HOLD_RADIUS = 2.5;
    private Vec3 post, point;
    private int scanAt;

    void reset() {
        post = point = null;
        scanAt = 0;
    }

    Vec3 next(TrainingBot bot, RaidSquad squad, Vec3 expectedFeet, int now, boolean hold) {
        var level = (ServerLevel) bot.level();
        boolean includeTeargas = bot.raid == null || !RaidCombat.ignoresTeargas(bot.raid.role);
        return next(bot.position(), bot.getEyeHeight(), expectedFeet, now, hold,
                p -> bot.brain.withinExpeditionBounds(p) && RaidMovement.clear(bot, p),
                p -> bot.brain.wasRejected(p, now) || squad.occupied(bot.getUUID(), p),
                (eye, exit) -> bot.brain.blocksClear(eye, exit)
                        && !GrenadeManager.isRayOccludedBySmoke(level, eye, exit, includeTeargas));
    }

    Vec3 next(Vec3 feet, double eyeHeight, Vec3 expectedFeet, int now, boolean hold,
              Predicate<Vec3> clear, Predicate<Vec3> unavailable, BiPredicate<Vec3, Vec3> visible) {
        if (expectedFeet == null) {
            reset();
            return null;
        }
        if (hold != (post != null)) {
            reset();
            if (hold) post = feet;
        }
        Vec3 exit = expectedFeet.add(0, 1.2, 0);
        // A reservation never stands in for a current ray. Keep failed searches on cooldown too.
        if (now < scanAt) {
            if (point != null && (!RaidMovement.sameFloor(feet, point)
                    || feet.distanceToSqr(point) > 25 || unavailable.test(point) || !clear.test(point)
                    || !visible.test(point.add(0, eyeHeight, 0), exit))) point = null;
            return point;
        }
        scanAt = now + SCAN_DELAY;
        point = null;
        if (nearPost(feet) && !unavailable.test(feet) && clear.test(feet)
                && visible.test(feet.add(0, eyeHeight, 0), exit)) return point = feet;

        // Walk only connected cells on this deck. No diagonal corner cuts, path queries or chunk loads.
        // Four steps inspect at most 41 cells, with the shortest adjustments considered first.
        var frontier = new ArrayDeque<Vec3>();
        var visited = new HashSet<Vec3>();
        var start = new Vec3(Math.floor(feet.x) + .5, Math.floor(feet.y), Math.floor(feet.z) + .5);
        if (!RaidMovement.sameFloor(feet, start)) return null;
        frontier.add(start);
        for (int depth = 0; depth <= STEPS && !frontier.isEmpty(); depth++) {
            for (int remaining = frontier.size(); remaining > 0; remaining--) {
                var p = frontier.removeFirst();
                if (!visited.add(p) || !nearPost(p) || !clear.test(p)) continue;
                if (p.distanceToSqr(feet) > .0025 && !unavailable.test(p)
                        && visible.test(p.add(0, eyeHeight, 0), exit)) return point = p;
                if (depth == STEPS) continue;
                frontier.add(p.add(1, 0, 0));
                frontier.add(p.add(-1, 0, 0));
                frontier.add(p.add(0, 0, 1));
                frontier.add(p.add(0, 0, -1));
            }
        }
        return null;
    }

    private boolean nearPost(Vec3 p) {
        return post == null || RaidMovement.sameFloor(p, post) && post.distanceToSqr(p) <= HOLD_RADIUS * HOLD_RADIUS;
    }
}
