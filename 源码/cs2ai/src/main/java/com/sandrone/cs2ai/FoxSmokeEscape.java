package com.sandrone.cs2ai;

import com.sandrone.cs2grenade.GrenadeManager;
import com.sandrone.cs2grenade.GrenadeManager.BotThreat;
import java.util.ArrayList;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.ToIntBiFunction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.pathfinder.BinaryHeap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

/** A short evacuation takes priority over patrol, peeks and pursuit, never over map boundaries. */
final class FoxSmokeEscape {
    private UUID explosive;
    private boolean leaving, compact;
    private int retryAt;

    // One bounded uniform-cost search over the ordinary ground evaluator's neighbors.
    // The first safe landing popped is the closest by walk distance, including stairs.
    static Path nearest(Node start, ToIntBiFunction<Node[], Node> neighbors, Predicate<Node> allowed,
                        Predicate<Node> exit) {
        if (start == null) return null;
        var open = new BinaryHeap();
        var edges = new Node[32];
        start.f = 0;
        open.insert(start);
        for (int visited = 0; visited < 192 && !open.isEmpty(); visited++) {
            var node = open.pop();
            node.closed = true;
            if (exit.test(node)) {
                var path = new ArrayList<Node>();
                for (Node p = node; p != null; p = p.cameFrom) path.addFirst(p);
                return new Path(path, node.asBlockPos(), true);
            }
            int count = neighbors.applyAsInt(edges, node);
            for (int i = 0; i < count; i++) {
                var next = edges[i];
                float distance = node.f + node.distanceTo(next);
                if (next.closed || next.inOpenSet() && distance >= next.f || !allowed.test(next)) continue;
                next.cameFrom = node;
                if (next.inOpenSet()) open.changeCost(next, distance);
                else {
                    next.f = distance;
                    open.insert(next);
                }
            }
        }
        return null;
    }

    // Reuse the normal audible/visual grenade warnings, never raw projectile knowledge.
    static boolean saferExit(Vec3 start, Vec3 landing, BotThreat threat, Predicate<Vec3> shielded) {
        return threat == null || threat.flash()
                || GrenadeEvade.distance(landing, threat) >= GrenadeEvade.distance(start, threat)
                || shielded.test(landing);
    }

    boolean tick(TrainingBot bot, int now) {
        if (!leaving && !BotNavigation.activeSmoke(bot)) return false;
        var level = (ServerLevel) bot.level();
        var nav = (BotNavigation.Ground) bot.getNavigation();
        boolean covered = BotNavigation.smokeDanger(level, bot.position());
        // Invalidate cached navigation even on ticks where combat does not request a new leg.
        if (leaving != covered || !nav.isDone() && (!nav.smokeSafe(nav.getPath())
                || leaving && !BotNavigation.fireSafePath(level, bot.position(), nav.getPath()))) {
            bot.brain.replanRaid(now);
            retryAt = now;
        }
        if (!covered) {
            if (leaving) bot.sprint(false, now);
            explosive = null;
            leaving = compact = false;
            return false;
        }
        // A sentry can be pushed down before the normal combat tick grants the
        // return path. Admit only the flight/landing the unit is already on.
        var stairs = bot.raid.crew;
        if (stairs != null && stairs.contains(bot.position())) bot.brain.crewRoute(stairs);
        if (!leaving) {
            // Patrol-only exclusions do not apply to an evacuation. The chain
            // door approach remains blocked by insideRaidNode and inArea.
            bot.brain.clearRoamAvoidance();
            leaving = true;
            bot.cancelMedical(now);
            bot.cancelBackpackUse();
            bot.raid.tactics.release();
        }
        bot.updateMagazine(now);
        bot.updatePosture(now);
        bot.aimWeapon(false, now);
        var warning = GrenadeEvade.nearest(bot, GrenadeManager.raidThreats(level));
        Vec3 start = bot.position();
        Predicate<Vec3> safe = p -> saferExit(start, p, warning,
                end -> !bot.brain.blocksClear(warning.position().add(0, .2, 0), end.add(0, .9, 0)));
        // A distant exit is unsafe if its approach walks over a live HE. Recheck the
        // remaining steps even when it is the same grenade rolling across our route.
        if (warning != null && !warning.flash()) {
            if (!warning.id().equals(explosive) || !nav.safeLandings(safe)) {
                bot.brain.replanRaid(now);
                retryAt = now;
            }
            explosive = warning.id();
        } else explosive = null;
        var work = bot.brain.work();
        if (nav.isDone() && now >= retryAt && work.path()) {
            long started = work.measure();
            try {
                var path = nav.smokeExit(bot, now, compact, safe);
                if (path == null || !nav.smokeSafe(path) || !BotNavigation.fireSafePath(level, start, path)
                        || !nav.moveTo(path, 1.25)) {
                    // A one-block gap can be the only exit. Charge the fallback to a
                    // later tick's budget; updatePosture handles the actual transition.
                    compact = true;
                    retryAt = now + 4;
                }
            } finally {
                work.path(started);
            }
        }
        bot.sprint(!nav.isDone() && !compact, now);
        if (nav.isDone()) RaidMovement.brake(bot);
        else {
            nav.setSpeedModifier(1.25 * bot.postureMovement(now));
            bot.brain.turnToward(nav.getPath().getNextEntityPos(bot).add(0, 1.1, 0));
        }
        if (warning != null && warning.flash()) GrenadeEvade.faceAway(bot, warning.position());
        return true;
    }
}
