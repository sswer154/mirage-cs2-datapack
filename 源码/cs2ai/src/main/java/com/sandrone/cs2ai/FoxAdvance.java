package com.sandrone.cs2ai;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.world.phys.Vec3;

/** A short-lived claim on the next approach and destination, scoped to one raid zone. */
final class FoxAdvance {
    private static final class Leg {
        Vec3 start, feet, intended, goal, next;
        int moved, check, seen;
    }
    private final Map<UUID, Leg> legs = new HashMap<>();

    void release(UUID id) { legs.remove(id); }

    Vec3 route(TrainingBot bot, Vec3 goal, RaidOrders board, int now) {
        if (goal == null || !bot.brain.inArea(goal)) return goal;
        var path = bot.getNavigation().getPath();
        Vec3 next = null;
        if (path != null && !path.isDone()) {
            int at = Math.min(path.getNextNodeIndex() + 2, path.getNodeCount() - 1);
            next = Vec3.atBottomCenterOf(path.getNode(at).asBlockPos());
        }
        var feet = bot.position();
        var squad = bot.raidMatch.squads.get(bot.raid.zoneId);
        return choose(bot.getUUID(), feet, goal, next, now, bot.getHealth() <= .48 * bot.getMaxHealth(),
                p -> BotNavigation.smoky(bot, p) || board.crossesLoss(feet, p, now),
                p -> !bot.brain.wasRejected(p, now) && !bot.raid.dangerous(p, now)
                        && (squad == null || !squad.occupied(bot.getUUID(), p))
                        && RaidMovement.clear(bot, p) && RaidMovement.lane(bot, feet, p));
    }

    Vec3 choose(UUID id, Vec3 feet, Vec3 goal, Vec3 next, int now, boolean hurt,
                Predicate<Vec3> exposed, Predicate<Vec3> safe) {
        var leg = legs.computeIfAbsent(id, ignored -> new Leg());
        if (now - leg.seen > 3 || now < leg.seen) {
            // Rejoining a different advance invalidates the previous cover/hold decision too.
            leg.start = leg.goal = leg.intended = null;
            leg.check = now;
        }
        if (leg.start == null || leg.start.distanceToSqr(feet) >= 2.25) {
            leg.start = feet;
            leg.moved = now;
        }
        leg.feet = feet;
        leg.seen = now;
        leg.next = next;
        if (leg.intended != null && leg.intended.distanceToSqr(goal) < 2.25 && now < leg.check
                && (leg.goal == null || !exposed.test(leg.goal))) return leg.goal;
        leg.intended = goal;
        leg.goal = null;
        // A stalled or injured member covers the next bound instead of blocking it.
        boolean stalled = now - leg.moved >= 36;
        if (stalled) leg.moved = now;
        boolean conflict = exposed.test(goal) || next != null && exposed.test(next);
        for (var other : legs.values()) {
            if (other == leg || now - other.seen > 3 || other.goal == null) continue;
            if (other.goal.distanceToSqr(goal) < 4 || next != null && other.next != null
                    && next.distanceToSqr(other.next) < 2.25 || inLane(feet, goal, other.feet)) {
                conflict = true;
                break;
            }
        }
        if (!conflict && !stalled && (!hurt || !anotherMover(leg, now))) {
            leg.check = now + 3;
            return leg.goal = goal;
        }

        // Only probe local, walkable shoulders. If the corridor has no room the
        // follower keeps its firing permission and covers instead of pushing through.
        leg.check = now + 12;
        Vec3 forward = RaidMovement.horizontal(goal.subtract(feet));
        Vec3 side = RaidMovement.side(forward).scale((id.hashCode() & 1) == 0 ? 1 : -1);
        double along = hurt || stalled ? -1.5 : Math.min(3, feet.distanceTo(goal) * .5);
        for (double sign : new double[]{2.5, -2.5, 1.25, -1.25}) {
            Vec3 shoulder = feet.add(forward.scale(along)).add(side.scale(sign));
            if (!exposed.test(shoulder) && !taken(leg, shoulder, now) && safe.test(shoulder)) {
                leg.check = now + 20;
                return leg.goal = shoulder;
            }
        }
        return null;
    }

    private boolean anotherMover(Leg self, int now) {
        for (var other : legs.values()) {
            if (other != self && now - other.seen <= 3 && other.goal != null
                    && self.feet.distanceToSqr(other.feet) < 144) return true;
        }
        return false;
    }

    private boolean taken(Leg self, Vec3 candidate, int now) {
        for (var other : legs.values()) {
            if (other != self && now - other.seen <= 3 && (candidate.distanceToSqr(other.feet) < 2.25
                    || other.goal != null && candidate.distanceToSqr(other.goal) < 4)) return true;
        }
        return false;
    }

    static boolean inLane(Vec3 feet, Vec3 goal, Vec3 point) {
        if (Math.abs(feet.y - point.y) > 1.25 || feet.distanceToSqr(point) > 36) return false;
        Vec3 direction = RaidMovement.horizontal(goal.subtract(feet));
        double projection = direction.dot(point.subtract(feet));
        return projection > 0 && projection * projection <= goal.distanceToSqr(feet)
                && feet.add(direction.scale(projection)).distanceToSqr(point) < 1.44;
    }
}
