package com.sandrone.cs2ai;

import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** A group gets an event location, never a live player reference. One record per bot life. */
final class RaidInvestigation {
    enum Event { ENTER, REPORT, LOSS, FIGHT, RALLY }
    private static final int LIFETIME = 300;
    private Vec3 origin, point;
    private Event event;
    private int expiresAt, nextReport, index;
    private boolean moving;

    static boolean sameGroup(Event event, BotRole source, BotRole member, Object match, Object otherMatch,
                             String zone, String otherZone, String group, String otherGroup) {
        if (match != otherMatch || !zone.equals(otherZone)) return false;
        if (event == Event.LOSS && match != null) return true;
        if (source.blackFox() || member.blackFox()) return false;
        // V3 owns one group per instance and zone. Authored expeditions may reuse the same zone name.
        return match != null || !group.isEmpty() && group.equals(otherGroup);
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
        event = reason;
        index = 0;
        expiresAt = now + LIFETIME;
        nextReport = now + (reason == Event.LOSS ? 80 : reason == Event.RALLY ? 60 : 40);
        return true;
    }

    void clear() {
        origin = point = null;
        moving = false;
    }

    boolean moving() { return moving; }
    String label() {
        return switch (event) {
            case ENTER -> "调查 · 区域激活";
            case RALLY -> "调查 · 骑士召集";
            case REPORT -> "调查 · 小队通知";
            case LOSS -> "调查 · 队友阵亡";
            case FIGHT -> "调查 · 附近交战";
        };
    }

    Vec3 next(Vec3 feet, int id, int now, Predicate<Vec3> inside, Predicate<Vec3> rejected) {
        if (origin == null || now >= expiresAt) {
            clear();
            return null;
        }
        // Keep a stable destination until reached or explicitly rejected by the pathfinder.
        if (point != null && !arrived(feet, point) && inside.test(point) && !rejected.test(point)) {
            moving = true;
            return point;
        }
        // Spread out near the clue. A blocked member must not cause the rest to abandon the event.
        while (index <= 4) {
            Vec3 candidate = origin;
            if (index > 0) {
                double angle = Math.floorMod(id + 3 * index, 8) * Math.PI / 4;
                candidate = origin.add(3 * Math.cos(angle), 0, 3 * Math.sin(angle));
            }
            index++;
            if (!arrived(feet, candidate) && inside.test(candidate) && !rejected.test(candidate)) {
                moving = true;
                return point = candidate;
            }
        }
        clear();
        return null;
    }

    static boolean arrived(Vec3 feet, Vec3 goal) {
        return BotNavigation.arrived(feet, goal, 2.25);
    }
}
