package com.sandrone.cs2ai;

import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** A group gets an event location, never a live player reference. One record per bot life. */
final class RaidInvestigation {
    enum Event { ENTER, REPORT, LOSS, FIGHT, RALLY, SEARCH }
    private static final int LIFETIME = 300;
    private static final int MAX_CANDIDATES = 11;
    private Vec3 origin, point, direction;
    private Event event;
    private int expiresAt, nextReport, index, dwellUntil;
    private boolean moving;

    static boolean sameGroup(Event event, BotRole source, BotRole member, Object match, Object otherMatch,
                             String zone, String otherZone, String group, String otherGroup) {
        if (match != otherMatch || !zone.equals(otherZone)) return false;
        if (event == Event.LOSS && match != null) return true;
        if (match != null) return source.blackFox() == member.blackFox();
        if (source.blackFox() || member.blackFox()) return false;
        // V3 owns one group per instance and zone. Authored expeditions may reuse the same zone name.
        return !group.isEmpty() && group.equals(otherGroup);
    }

    boolean offer(Event reason, Vec3 position, int now) {
        if (origin != null && now < expiresAt) {
            // A knight can rally through ordinary report cooldown. A fresh casualty still takes priority.
            if (event == Event.RALLY && reason != Event.LOSS && now < nextReport) return false;
            if (event == Event.LOSS && reason == Event.RALLY && now < nextReport) return false;
            if (reason == Event.ENTER || reason == Event.REPORT && now < nextReport) return false;
            if (reason == Event.FIGHT && event == Event.FIGHT && now < nextReport) return false;
            if (reason == event && position.distanceToSqr(origin) < 4) return false;
        }
        origin = position;
        point = null;
        direction = null;
        event = reason;
        index = 0;
        dwellUntil = 0;
        expiresAt = now + LIFETIME;
        nextReport = now + (reason == Event.LOSS ? 80 : reason == Event.RALLY ? 60 : 40);
        return true;
    }

    boolean offerSearch(Vec3 lastPos, Vec3 moveDir, int now, int duration) {
        if (origin != null && now < expiresAt && (event == Event.LOSS || event == Event.FIGHT)
                && now < nextReport) return false;
        origin = lastPos;
        point = null;
        if (moveDir != null) {
            Vec3 flat = moveDir.multiply(1, 0, 1);
            direction = flat.lengthSqr() > 1.0e-4 ? flat.normalize() : null;
        } else {
            direction = null;
        }
        event = Event.SEARCH;
        index = 0;
        dwellUntil = 0;
        expiresAt = now + Math.max(1, duration);
        nextReport = now + 40;
        return true;
    }

    void clear() {
        origin = point = direction = null;
        dwellUntil = 0;
        moving = false;
    }

    boolean moving() { return moving; }
    boolean dwelling(int now) { return origin != null && now < expiresAt && now < dwellUntil; }
    Vec3 activeGoal() { return point; }

    String label() {
        if (event == null) return "调查";
        return switch (event) {
            case ENTER -> "调查 · 区域激活";
            case RALLY -> "调查 · 骑士召集";
            case REPORT -> "调查 · 小队通知";
            case LOSS -> "调查 · 队友阵亡";
            case FIGHT -> "调查 · 附近交战";
            case SEARCH -> "搜索 · 丢失目标";
        };
    }

    Vec3 next(Vec3 feet, int id, int now, Predicate<Vec3> inside, Predicate<Vec3> rejected) {
        return next(feet, id, now, inside, rejected, 0);
    }

    Vec3 next(Vec3 feet, int id, int now, Predicate<Vec3> inside, Predicate<Vec3> rejected, int dwellTicks) {
        if (origin == null || now >= expiresAt) {
            clear();
            return null;
        }
        if (now < dwellUntil) {
            moving = false;
            return null;
        }
        // Keep a stable destination until reached or explicitly rejected by the pathfinder.
        if (point != null && inside.test(point) && !rejected.test(point)) {
            if (!arrived(feet, point)) {
                moving = true;
                return point;
            }
            if (dwellTicks > 0 && dwellUntil == 0) {
                dwellUntil = now + dwellTicks;
                point = null;
                moving = false;
                return null;
            }
        }
        dwellUntil = 0;
        boolean expand = event == Event.SEARCH || event == Event.FIGHT || event == Event.REPORT || event == Event.LOSS;
        int limit = expand ? MAX_CANDIDATES : 5;
        // Ring 0: origin. Ring 1 (1..4): directional extrapolation or close cross. Ring 2/3 (5..10): wider sector sweep.
        while (index < limit) {
            Vec3 candidate = candidate(id, index);
            index++;
            if (!arrived(feet, candidate) && inside.test(candidate) && !rejected.test(candidate)) {
                moving = true;
                return point = candidate;
            }
        }
        clear();
        return null;
    }

    private Vec3 candidate(int id, int step) {
        if (step == 0) return origin;
        double baseAngle = direction != null
                ? Math.atan2(direction.z, direction.x)
                : Math.floorMod(id, 8) * Math.PI / 4;
        if (step <= 4) {
            if (direction != null) {
                double[] offsets = {0, Math.PI / 4, -Math.PI / 4, Math.PI / 2};
                double[] dists = {5.0, 4.5, 4.5, 6.0};
                double angle = baseAngle + offsets[step - 1];
                double r = dists[step - 1];
                return origin.add(r * Math.cos(angle), 0, r * Math.sin(angle));
            }
            double angle = Math.floorMod(id + 3 * step, 8) * Math.PI / 4;
            return origin.add(3 * Math.cos(angle), 0, 3 * Math.sin(angle));
        }
        double[] offsets = {-Math.PI / 6, 0, Math.PI / 6, -5 * Math.PI / 12, 5 * Math.PI / 12, Math.PI};
        double[] dists = {8.5, 9.0, 8.5, 11.5, 11.5, 10.5};
        int ringIdx = step - 5;
        double angle = baseAngle + offsets[ringIdx];
        double r = dists[ringIdx];
        return origin.add(r * Math.cos(angle), 0, r * Math.sin(angle));
    }

    static boolean arrived(Vec3 feet, Vec3 goal) {
        return BotNavigation.arrived(feet, goal, 2.25);
    }
}
