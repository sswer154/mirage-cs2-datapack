package com.sandrone.cs2ai;

import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/** Short local moves use actual travel and collision, never a teleport or a
 * navigation shortcut through an unexamined doorway in front of the player. */
final class RaidMovement {
    record Post(Vec3 hide, Vec3 peek, boolean covered) {}

    private static final ResourceLocation SLOWNESS = ResourceLocation.withDefaultNamespace("effect.slowness");

    private RaidMovement() {}

    // Navigation already applies the speed attribute. Direct impulses
    // bypass it, including lateral shifts and emergency hops.
    static double directSpeed(TrainingBot bot, double speed) {
        if (bot.raidMatch == null || !bot.raidMatch.terminal || bot.raid == null
                || bot.raid.faction != RaidFaction.FOX) return speed;
        var slow = bot.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(SLOWNESS);
        return slow == null ? speed : speed * Math.max(0, 1 + slow.amount());
    }

    static Vec3 horizontal(Vec3 offset) {
        Vec3 unit = offset.multiply(1, 0, 1).normalize();
        return unit.lengthSqr() < .01 ? new Vec3(1, 0, 0) : unit;
    }

    static Vec3 side(Vec3 forward) { return new Vec3(-forward.z, 0, forward.x); }

    private static Vec3 surface(TrainingBot bot, Vec3 aim) {
        var level = (ServerLevel) bot.level();
        Vec3 p = BotNavigation.stepSurface(level, aim);
        return p != null && bot.brain.inArea(p) && !BotNavigation.smoky(bot, p)
                && level.getFluidState(net.minecraft.core.BlockPos.containing(p)).isEmpty()
                && BotNavigation.clears(bot, net.minecraft.world.entity.Pose.STANDING, p)
                && !BotNavigation.fireDanger(level, p) ? p : null;
    }

    static boolean clear(TrainingBot bot, Vec3 point) {
        return surface(bot, point) != null;
    }

    static boolean lane(TrainingBot bot, Vec3 start, Vec3 end) {
        if (Math.abs(start.y - end.y) > BotNavigation.STEP) return false;
        int n = Math.max(1, (int) Math.ceil(start.distanceTo(end) / .3));
        Vec3 previous = start;
        for (int i = 1; i <= n; i++) {
            var sample = start.lerp(end, i / (double) n);
            var p = surface(bot, new Vec3(sample.x, previous.y, sample.z));
            if (p == null || Math.abs(p.y - sample.y) > BotNavigation.STEP
                    || !BotNavigation.smokeStep(bot, previous, p)) return false;
            previous = p;
        }
        return true;
    }

    static boolean concealed(TrainingBot bot, Vec3 feet, Vec3 threat) {
        var eye = threat.add(0, 1.5, 0);
        return !bot.brain.blocksClear(eye, feet.add(0, bot.getEyeHeight(), 0))
                && !bot.brain.blocksClear(eye, feet.add(0, .9, 0));
    }

    // Approach only from the survivor's side. A straight, checked lane avoids
    // letting navigation route through the casualty to reach a distant observation post.
    static Vec3 watchLoss(TrainingBot bot, Vec3 loss, RaidOrders board, int now) {
        Vec3 start = bot.position();
        if (!sameFloor(start, loss)) return null;
        Vec3 away = horizontal(start.subtract(loss));
        Vec3 choice = null;
        double best = Double.POSITIVE_INFINITY;
        for (int offset : new int[]{0, 1, -1, 2, -2}) {
            Vec3 direction = away.yRot((float) (offset * .35));
            for (int radius : new int[]{8, 10, 7}) {
                Vec3 point = surface(bot, loss.add(direction.scale(radius)));
                if (point == null) continue;
                double cost = start.distanceToSqr(point);
                if (cost > 18 * 18 || board.dangerous(point, now)
                        || !lane(bot, start, point)) continue;
                if (!concealed(bot, point, loss)) cost += 400;
                if (cost < best) {
                    best = cost;
                    choice = point;
                }
            }
        }
        return choice;
    }

    private static final double[] PEEK_OFFSETS = {1.35, -1.35, 1.5, -1.5, 1.2, -1.2};
    private static final double[] STRAFE_OFFSETS = {1.35, -1.35, 1.2, -1.2};
    private static final Vec3[] NEAR = offsets(false), ROTATE = offsets(true);

    private static double priority(double distance, boolean rotate) {
        return rotate && distance < 2 ? distance + 40 : distance;
    }

    private static Vec3[] offsets(boolean rotate) {
        var offsets = new ArrayList<Vec3>();
        for (int i = -4; i <= 4; i++) {
            for (int j = -4; j <= 4; j++) {
                if (i * i + j * j <= 20) offsets.add(new Vec3(i, 0, j));
            }
        }
        offsets.sort(Comparator.comparingDouble(p -> priority(p.lengthSqr(), rotate)));
        return offsets.toArray(Vec3[]::new);
    }

    static Post post(TrainingBot bot, RaidSquad squad, Vec3 threat, boolean rotate) {
        Vec3 start = bot.position();
        Vec3 forward = horizontal(threat.subtract(start));
        var points = bot.brain.raidCover();
        if (points.size() > 1) {
            points = new ArrayList<>(points);
            points.sort(Comparator.comparingDouble(point -> priority(point.distanceToSqr(start), rotate)));
        }
        // Merge authored positions with pre-sorted offsets. Materialize only visited positions.
        var offsets = rotate ? ROTATE : NEAR;
        var chest = threat.add(0, 1.2, 0);
        int sign = bot.getRandom().nextBoolean() ? 1 : -1;
        for (int i = 0, j = 0; i < points.size() || j < offsets.length;) {
            boolean authored = j == offsets.length || i < points.size()
                    && priority(points.get(i).distanceToSqr(start), rotate) <= priority(offsets[j].lengthSqr(), rotate);
            Vec3 hide = authored ? points.get(i++) : start.add(offsets[j++]);
            if (start.distanceToSqr(hide) > 49 || !RaidSquad.nonFrontal(hide.subtract(start), forward)
                    || squad.occupied(bot.getUUID(), hide)) continue;
            hide = surface(bot, hide);
            if (hide == null || !concealed(bot, hide, threat)) continue;
            Vec3 side = side(horizontal(threat.subtract(hide))).scale(sign);
            for (double amount : PEEK_OFFSETS) {
                Vec3 peek = surface(bot, hide.add(side.scale(amount)));
                if (peek == null) continue;
                if (squad.occupied(bot.getUUID(), peek)
                        || !bot.brain.blocksClear(peek.add(0, bot.getEyeHeight(), 0), chest)
                        || !lane(bot, hide, peek)) continue;
                if (!lane(bot, start, hide)) break;
                return new Post(hide, peek, true);
            }
        }
        // No usable corner: strafe across the lane rather than closing range.
        for (double amount : STRAFE_OFFSETS) {
            Vec3 peek = surface(bot, start.add(side(forward).scale(sign * amount)));
            if (peek == null) continue;
            if (!squad.occupied(bot.getUUID(), peek) && lane(bot, start, peek)) {
                return new Post(start, peek, false);
            }
        }
        return new Post(start, start, false);
    }

    static Vec3 flank(TrainingBot bot, RaidSquad squad, Vec3 threat) {
        Vec3 start = bot.position();
        Vec3 forward = horizontal(threat.subtract(start));
        Vec3 side = side(forward).scale(bot.getRandom().nextBoolean() ? 1 : -1);
        for (double distance : new double[]{5, -5, 4, -4, 3, -3}) {
            Vec3 delta = side.scale(distance).add(forward.scale(Math.abs(distance) * .25));
            Vec3 end = surface(bot, start.add(delta));
            if (end == null) continue;
            if (RaidSquad.nonFrontal(delta, forward) && end.distanceToSqr(threat) > 16
                    && !squad.occupied(bot.getUUID(), end) && lane(bot, start, end)
                    && bot.brain.blocksClear(end.add(0, bot.getEyeHeight(), 0), threat.add(0, 1.2, 0))) {
                return end;
            }
        }
        return null;
    }

    // A blocked direct strafe may still have a route around a partition. Probe
    // at most two endpoints; walkable shares the normal pathfinding budget.
    static Vec3 detour(TrainingBot bot, RaidSquad squad, Vec3 threat, int now) {
        var start = bot.position();
        var forward = horizontal(threat.subtract(start));
        var lateral = side(forward).scale(bot.getRandom().nextBoolean() ? 5 : -5);
        for (int sign : new int[]{1, -1}) {
            var end = surface(bot, start.add(lateral.scale(sign)).add(forward.scale(2)));
            if (end == null) continue;
            if (end.distanceToSqr(threat) <= 16 || squad.occupied(bot.getUUID(), end)
                    || bot.brain.wasRejected(end, now)) continue;
            if (bot.brain.walkable(end)) return end;
        }
        return null;
    }

    static void brake(TrainingBot bot) {
        bot.brain.stop();
        bot.setXxa(0);
        bot.setZza(0);
        bot.setDeltaMovement(0, bot.getDeltaMovement().y, 0);
    }

    enum Move { ARRIVED, MOVING, BLOCKED }

    static boolean sameFloor(Vec3 feet, Vec3 goal) {
        return Math.abs(feet.y - goal.y) <= BotNavigation.STEP;
    }

    static Move approach(TrainingBot bot, Vec3 end, double speed, int now) {
        Vec3 feet = bot.position();
        Vec3 offset = end.subtract(feet).multiply(1, 0, 1);
        if (BotNavigation.smoky(bot, end)) {
            brake(bot);
            return Move.BLOCKED;
        }
        boolean local = sameFloor(feet, end);
        if (local && offset.lengthSqr() <= .0025) {
            brake(bot);
            return Move.ARRIVED;
        }
        Vec3 step = offset.normalize().scale(Math.min(offset.length(), directSpeed(bot, speed) * bot.postureMovement(now)));
        if (!local || !clear(bot, feet.add(step)) || !BotNavigation.smokeStep(bot, feet, end)) {
            // The bot may have dropped down a level or a door closed since the point was chosen.
            // Never report arrival from the floor below. Keep an active navigation leg intact.
            if (bot.mode == TrainingBot.Mode.EXPEDITION && !RaidInvestigation.arrived(feet, end) && bot.brain.inArea(end)
                    && !bot.brain.wasRejected(end, now)) {
                bot.brain.moveRaid(end, now);
                return Move.MOVING;
            }
            brake(bot);
            return Move.BLOCKED;
        }
        brake(bot);
        bot.setDeltaMovement(step.x, bot.getDeltaMovement().y, step.z);
        return Move.MOVING;
    }
}
