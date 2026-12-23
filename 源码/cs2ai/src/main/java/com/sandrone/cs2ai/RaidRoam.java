package com.sandrone.cs2ai;

import java.util.function.Predicate;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** One idle destination per bot. Normal raid navigation handles each leg and ordinary doors. */
final class RaidRoam {
    private static final int INTERVAL = 5;
    private static final int PROBES = 20;
    private final BotProgress progress = new BotProgress();
    private Vec3 goal, blocked;
    private int blockedUntil;
    private int lastSample = Integer.MIN_VALUE;

    Vec3 goal() { return goal; }

    void reset() {
        goal = blocked = null;
        progress.clear();
    }

    Vec3 next(TrainingBot bot, int now) {
        return next(bot.brain.expeditionBounds(), bot.position(), bot.getId(), now, bot.getRandom(),
                point -> bot.brain.wasRejected(point, now) || bot.raid.dangerous(point, now), point -> RaidMovement.clear(bot, point),
                bot.raid.role.blackFox() ? p -> bot.brain.blocksClear(bot.getEyePosition(), p.add(0, 1.1, 0)) : null);
    }

    Vec3 next(AABB area, Vec3 feet, int id, int now, RandomSource random,
              Predicate<Vec3> rejected, Predicate<Vec3> clear) {
        return next(area, feet, id, now, random, rejected, clear, null);
    }

    Vec3 next(AABB area, Vec3 feet, int id, int now, RandomSource random,
              Predicate<Vec3> rejected, Predicate<Vec3> clear, Predicate<Vec3> localSight) {
        if (area == null) {
            reset();
            return null;
        }
        // Spread both floor probes and destination rechecks over server ticks.
        boolean due = localSight != null && lastSample == Integer.MIN_VALUE
                || now != lastSample && Math.floorMod(now + id, INTERVAL) == 0;
        if (due) lastSample = now;
        int remaining = PROBES;
        if (goal != null) {
            if (area.contains(goal) && !RaidInvestigation.arrived(feet, goal)) {
                remaining--; // Reserve a probe for rechecking the old destination.
                if (!rejected.test(goal) && progress.advance(goal, feet, now) == null
                        && (!due || clear.test(goal))) return goal;
                // A blocked doorway or an unreachable floor should not immediately attract us again.
                blocked = goal;
                blockedUntil = now + 100;
            }
            goal = null;
            progress.clear();
        }
        if (!due) return null;

        // Prefer short, visible legs on this deck for foxes. Spend the remaining probes on
        // the wider zone if the room is cramped. Navigation still checks the actual path.
        if (localSight != null) {
            double angle = random.nextDouble() * (2 * Math.PI);
            for (int i = 0; i < 8; i++) {
                remaining--;
                double radius = 4 + random.nextInt(9);
                angle += Math.PI * .75;
                var point = new Vec3(Math.floor(feet.x + radius * Math.cos(angle)) + .5, Math.floor(feet.y),
                        Math.floor(feet.z + radius * Math.sin(angle)) + .5);
                if (!area.contains(point) || rejected.test(point)
                        || blocked != null && now < blockedUntil && blocked.distanceToSqr(point) < 9
                        || !clear.test(point) || !localSight.test(point)) continue;
                progress.advance(point, feet, now);
                return goal = point;
            }
        }

        // Pick columns across the entire zone. A random starting height also visits lower decks
        // beneath solid roofs. Never use a direct path test here: long rooms exceed follow range.
        int minX = (int) Math.ceil(area.minX - .5), minZ = (int) Math.ceil(area.minZ - .5);
        int minY = (int) Math.ceil(area.minY);
        int width = (int) Math.ceil(area.maxX - .5) - minX;
        int depth = (int) Math.ceil(area.maxZ - .5) - minZ;
        int height = (int) Math.ceil(area.maxY) - minY;
        if (width <= 0 || depth <= 0 || height <= 0) return null;
        while (remaining > 0) {
            double x = minX + random.nextInt(width) + .5;
            double z = minZ + random.nextInt(depth) + .5;
            int start = random.nextInt(height);
            for (int i = 0; i < height && remaining > 0; i++, remaining--) {
                var point = new Vec3(x, minY + (start + i) % height, z);
                if (RaidInvestigation.arrived(feet, point) || rejected.test(point)
                        || blocked != null && now < blockedUntil && blocked.distanceToSqr(point) < 9
                        || !clear.test(point)) continue;
                progress.advance(point, feet, now);
                return goal = point;
            }
        }
        return null;
    }
}
